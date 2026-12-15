package me.rerere.rikkahub.data.tavern

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.service.ChatGenerationTracker
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSource
import okio.Pipe
import okio.buffer
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 酒馆脚本宿主运行状态。 */
sealed interface TavernRuntimeState {
    data object Disabled : TavernRuntimeState
    data object Starting : TavernRuntimeState
    data class Ready(val port: Int, val scriptCount: Int, val fetchHooked: Boolean) : TavernRuntimeState
    data class Error(val message: String) : TavernRuntimeState
}

/** WebView 控制台日志条目。 */
data class TavernConsoleLog(
    val level: String,
    val message: String,
    val source: String,
    val line: Int,
    val timestamp: Long = System.currentTimeMillis(),
)

private data class BridgeResponseHead(
    val status: Int,
    val statusText: String,
    val headers: List<Pair<String, String>>,
)

/**
 * 持久化 WebView 酒馆脚本宿主：启动本机桥接服务、加载启用的脚本、把 OkHttp 出站的 LLM 请求
 * 交给 WebView 内被脚本劫持的 `window.fetch` 处理，并把响应头与流式响应体回传给原生。
 *
 * 构造时只登记设置流，不创建 WebView，也不启动桥接服务：这些都等到
 * `tavernScriptsEnabled == true` 时才按需在 [applyConfig] 里做。
 */
