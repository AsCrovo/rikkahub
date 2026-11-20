package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.repository.SshForwardManager
import me.rerere.rikkahub.data.repository.SshForwardStatus
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.ssh.SshForwardRule
import java.util.UUID

data class SshForwardEditorState(
    val ruleId: String? = null,
    val localPort: String = "",
    val remoteHost: String = "127.0.0.1",
    val remotePort: String = "",
    val localhostOnly: Boolean = true,
    val autoStart: Boolean = false,
) {
    /** 空表示合法; 非空是错误文案的资源 id 或原文 */
    fun validate(existing: List<SshForwardRule>): SshForwardEditorError? {
        val local = localPort.toIntOrNull()
            ?: return SshForwardEditorError.InvalidPort
        if (local !in 1..65535) return SshForwardEditorError.InvalidPort
        val remote = remotePort.toIntOrNull()
            ?: return SshForwardEditorError.InvalidPort
        if (remote !in 1..65535) return SshForwardEditorError.InvalidPort
        if (remoteHost.isBlank()) return SshForwardEditorError.InvalidHost
        if (existing.any { it.id != ruleId && it.localPort == local }) {
            return SshForwardEditorError.DuplicateLocalPort
        }
        return null
    }

    fun toRule(): SshForwardRule = SshForwardRule(
        id = ruleId ?: UUID.randomUUID().toString(),
        localPort = localPort.toInt(),
        remoteHost = remoteHost.trim(),
        remotePort = remotePort.toInt(),
        localhostOnly = localhostOnly,
        autoStart = autoStart,
    )

    companion object {
        fun from(rule: SshForwardRule) = SshForwardEditorState(
            ruleId = rule.id,
            localPort = rule.localPort.toString(),
            remoteHost = rule.remoteHost,
            remotePort = rule.remotePort.toString(),
            localhostOnly = rule.localhostOnly,
            autoStart = rule.autoStart,
        )
    }
}

sealed interface SshForwardEditorError {
    data object InvalidPort : SshForwardEditorError
    data object InvalidHost : SshForwardEditorError
    data object DuplicateLocalPort : SshForwardEditorError
}

data class SshForwardState(
    val loading: Boolean = true,
    val workspace: WorkspaceEntity? = null,
    val rules: List<SshForwardRule> = emptyList(),
    val statuses: Map<String, SshForwardStatus> = emptyMap(),
    val editor: SshForwardEditorState? = null,
    val editorError: SshForwardEditorError? = null,
    val pendingDelete: SshForwardRule? = null,
    val error: String? = null,
)

/**
 * 端口转发页面的状态。
 *
 * 规则本身存在工作区的 ssh_config 里, 运行状态来自 [SshForwardManager], 两者分开:
 * [rules] 是配置, [statuses] 是本进程里隧道是否活着。
 */
class SshForwardVM(
    private val workspaceId: String,
    private val repository: WorkspaceRepository,
    private val forwardManager: SshForwardManager,
) : ViewModel() {

    private val _state = MutableStateFlow(SshForwardState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.listFlow().collect { workspaces ->
                val workspace = workspaces.firstOrNull { it.id == workspaceId }
                _state.update {
                    it.copy(
                        loading = false,
                        workspace = workspace,
                        rules = workspace?.sshSettings()?.forwardRules.orEmpty(),
                    )
                }
            }
        }
        viewModelScope.launch {
            forwardManager.state.collect { statuses ->
                _state.update {
                    it.copy(
                        // manager 用 "工作区/规则" 做 key, 界面按规则 id 查
                        statuses = statuses.values
                            .filter { status -> status.workspaceId == workspaceId }
                            .associateBy { status -> status.ruleId }
                    )
                }
            }
        }
    }

    fun start(rule: SshForwardRule) = forwardManager.start(workspaceId, rule)

    fun stop(rule: SshForwardRule) = forwardManager.stop(workspaceId, rule.id)

    fun toggle(rule: SshForwardRule) {
        if (forwardManager.isRunning(workspaceId, rule.id)) stop(rule) else start(rule)
    }

    fun startAll() = _state.value.rules.forEach { forwardManager.start(workspaceId, it) }

    fun stopAll() = forwardManager.stopAll(workspaceId)

    fun editNew() {
        _state.update { it.copy(editor = SshForwardEditorState(), editorError = null) }
    }

    fun edit(rule: SshForwardRule) {
        _state.update { it.copy(editor = SshForwardEditorState.from(rule), editorError = null) }
    }

    fun updateEditor(transform: (SshForwardEditorState) -> SshForwardEditorState) {
        _state.update { it.copy(editor = it.editor?.let(transform), editorError = null) }
    }

    fun dismissEditor() {
        _state.update { it.copy(editor = null, editorError = null) }
    }

    fun askDelete(rule: SshForwardRule) {
        _state.update { it.copy(pendingDelete = rule) }
    }

    fun dismissDelete() {
        _state.update { it.copy(pendingDelete = null) }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun saveEditor() {
        val editor = _state.value.editor ?: return
        val existing = _state.value.rules
        val invalid = editor.validate(existing)
        if (invalid != null) {
            _state.update { it.copy(editorError = invalid) }
            return
        }
        val rule = editor.toRule()
        val updated = existing.filterNot { it.id == rule.id } + rule
        persist(updated) {
            // 新加的规则如果标了自动启用, 立刻打开
            if (rule.autoStart) forwardManager.start(workspaceId, rule)
        }
    }

    fun delete(rule: SshForwardRule) {
        forwardManager.stop(workspaceId, rule.id)
        persist(_state.value.rules.filterNot { it.id == rule.id })
    }

    private fun persist(rules: List<SshForwardRule>, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.setForwardRules(workspaceId, rules) }
                .onSuccess {
                    _state.update { it.copy(editor = null, editorError = null, pendingDelete = null) }
                    onSaved()
                }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: error.toString()) }
                }
        }
    }
}
