package me.rerere.rikkahub.data.repository

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.service.SshForwardService
import me.rerere.workspace.ssh.SshForwardRule
import me.rerere.workspace.ssh.SshLocalForwarder
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "SshForwardManager"

/** 第一次重连前等多久, 之后每次翻倍, 上限 [RETRY_MAX_DELAY_MS] */
private const val RETRY_INITIAL_DELAY_MS = 3_000L
private const val RETRY_MAX_DELAY_MS = 30_000L

/**
 * 一条端口转发规则的运行状态。
 *
 * [localEndpoint] 可能和规则里写的不一样: 规则的 localPort 为 0 时由系统分配端口。
 */
data class SshForwardStatus(
    val workspaceId: String,
    val workspaceName: String,
    val ruleId: String,
    val localEndpoint: String,
    val remoteEndpoint: String,
    val running: Boolean = false,
    val starting: Boolean = false,
    val error: String? = null,
    /** 已经自动重连失败几次, 0 表示连接是好的 */
    val retryCount: Int = 0,
)

/**
 * 管理所有 SSH 工作区上的本地端口转发 (相当于 `ssh -L`), 让应用在后台一直保持隧道。
 *
 * 转发规则本身存在工作区的 [me.rerere.rikkahub.data.model.SshWorkspaceSettings.forwardRules] 里,
 * 这里只管运行中的那些:
 *
 * - [start] 打开一条转发并记住"用户想要它开着", 连接掉线后按指数退避自动重连, 直到 [stop]。
 *   这是替代 ConnectBot 后不再断连的关键 —— 手机切后台、网络切换时隧道自己会接回去。
 * - 转发期间一直占着底层 SSH 连接, 连接池的空闲清理不会把它收走。
 * - 前台服务 [me.rerere.rikkahub.service.SshForwardService] 观察 [state] 显示通知并保活进程。
 */