class TavernScriptRuntime(
    context: Context,
    private val settingsStore: SettingsStore,
    private val repository: TavernScriptRepository,
    private val directOkHttpClient: OkHttpClient,
    private val appScope: CoroutineScope,
) {
    /**
     * 给 Koin 用的构造：接 [AppScope] 而不是 [CoroutineScope]。
     *
     * 和 [SettingsStore] 一样保留宽类型的主构造函数，单测可以继续传 `TestScope`；
     * DI 侧只能传 AppScope，写 `get()` 也不会再被解析成 `CoroutineScope`。
     * 参数显式上转成 [CoroutineScope]：AppScope 是它的子类型，不上转的话这次委派会挑中自己。
     */
    constructor(
        context: Context,
        settingsStore: SettingsStore,
        repository: TavernScriptRepository,
        directOkHttpClient: OkHttpClient,
        appScope: AppScope,
    ) : this(
        context = context,
        settingsStore = settingsStore,
        repository = repository,
        directOkHttpClient = directOkHttpClient,
        appScope = appScope as CoroutineScope,
    )

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val contextWrapper = MutableContextWrapper(appContext)

    private val _state = MutableStateFlow<TavernRuntimeState>(TavernRuntimeState.Disabled)
    val state: StateFlow<TavernRuntimeState> = _state.asStateFlow()

    private val _logs = MutableStateFlow<List<TavernConsoleLog>>(emptyList())
    val logs: StateFlow<List<TavernConsoleLog>> = _logs.asStateFlow()

    /** WebView 渲染进程崩溃重建后自增，界面用它作为 AndroidView 的 key 重新挂载。 */
    private val _viewGeneration = MutableStateFlow(0)
    val viewGeneration: StateFlow<Int> = _viewGeneration.asStateFlow()

    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var activityContext: Context? = null

    @Volatile
    private var bridgeServer: TavernScriptBridgeServer? = null

    private val scriptsRef = java.util.concurrent.atomic.AtomicReference<List<Pair<String, String>>>(emptyList())
    private val exchanges = java.util.concurrent.ConcurrentHashMap<String, BridgeExchange>()
    private val configChannel = Channel<TavernEngineConfig>(Channel.CONFLATED)
    private val engineLock = Any()

    @Volatile
    private var readyTimeoutJob: Job? = null

    @Volatile
    private var pendingOpenPanel: Boolean = false

    private var currentConfig: TavernEngineConfig = TavernEngineConfig()
    private var loadedSignature: List<Triple<String, String, String>> = emptyList()

    private data class TavernEngineConfig(
        val enabled: Boolean = false,
        val scripts: List<TavernScriptMeta> = emptyList(),
    ) {
        /** 影响宿主加载内容的签名：启用脚本的 id/文件名与顺序。 */
        val signature: List<Triple<String, String, String>>
            get() = scripts.map { Triple(it.id, it.fileName, it.name) }
    }

    private class BridgeExchange(
        val reqId: String,
        val isCanceled: () -> Boolean,
        val head: CompletableFuture<BridgeResponseHead> = CompletableFuture(),
        val pipe: Pipe = Pipe(256L * 1024L),
        val chunks: Channel<ByteArray> = Channel(Channel.UNLIMITED),
        val sink: BufferedSink = pipe.sink.buffer(),
    ) {
        @Volatile
        var consumer: Job? = null

        @Volatile
        var cancelWatcher: Job? = null

        @Volatile
        var errorMessage: String? = null

        @Volatile
        var completed: Boolean = false

        @Volatile
        var finished: Boolean = false
    }

    init {
        // 设置变化：启停、切换脚本启用状态/增删脚本时自动启动/重载/停用宿主
        appScope.launch {
            settingsStore.settingsFlow
                .map { settings ->
                    TavernEngineConfig(
                        enabled = settings.tavernScriptsEnabled,
                        scripts = settings.tavernScripts,
                    )
                }
                .distinctUntilChanged()
                .collect { config -> configChannel.trySend(config) }
        }
        // 串行处理配置变更，避免并发启停
        appScope.launch {
            for (config in configChannel) {
                runCatching { applyConfig(config) }
                    .onFailure { error ->
                        Log.e(TAG, "applyConfig failed", error)
                        _state.value = TavernRuntimeState.Error(error.message ?: "启动失败")
                    }
            }
        }
        // 后台生成保活：有生成任务时确保 WebView 计时器与 JS 不被暂停
        appScope.launch {
            ChatGenerationTracker.generations
                .map { it.isNotEmpty() }
                .distinctUntilChanged()
                .collect { active ->
                    if (active) {
                        mainHandler.post {
                            webView?.let { view ->
                                view.onResume()
                                view.resumeTimers()
                            }
                        }
                    }
                }
        }
    }

    // region 供 UI 调用

    /**
     * 把持久的 WebView 挂到当前 Activity 上。必须使用 Activity Context，
     * 否则 `<select>` 或 JS 对话框会因 BadTokenException 崩溃。
     */
    fun attachToActivity(activityContext: Context): WebView {
        // Compose 的 AndroidView 传进来的可能是 ContextThemeWrapper，先解包到真正的 Activity
        val unwrapped = findActivity(activityContext) ?: activityContext
        this.activityContext = unwrapped
        contextWrapper.baseContext = unwrapped
        val view = ensureWebViewOnMain()
        view.onResume()
        view.resumeTimers()
        (view.parent as? ViewGroup)?.removeView(view)
        val settings = settingsStore.settingsFlow.value
        if (settings.tavernScriptsEnabled && bridgeServer == null) {
            configChannel.trySend(snapshotConfig())
        }
        return view
    }

    /** 页面退出时仅解绑，不销毁 WebView。 */
    fun detachFromActivity() {
        val action = {
            webView?.let { view ->
                (view.parent as? ViewGroup)?.removeView(view)
            }
            contextWrapper.baseContext = appContext
            activityContext = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    /** 重载宿主页面（保留 localStorage）。 */
    fun reload() {
        if (!settingsStore.settingsFlow.value.tavernScriptsEnabled) return
        appScope.launch {
            loadScripts(settingsStore.settingsFlow.value)
            withContext(Dispatchers.Main) {
                if (bridgeServer == null) {
                    // 之前启动失败（Error）时重新走一遍启动流程
                    loadedSignature = emptyList()
                    configChannel.trySend(snapshotConfig())
                    return@withContext
                }
                beginStarting()
                ensureWebViewOnMain()
                loadHostOnMain()
                scheduleReadyTimeout()
            }
        }
    }

    /** 打开脚本自己的控制面板（卢克之光调用 `window.__AR6__.openPanel()`）。 */
    fun openPanel() {
        pendingOpenPanel = true
        tryEvaluateOpenPanel()
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    /** 当前设置是否启用且至少有一个启用脚本。 */
    fun isActive(): Boolean {
        val settings = settingsStore.settingsFlow.value
        return settings.tavernScriptsEnabled && settings.tavernScripts.any { it.enabled }
    }

    /** 桥接服务当前监听的端口，未启动时为 0。 */
    fun currentBridgePort(): Int = bridgeServer?.port ?: 0

    // endregion

    // region 引擎生命周期

    private suspend fun applyConfig(config: TavernEngineConfig) {
        val previous = currentConfig
        currentConfig = config
        if (!config.enabled) {
            shutdownEngine()
            _state.value = TavernRuntimeState.Disabled
            loadedSignature = emptyList()
            return
        }
        val enabledScripts = config.scripts.filter { it.enabled }
        loadScripts(settingsStore.settingsFlow.value)
        val signature = enabledScripts.map { Triple(it.id, it.fileName, it.name) }
        val unchanged = signature == loadedSignature && bridgeServer != null &&
            _state.value is TavernRuntimeState.Ready
        loadedSignature = signature
        if (bridgeServer != null && unchanged) {
            return
        }
        if (enabledScripts.isEmpty()) {
            // 全局启用但没有启用脚本：保留服务但不加载脚本
            if (bridgeServer == null) {
                startEngine()
            } else {
                reloadHost()
            }
            return
        }
        if (bridgeServer == null) {
            startEngine()
        } else {
            reloadHost()
        }
        if (previous.enabled != config.enabled) {
            Log.i(TAG, "Tavern scripts enabled=${config.enabled} scripts=${enabledScripts.size}")
        }
    }

    private suspend fun loadScripts(settings: Settings) {
        val enabled = settings.tavernScripts.filter { it.enabled }
        val loaded = withContext(Dispatchers.IO) {
            enabled.mapNotNull { meta ->
                val content = repository.readScript(meta) ?: return@mapNotNull null
                meta.name.ifBlank { meta.id } to content
            }
        }
        scriptsRef.set(loaded)
    }

    private suspend fun startEngine() {
        if (bridgeServer != null) {
            reloadHost()
            return
        }
        beginStarting()
        val token = TavernScriptBridgeServer.generateToken()
        val server = withContext(Dispatchers.IO) {
            TavernScriptBridgeServer(
                directOkHttpClient = directOkHttpClient,
                scriptProvider = { scriptsRef.get() },
                scriptCountProvider = { scriptsRef.get().size },
                token = token,
            ).also { it.start() }
        }
        bridgeServer = server
        Log.i(TAG, "Bridge server started on 127.0.0.1:${server.port}")
        withContext(Dispatchers.Main) {
            ensureWebViewOnMain()
            loadHostOnMain()
        }
        scheduleReadyTimeout()
    }

    private fun beginStarting() {
        readyTimeoutJob?.cancel()
        readyTimeoutJob = null
        _state.value = TavernRuntimeState.Starting
    }

    private fun scheduleReadyTimeout() {
        readyTimeoutJob?.cancel()
        readyTimeoutJob = appScope.launch {
            kotlinx.coroutines.delay(READY_TIMEOUT_MS)
            if (_state.value is TavernRuntimeState.Starting) {
                Log.e(TAG, "Tavern script host did not report ready within ${READY_TIMEOUT_MS}ms")
                _state.value = TavernRuntimeState.Error("脚本宿主加载超时")
            }
        }
    }

    private suspend fun reloadHost() {
        withContext(Dispatchers.Main) {
            if (bridgeServer == null) return@withContext
            beginStarting()
            ensureWebViewOnMain()
            loadHostOnMain()
            scheduleReadyTimeout()
        }
    }

    private fun shutdownEngine() {
        readyTimeoutJob?.cancel()
        readyTimeoutJob = null
        exchanges.values.toList().forEach { failExchange(it, "Tavern scripts disabled") }
        exchanges.clear()
        val server = bridgeServer
        bridgeServer = null
        if (server != null) {
            appScope.launch(Dispatchers.IO) {
                runCatching { server.stop() }
            }
        }
        mainHandler.post {
            webView?.let { view ->
                runCatching { view.stopLoading() }
                runCatching { view.loadUrl("about:blank") }
            }
        }
    }

    private fun loadHostOnMain() {
        val server = bridgeServer ?: return
        val view = ensureWebViewOnMain()
        val hostUrl = "http://${TavernScriptBridgeServer.HOST}:${server.port}/host?token=${server.token}"
        view.loadUrl(hostUrl)
    }

    // endregion

    // region WebView 创建与配置

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun ensureWebViewOnMain(): WebView {
        webView?.let { return it }
        val view = WebView(contextWrapper)
        view.setBackgroundColor(Color.TRANSPARENT)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        view.webViewClient = object : WebViewClient() {
            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return handleNavigation(url)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                return handleNavigation(request?.url?.toString())
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                Log.w(
                    TAG,
                    "WebView render process gone, didCrash=${detail?.didCrash()}",
                )
                val destroyed = view ?: return true
                if (destroyed === webView) {
                    runCatching { (destroyed.parent as? ViewGroup)?.removeView(destroyed) }
                    runCatching { destroyed.destroy() }
                    webView = null
                    _viewGeneration.update { it + 1 }
                    mainHandler.post {
                        if (currentConfig.enabled && bridgeServer != null) {
                            beginStarting()
                            ensureWebViewOnMain()
                            loadHostOnMain()
                            scheduleReadyTimeout()
                        }
                    }
                }
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage): Boolean {
                addLog(
                    level = consoleMessage.messageLevel().name,
                    message = consoleMessage.message().orEmpty(),
                    source = consoleMessage.sourceId().orEmpty(),
                    line = consoleMessage.lineNumber(),
                )
                return true
            }

            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                return showJsDialog { activity ->
                    AlertDialog.Builder(activity)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                        .setOnCancelListener { result?.cancel() }
                        .show()
                }.let { handled ->
                    if (!handled) result?.cancel()
                    true
                }
            }

            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                val handled = showJsDialog { activity ->
                    AlertDialog.Builder(activity)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                        .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                        .setOnCancelListener { result?.cancel() }
                        .show()
                }
                if (!handled) result?.cancel()
                return true
            }

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult?,
            ): Boolean {
                val handled = showJsDialog { activity ->
                    val input = EditText(activity).apply {
                        setText(defaultValue.orEmpty())
                    }
                    AlertDialog.Builder(activity)
                        .setMessage(message)
                        .setView(input)
                        .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm(input.text.toString()) }
                        .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                        .setOnCancelListener { result?.cancel() }
                        .show()
                }
                if (!handled) result?.cancel()
                return true
            }
        }
        view.addJavascriptInterface(NativeBridge(), "__RikkaNative")
        webView = view
        // 无界面首次创建时也保持计时器运行，避免切后台后脚本被暂停
        view.onResume()
        view.resumeTimers()
        return view
    }

    /**
     * 仅允许 WebView 停留在本机桥接服务上；外部链接交给系统浏览器。
     * 返回 true 表示已拦截，不再交给 WebView 加载。
     */
    private fun handleNavigation(url: String?): Boolean {
        val target = url?.trim().orEmpty()
        if (target.isEmpty() || target == "about:blank") return false
        val port = bridgeServer?.port ?: 0
        val hostPrefix = "http://${TavernScriptBridgeServer.HOST}:$port/"
        if (port > 0 && target.startsWith(hostPrefix)) return false
        val context = activityContext ?: appContext
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { Log.w(TAG, "Failed to open external url: $target", it) }
        return true
    }

    /** 仅在挂载了 Activity 时展示 JS 对话框；隐藏态返回 false 由调用方取消防卡死。 */
    private fun showJsDialog(show: (Activity) -> Unit): Boolean {
        val activity = findActivity(activityContext)
        if (activity == null || activity.isFinishing || activity.isDestroyed) return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post {
                val current = findActivity(activityContext)
                if (current != null && !current.isFinishing && !current.isDestroyed) {
                    show(current)
                }
            }
            return true
        }
        return runCatching {
            show(activity)
            true
        }.getOrDefault(false)
    }

    private fun addLog(level: String, message: String, source: String, line: Int) {
        val entry = TavernConsoleLog(
            level = level,
            message = message,
            source = source,
            line = line,
        )
        _logs.update { current ->
            val next = if (current.size >= MAX_LOGS) {
                current.drop(current.size - MAX_LOGS + 1) + entry
            } else {
                current + entry
            }
            next
        }
    }

    private fun tryEvaluateOpenPanel() {
        val server = bridgeServer ?: return
        if (_state.value !is TavernRuntimeState.Ready) return
        val view = webView ?: return
        if (!pendingOpenPanel) return
        pendingOpenPanel = false
        view.post {
            runCatching {
                view.evaluateJavascript(
                    "window.__RIKKA_BRIDGE__&&window.__RIKKA_BRIDGE__.openPanel()",
                    null,
                )
            }.onFailure { Log.w(TAG, "openPanel evaluateJavascript failed", it) }
        }
        Log.d(TAG, "openPanel requested on port ${server.port}")
    }

    /** Compose 传入的 Context 可能是 ContextThemeWrapper 等包装类型，逐层解包到 Activity。 */
    private fun findActivity(context: Context?): Activity? {
        var current = context
        while (current != null) {
            if (current is Activity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
    }

    // endregion

    // region 被拦截请求的执行

    /**
     * 由 [me.rerere.rikkahub.data.ai.AIRequestInterceptor] 调用。
     * 返回 null 表示不拦截，交回 OkHttp 正常发送。
     */
    fun executeIntercepted(request: Request, call: okhttp3.Call): Response? {
        val settings = settingsStore.settingsFlow.value
        if (!settings.tavernScriptsEnabled) return null
        if (settings.tavernScripts.none { it.enabled }) return null

        val server = awaitBridgeServer(call) ?: return null
        val reqId = TavernScriptBridgeServer.newRequestId()
        val bodyBytes = runCatching {
            val requestBody = request.body
            if (requestBody == null) {
                ByteArray(0)
            } else {
                val buffer = Buffer()
                requestBody.writeTo(buffer)
                buffer.readByteArray()
            }
        }.getOrElse { error ->
            throw IOException("读取请求体失败: ${error.message}", error)
        }
        val headers = request.headers.map { it.first to it.second }
        server.registerIntercepted(
            reqId = reqId,
            request = BridgeInterceptedRequest(
                targetUrl = request.url.toString(),
                method = request.method,
                headers = headers,
                body = bodyBytes,
            ),
        )

        val exchange = BridgeExchange(reqId = reqId, isCanceled = { call.isCanceled() })
        exchanges[reqId] = exchange
        exchange.consumer = startChunkConsumer(exchange)
        exchange.cancelWatcher = startCancelWatcher(exchange)

        val view = webView
        if (view == null) {
            cleanupExchange(exchange)
            throw IOException("酒馆脚本宿主尚未就绪")
        }
        view.post {
            runCatching {
                view.evaluateJavascript(
                    "window.__RIKKA_BRIDGE__&&window.__RIKKA_BRIDGE__.dispatch('$reqId')",
                    null,
                )
            }.onFailure { error ->
                Log.w(TAG, "dispatch evaluateJavascript failed", error)
                failExchange(exchange, error.message ?: "dispatch failed")
            }
        }

        val head = awaitResponseHead(exchange, call)
        return buildOkHttpResponse(request, exchange, head)
    }

    /** 响应体开始流式返回后，OkHttp 调用被取消不会再走 awaitResponseHead 的轮询，这里持续盯着。 */
    private fun startCancelWatcher(exchange: BridgeExchange): Job = appScope.launch {
        while (isActive) {
            kotlinx.coroutines.delay(100)
            if (exchange.finished) break
            if (exchange.isCanceled()) {
                abortExchange(exchange)
                break
            }
        }
    }

    private fun awaitBridgeServer(call: okhttp3.Call): TavernScriptBridgeServer? {
        val deadline = System.currentTimeMillis() + READY_TIMEOUT_MS
        while (true) {
            if (call.isCanceled()) throw IOException("Canceled")
            val server = bridgeServer
            when (val state = _state.value) {
                is TavernRuntimeState.Ready -> {
                    if (server != null && server.port > 0) return server
                }

                is TavernRuntimeState.Disabled, is TavernRuntimeState.Error -> {
                    // 刚打开开关时设置流可能还没来得及启宿主，按最新设置再触发一次
                    configChannel.trySend(snapshotConfig())
                }

                TavernRuntimeState.Starting -> Unit
            }
            if (System.currentTimeMillis() >= deadline) {
                val state = _state.value
                if (state is TavernRuntimeState.Disabled) return null
                val reason = (state as? TavernRuntimeState.Error)?.message
                    ?: "酒馆脚本宿主未在 ${READY_TIMEOUT_MS / 1000} 秒内就绪"
                throw IOException(reason)
            }
            try {
                Thread.sleep(100)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Interrupted while waiting for tavern script host", e)
            }
        }
    }

    private fun startChunkConsumer(exchange: BridgeExchange): Job = appScope.launch(Dispatchers.IO) {
        try {
            for (chunk in exchange.chunks) {
                exchange.sink.write(chunk)
                exchange.sink.flush()
            }
            if (!exchange.completed && exchange.errorMessage != null) {
                runCatching { exchange.pipe.cancel() }
                return@launch
            }
            runCatching { exchange.sink.close() }
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) {
                runCatching { exchange.pipe.cancel() }
                throw error
            }
            runCatching { exchange.pipe.cancel() }
        }
    }

    private fun awaitResponseHead(exchange: BridgeExchange, call: okhttp3.Call): BridgeResponseHead {
        val deadline = System.currentTimeMillis() + HEAD_TIMEOUT_MS
        while (true) {
            if (call.isCanceled()) {
                abortExchange(exchange)
                throw IOException("Canceled")
            }
            try {
                return exchange.head.get(100, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (System.currentTimeMillis() >= deadline) {
                    abortExchange(exchange)
                    throw IOException("等待酒馆脚本处理请求超时")
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                abortExchange(exchange)
                throw IOException("Interrupted while waiting for tavern script response", e)
            } catch (e: ExecutionException) {
                cleanupExchange(exchange)
                throw IOException("酒馆脚本处理请求失败: ${e.cause?.message ?: e.message}", e.cause)
            }
        }
    }

    private fun buildOkHttpResponse(
        request: Request,
        exchange: BridgeExchange,
        head: BridgeResponseHead,
    ): Response {
        val headersBuilder = Headers.Builder()
        var contentType: String? = null
        head.headers.forEach { (name, value) ->
            if (name.lowercase() in STRIPPED_RESPONSE_HEADERS) return@forEach
            if (name.equals("Content-Type", ignoreCase = true)) contentType = value
            runCatching { headersBuilder.add(name, value) }
        }
        val mediaType = contentType?.toMediaTypeOrNull()
        val source = object : ForwardingSource(exchange.pipe.source) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (exchange.isCanceled() || exchange.errorMessage == "Canceled") {
                    abortExchange(exchange)
                    throw IOException("Canceled")
                }
                return try {
                    super.read(sink, byteCount)
                } catch (error: IOException) {
                    val message = exchange.errorMessage
                    if (message != null) throw IOException(message, error) else throw error
                }
            }

            override fun close() {
                try {
                    super.close()
                } finally {
                    cleanupExchange(exchange)
                }
            }
        }
        val body = source.buffer().asResponseBody(mediaType, -1L)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(head.status)
            .message(head.statusText.ifBlank { "OK" })
            .headers(headersBuilder.build())
            .body(body)
            .build()
    }

    private fun abortExchange(exchange: BridgeExchange) {
        if (exchange.finished) return
        val server = bridgeServer
        val view = webView
        if (view != null) {
            view.post {
                runCatching {
                    val script = "window.__RIKKA_BRIDGE__&&window.__RIKKA_BRIDGE__.abort('${exchange.reqId}')"
                    view.evaluateJavascript(script, null)
                }
            }
        }
        server?.unregisterIntercepted(exchange.reqId)
        failExchange(exchange, "Canceled")
    }

    private fun failExchange(exchange: BridgeExchange, message: String) {
        exchange.errorMessage = message
        exchange.cancelWatcher?.cancel()
        if (!exchange.head.isDone) {
            exchange.head.completeExceptionally(IOException(message))
        }
        exchange.chunks.close()
        exchange.consumer?.cancel()
        runCatching { exchange.pipe.cancel() }
        exchange.finished = true
        exchanges.remove(exchange.reqId)
        bridgeServer?.unregisterIntercepted(exchange.reqId)
    }

    private fun cleanupExchange(exchange: BridgeExchange) {
        if (exchange.finished) return
        exchange.finished = true
        exchange.cancelWatcher?.cancel()
        exchanges.remove(exchange.reqId)
        bridgeServer?.unregisterIntercepted(exchange.reqId)
        val view = webView
        if (view != null) {
            view.post {
                runCatching {
                    val script = "window.__RIKKA_BRIDGE__&&window.__RIKKA_BRIDGE__.abort('${exchange.reqId}')"
                    view.evaluateJavascript(script, null)
                }
            }
        }
        exchange.consumer?.cancel()
        exchange.chunks.close()
        runCatching { exchange.pipe.cancel() }
    }

    // endregion

    // region JS 桥接回调

    private inner class NativeBridge {
        @JavascriptInterface
        fun onReady(token: String, scriptCount: Int, hooked: Boolean) {
            val server = bridgeServer ?: return
            if (token != server.token) return
            server.onWebReady(scriptCount, hooked)
            readyTimeoutJob?.cancel()
            readyTimeoutJob = null
            _state.value = TavernRuntimeState.Ready(
                port = server.port,
                scriptCount = scriptCount,
                fetchHooked = hooked,
            )
            Log.i(TAG, "Tavern host ready: scripts=$scriptCount fetchHooked=$hooked port=${server.port}")
            tryEvaluateOpenPanel()
        }

        @JavascriptInterface
        fun onHead(token: String, reqId: String, status: Int, statusText: String, headersJson: String) {
            val server = bridgeServer ?: return
            if (token != server.token) return
            val exchange = exchanges[reqId] ?: return
            val headers = parseHeadersJson(headersJson)
            exchange.head.complete(BridgeResponseHead(status, statusText, headers))
        }

        @JavascriptInterface
        fun onChunkBase64(token: String, reqId: String, base64: String) {
            val server = bridgeServer ?: return
            if (token != server.token) return
            val exchange = exchanges[reqId] ?: return
            val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
            if (bytes == null) {
                failExchange(exchange, "响应数据解码失败")
                return
            }
            exchange.chunks.trySend(bytes)
        }

        @JavascriptInterface
        fun onComplete(token: String, reqId: String) {
            val server = bridgeServer ?: return
            if (token != server.token) return
            val exchange = exchanges[reqId] ?: return
            exchange.completed = true
            exchange.chunks.close()
        }

        @JavascriptInterface
        fun onError(token: String, reqId: String, message: String) {
            val server = bridgeServer ?: return
            if (token != server.token) return
            val exchange = exchanges[reqId] ?: return
            Log.w(TAG, "Bridge request $reqId failed: $message")
            failExchange(exchange, message.ifBlank { "脚本处理请求失败" })
        }
    }

    private fun parseHeadersJson(headersJson: String): List<Pair<String, String>> {
        if (headersJson.isBlank()) return emptyList()
        return runCatching {
            val element = kotlinx.serialization.json.Json.parseToJsonElement(headersJson)
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return emptyList()
            obj.mapNotNull { (name, value) ->
                val text = (value as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: return@mapNotNull null
                name to text
            }
        }.getOrDefault(emptyList())
    }

    // endregion

    private fun snapshotConfig(): TavernEngineConfig {
        val settings = settingsStore.settingsFlow.value
        return TavernEngineConfig(
            enabled = settings.tavernScriptsEnabled,
            scripts = settings.tavernScripts,
        )
    }

    companion object {
        private const val TAG = "TavernScriptRuntime"
        private const val MAX_LOGS = 200
        private const val READY_TIMEOUT_MS = 15_000L
        private const val HEAD_TIMEOUT_MS = 10 * 60 * 1000L
        private val STRIPPED_RESPONSE_HEADERS = setOf(
            "content-encoding",
            "transfer-encoding",
            "content-length",
            "connection",
        )
    }
}