class SshForwardManager(
    private val context: Context,
    private val appScope: AppScope,
    private val workspaceRepository: WorkspaceRepository,
) : Closeable {
    private val _state = MutableStateFlow<Map<String, SshForwardStatus>>(emptyMap())
    val state: StateFlow<Map<String, SshForwardStatus>> = _state.asStateFlow()

    /** 用户希望保持开启的 key, 掉线后据此决定要不要重连 */
    private val desired = ConcurrentHashMap.newKeySet<String>()
    private val forwarders = ConcurrentHashMap<String, SshLocalForwarder>()
    private val retryJobs = ConcurrentHashMap<String, Job>()
    private val starting = ConcurrentHashMap.newKeySet<String>()

    /** 上一次通知前台服务的意图, 避免每次状态刷新都 startService */
    private var serviceRequested = false

    /** 是否有转发在跑或正在重连, 前台服务据此决定要不要常驻 */
    val hasActiveForwards: Boolean
        get() = desired.isNotEmpty()

    fun statusOf(workspaceId: String, ruleId: String): SshForwardStatus? =
        _state.value[keyOf(workspaceId, ruleId)]

    /** 某工作区下的全部规则状态 */
    fun statusesOf(workspaceId: String): List<SshForwardStatus> =
        _state.value.values.filter { it.workspaceId == workspaceId }

    fun isRunning(workspaceId: String, ruleId: String): Boolean =
        forwarders.containsKey(keyOf(workspaceId, ruleId))

    /**
     * 打开一条转发。已经开着时什么也不做。
     *
     * 会一直重连直到 [stop]; 用户主动关掉之后不会自己回来。
     */
    fun start(workspaceId: String, rule: SshForwardRule) {
        val key = keyOf(workspaceId, rule.id)
        desired += key
        if (forwarders.containsKey(key) || starting.contains(key)) return
        open(workspaceId, rule, attempt = 0)
    }

    /** 关掉一条转发, 并取消它的自动重连 */
    fun stop(workspaceId: String, ruleId: String) {
        val key = keyOf(workspaceId, ruleId)
        desired -= key
        retryJobs.remove(key)?.cancel()
        starting -= key
        forwarders.remove(key)?.let { forwarder ->
            runCatching { forwarder.close() }
        }
        updateStatus(key) { it.copy(running = false, starting = false, error = null, retryCount = 0) }
    }

    /** 关掉某工作区的全部转发 */
    fun stopAll(workspaceId: String) {
        _state.value.values
            .filter { it.workspaceId == workspaceId }
            .forEach { stop(it.workspaceId, it.ruleId) }
        // 规则被删掉时状态里可能已经没有条目了, 这里再扫一遍 desired
        desired
            .filter { it.startsWith("$workspaceId/") }
            .forEach { key ->
                val ruleId = key.substringAfter('/')
                stop(workspaceId, ruleId)
            }
    }

    /**
     * 应用启动时恢复标记了自动启用的规则, 规则来自工作区里保存的配置。
     *
     * 只在应用进程启动时调用一次; 用户手动关掉的规则下次启动会按 autoStart 重新打开。
     */
    fun resumeAutoStartForwards() {
        appScope.launch {
            val workspaces = runCatching { workspaceRepository.listFlow().first() }
                .getOrElse {
                    Log.w(TAG, "Failed to load workspaces for auto start", it)
                    return@launch
                }
            for (workspace in workspaces) {
                if (!workspace.isSsh()) continue
                val rules = runCatching { workspace.sshSettings()?.forwardRules.orEmpty() }
                    .getOrElse { emptyList() }
                rules.filter { it.autoStart }.forEach { rule ->
                    Log.i(TAG, "Auto starting forward $rule on ${workspace.name}")
                    start(workspace.id, rule)
                }
            }
        }
    }

    /** 规则改动后同步运行状态: 删掉的规则停掉, 新加的按需要由界面自己调 [start] */
    fun reconcile(workspaceId: String, rules: List<SshForwardRule>) {
        val known = _state.value.values.filter { it.workspaceId == workspaceId }
        val ruleIds = rules.mapTo(HashSet()) { it.id }
        known.filterNot { it.ruleId in ruleIds }.forEach { stop(workspaceId, it.ruleId) }
    }

    override fun close() {
        retryJobs.values.forEach { it.cancel() }
        retryJobs.clear()
        forwarders.values.forEach { runCatching { it.close() } }
        forwarders.clear()
        desired.clear()
        starting.clear()
        _state.value = emptyMap()
    }

    private fun open(workspaceId: String, rule: SshForwardRule, attempt: Int) {
        val key = keyOf(workspaceId, rule.id)
        if (!desired.contains(key)) return
        starting += key
        updateStatus(key, workspaceId = workspaceId, rule = rule) {
            it.copy(starting = true, error = null, retryCount = attempt)
        }
        appScope.launch {
            val workspace = runCatching { workspaceRepository.getById(workspaceId) }
                .getOrElse {
                    Log.w(TAG, "Failed to load workspace $workspaceId", it)
                    null
                }
            if (workspace == null || !workspace.isSsh()) {
                starting -= key
                desired -= key
                updateStatus(key, workspaceId = workspaceId, rule = rule) {
                    it.copy(starting = false, running = false, error = "工作区不存在或不是 SSH 工作区")
                }
                return@launch
            }
            // 打开会阻塞到监听套接字绑好, 不能占主线程
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    workspaceRepository.openSshForwarder(workspace, rule) { error ->
                        onForwardFailed(workspaceId, rule, error)
                    }
                }
            }
            starting -= key
            val forwarder = result.getOrElse { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Failed to open forward $rule", error)
                desired.remove(key)
                updateStatus(key, workspaceId = workspaceId, rule = rule) {
                    it.copy(starting = false, running = false, error = error.userMessage())
                }
                return@launch
            }
            if (!desired.contains(key)) {
                // 打开期间用户又关掉了
                runCatching { forwarder.close() }
                return@launch
            }
            forwarders[key] = forwarder
            updateStatus(key, workspaceId = workspaceId, rule = rule) {
                it.copy(
                    running = true,
                    starting = false,
                    error = null,
                    retryCount = attempt,
                    localEndpoint = forwarder.localEndpoint,
                    remoteEndpoint = rule.remoteEndpoint,
                )
            }
            Log.i(TAG, "Forward ${forwarder.localEndpoint} -> ${rule.remoteEndpoint} opened")
        }
    }

    private fun onForwardFailed(workspaceId: String, rule: SshForwardRule, error: Throwable) {
        val key = keyOf(workspaceId, rule.id)
        forwarders.remove(key)
        if (!desired.contains(key)) {
            updateStatus(key) { it.copy(running = false, starting = false, error = null) }
            return
        }
        val attempt = (_state.value[key]?.retryCount ?: 0) + 1
        val delayMillis = retryDelay(attempt)
        Log.w(TAG, "Forward $rule lost, retry #$attempt in ${delayMillis}ms", error)
        updateStatus(key, workspaceId = workspaceId, rule = rule) {
            it.copy(running = false, starting = true, error = error.userMessage(), retryCount = attempt)
        }
        retryJobs.remove(key)?.cancel()
        retryJobs[key] = appScope.launch {
            delay(delayMillis)
            retryJobs.remove(key)
            if (desired.contains(key)) open(workspaceId, rule, attempt)
        }
    }

    private fun retryDelay(attempt: Int): Long {
        var delayMillis = RETRY_INITIAL_DELAY_MS
        repeat(attempt.coerceAtLeast(1) - 1) {
            delayMillis = (delayMillis * 2).coerceAtMost(RETRY_MAX_DELAY_MS)
        }
        return delayMillis
    }

    private fun updateStatus(
        key: String,
        workspaceId: String? = null,
        rule: SshForwardRule? = null,
        block: (SshForwardStatus) -> SshForwardStatus,
    ) {
        _state.value = _state.value.toMutableMap().apply {
            val current = this[key] ?: SshForwardStatus(
                workspaceId = workspaceId ?: key.substringBefore('/'),
                workspaceName = "",
                ruleId = rule?.id ?: key.substringAfter('/'),
                localEndpoint = rule?.localEndpoint.orEmpty(),
                remoteEndpoint = rule?.remoteEndpoint.orEmpty(),
            )
            this[key] = block(current)
        }
        syncForegroundService()
    }

    /**
     * 转发状态一变就同步前台服务: 有隧道就让服务保活进程, 全停掉就让服务退出。
     *
     * 只在 [updateStatus] 里调用, 因为它是所有状态变化的唯一出口。
     */
    private fun syncForegroundService() {
        val shouldRun = desired.isNotEmpty()
        if (shouldRun == serviceRequested) return
        serviceRequested = shouldRun
        if (shouldRun) {
            SshForwardService.sync(context)
        } else {
            SshForwardService.stop(context)
        }
    }

    private fun Throwable.userMessage(): String = message?.takeIf { it.isNotBlank() } ?: toString()

    companion object {
        private fun keyOf(workspaceId: String, ruleId: String) = "$workspaceId/$ruleId"
    }
}
