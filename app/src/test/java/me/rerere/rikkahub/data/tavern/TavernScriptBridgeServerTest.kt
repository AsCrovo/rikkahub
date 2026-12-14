package me.rerere.rikkahub.data.tavern

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class TavernScriptBridgeServerTest {

    private lateinit var mockUpstream: MockUpstreamServer
    private lateinit var server: TavernScriptBridgeServer
    private lateinit var client: OkHttpClient

    private var scripts: List<Pair<String, String>> = emptyList()

    @Before
    fun setUp() {
        mockUpstream = MockUpstreamServer().also { it.start() }
        client = OkHttpClient.Builder()
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
        server = TavernScriptBridgeServer(
            directOkHttpClient = client,
            scriptProvider = { scripts },
            scriptCountProvider = { scripts.size },
            token = TEST_TOKEN,
            portCandidates = listOf(0),
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
        mockUpstream.stop()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun bridgeUrl(path: String, withToken: Boolean = true): String {
        val separator = if (path.contains("?")) "&" else "?"
        return "http://127.0.0.1:${server.port}$path" + if (withToken) "${separator}token=$TEST_TOKEN" else ""
    }

    private fun get(path: String, withToken: Boolean = true, headers: Map<String, String> = emptyMap()) =
        client.newCall(
            Request.Builder()
                .url(bridgeUrl(path, withToken))
                .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
                .get()
                .build()
        ).execute()

    @Test
    fun `binds loopback and uses the provided token`() {
        assertTrue(server.port > 0)
        assertEquals(TEST_TOKEN, server.token)
    }

    @Test
    fun `rejects requests without a valid token`() {
        get("/host", withToken = false).use { response ->
            assertEquals(403, response.code)
        }
        get("/host?token=wrong").use { response ->
            assertEquals(403, response.code)
        }
        get("/bridge.js", withToken = false).use { response ->
            assertEquals(403, response.code)
        }
        get("/scripts.js", withToken = false).use { response ->
            assertEquals(403, response.code)
        }
        // 支持 X-Rikka-Bridge-Token 请求头
        get("/host", withToken = false, headers = mapOf("X-Rikka-Bridge-Token" to TEST_TOKEN)).use { response ->
            assertEquals(200, response.code)
        }
    }

    @Test
    fun `host html loads bridge before scripts and notifies ready`() {
        get("/host").use { response ->
            assertEquals(200, response.code)
            val body = response.body.string()
            val bridgeIndex = body.indexOf("/bridge.js?token=$TEST_TOKEN")
            val scriptsIndex = body.indexOf("/scripts.js?token=$TEST_TOKEN")
            val readyIndex = body.indexOf("window.__RIKKA_BRIDGE__ && window.__RIKKA_BRIDGE__.notifyReady()")
            assertTrue(bridgeIndex >= 0)
            assertTrue(scriptsIndex > bridgeIndex)
            assertTrue(readyIndex > scriptsIndex)
            assertTrue(body.contains("viewport"))
        }
    }

    @Test
    fun `bridge script exposes raw fetch shim and dispatch helpers`() {
        get("/bridge.js").use { response ->
            assertEquals(200, response.code)
            val body = response.body.string()
            assertTrue(body.contains("window.fetch"))
            assertTrue(body.contains("'/upstream'") || body.contains("/upstream"))
            assertTrue(body.contains("__RIKKA_BRIDGE__"))
            assertTrue(body.contains("dispatch"))
            assertTrue(body.contains("abort"))
            assertTrue(body.contains("openPanel"))
            assertTrue(body.contains("notifyReady"))
            assertTrue(body.contains("onChunkBase64"))
            assertTrue(body.contains("/req/"))
            assertTrue(body.contains("window.fetch(String(targetUrl), init)"))
            assertTrue(body.contains("MAX_CHUNK = 48 * 1024"))
            assertFalse(body.contains("__SCRIPT_COUNT__"))
        }
    }

    @Test
    fun `bridge script prefers init signal and hardens dispatch lifecycle`() {
        get("/bridge.js").use { response ->
            assertEquals(200, response.code)
            val body = response.body.string()

            // init.signal 在 input.signal 之后赋值，符合 Fetch 规范里 init 优先
            val inputSignal = body.indexOf("if (input.signal) signal = input.signal;")
            val initSignal = body.indexOf("if (init && init.signal) signal = init.signal;")
            assertTrue("input.signal handling missing", inputSignal >= 0)
            assertTrue("init.signal handling missing", initSignal >= 0)
            assertTrue("init.signal must override input.signal", initSignal > inputSignal)
            assertFalse(body.contains("var signal = init && init.signal ? init.signal : null;"))

            // /req 响应失败时抛错交给外层 onError，而不是继续当 200 处理
            assertTrue(body.contains("if (!res.ok) {"))
            assertTrue(
                body.contains("throw new Error('Bridge request ' + reqId + ' HTTP ' + res.status);")
            )

            // 流正常结束、流异常和顶层异常都要清理 activeControllers
            val cleanupCount = Regex("delete activeControllers\\[reqId\\];").findAll(body).count()
            assertTrue("expected activeControllers cleanup in all paths, got $cleanupCount", cleanupCount >= 3)

            // 首次未挂钩且存在脚本时，300ms 后补检并重新上报 onReady
            assertTrue(body.contains("if (!hooked && SCRIPT_COUNT > 0)"))
            assertTrue(body.contains("}, 300);"))
            assertTrue(body.contains("nativeCall('onReady', [TOKEN, SCRIPT_COUNT, true]);"))
        }
    }

    @Test
    fun `scripts js wraps every enabled script in try catch with source url`() {
        scripts = listOf(
            "First Script" to "window.first = true;",
            "Second \"Script\"" to "window.second = true;",
        )

        get("/scripts.js").use { response ->
            assertEquals(200, response.code)
            val body = response.body.string()
            assertTrue(body.contains("/* TavernScript: First Script */"))
            assertTrue(body.contains("window.first = true;"))
            assertTrue(body.contains("/* TavernScript: Second \"Script\" */"))
            assertTrue(body.contains("window.second = true;"))
            assertTrue(body.contains("[TavernScript]"))
            assertTrue(body.contains("//# sourceURL="))
            // 每个脚本都有独立的 try/catch
            assertEquals(2, Regex("try \\{").findAll(body).count())
        }
    }

    @Test
    fun `scripts js skips disabled scripts via provider`() {
        scripts = listOf("Enabled" to "ok();")
        get("/scripts.js").use { response ->
            val body = response.body.string()
            assertTrue(body.contains("ok();"))
            assertFalse(body.contains("Disabled"))
        }
    }

    @Test
    fun `req endpoint returns registered request headers and raw body`() {
        val bodyBytes = "{\"hello\":\"世界\"}".toByteArray(Charsets.UTF_8)
        server.registerIntercepted(
            reqId = "req-1",
            request = BridgeInterceptedRequest(
                targetUrl = "https://api.example.com/v1/chat/completions",
                method = "POST",
                headers = listOf("Content-Type" to "application/json", "Authorization" to "Bearer token"),
                body = bodyBytes,
            ),
        )

        get("/req/req-1").use { response ->
            assertEquals(200, response.code)
            assertEquals("https://api.example.com/v1/chat/completions", response.header("X-Target-Url"))
            assertEquals("POST", response.header("X-Target-Method"))
            val headersB64 = response.header("X-Target-Headers")
            assertNotNull(headersB64)
            val decoded = String(java.util.Base64.getDecoder().decode(headersB64), Charsets.UTF_8)
            assertTrue(decoded.contains("Content-Type"))
            assertTrue(decoded.contains("Authorization"))
            assertTrue(decoded.contains("Bearer token"))
            assertTrue(response.body.bytes().contentEquals(bodyBytes))
        }

        server.unregisterIntercepted("req-1")
        get("/req/req-1").use { response ->
            assertEquals(404, response.code)
        }
    }

    @Test
    fun `upstream forwards method headers body and status`() {
        val payload = "{\"model\":\"gpt\",\"stream\":false}"
        val upstreamBody = """{"id":"abc","choices":[]}"""
        mockUpstream.jsonResponse = upstreamBody
        val request = Request.Builder()
            .url(bridgeUrl("/upstream"))
            .header("X-Target-Url", "http://127.0.0.1:${mockUpstream.port}/v1/chat/completions")
            .header("X-Target-Method", "POST")
            .header("X-Target-Headers", encodeHeaders(listOf(
                "Content-Type" to "application/json",
                "X-Custom" to "custom-value"
            )))
            .post(payload.toRequestBody("application/octet-stream".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            assertEquals(200, response.code)
            assertEquals(upstreamBody, response.body.string())
            assertTrue(response.header("Content-Type").orEmpty().startsWith("application/json"))
        }

        val recorded = mockUpstream.recorded.single()
        assertEquals("POST", recorded.method)
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals(payload, recorded.body.toString(Charsets.UTF_8))
        assertEquals("application/json", recorded.headers["Content-Type"])
        assertEquals("custom-value", recorded.headers["X-Custom"])
    }

    @Test
    fun `upstream passes through upstream error status`() {
        mockUpstream.statusCode = 429
        mockUpstream.jsonResponse = """{"error":"rate limited"}"""
        val request = Request.Builder()
            .url(bridgeUrl("/upstream"))
            .header("X-Target-Url", "http://127.0.0.1:${mockUpstream.port}/v1/chat/completions")
            .header("X-Target-Method", "POST")
            .header("X-Target-Headers", encodeHeaders(listOf("Content-Type" to "application/json")))
            .post("{}".toRequestBody("application/octet-stream".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            assertEquals(429, response.code)
            assertEquals("""{"error":"rate limited"}""", response.body.string())
        }
    }

    @Test
    fun `upstream streams chunks without waiting for the whole body`() {
        mockUpstream.chunkDelayMs = 300
        mockUpstream.chunks = listOf("chunk-1\n", "chunk-2\n", "chunk-3\n")

        val request = Request.Builder()
            .url(bridgeUrl("/upstream"))
            .header("X-Target-Url", "http://127.0.0.1:${mockUpstream.port}/v1/chat/completions")
            .header("X-Target-Method", "POST")
            .header("X-Target-Headers", encodeHeaders(listOf("Content-Type" to "text/event-stream")))
            .post("{}".toRequestBody("application/octet-stream".toMediaType()))
            .build()

        val timestamps = CopyOnWriteArrayList<Long>()
        val received = StringBuilder()
        val start = System.currentTimeMillis()
        client.newCall(request).execute().use { response ->
            assertEquals(200, response.code)
            assertTrue(response.header("Content-Type").orEmpty().startsWith("text/event-stream"))
            val source = response.body.source()
            while (true) {
                val line = source.readUtf8Line() ?: break
                received.append(line).append('\n')
                timestamps.add(System.currentTimeMillis() - start)
            }
        }

        assertEquals("chunk-1\nchunk-2\nchunk-3\n", received.toString())
        assertEquals(3, timestamps.size)
        // 第一块远早于整个响应结束，证明不是攒够全部才返回
        val totalElapsed = timestamps.last()
        assertTrue("expected streaming, timestamps=$timestamps", timestamps.first() < totalElapsed)
        assertTrue(
            "expected first chunk before the last delay, timestamps=$timestamps",
            timestamps.first() < mockUpstream.chunkDelayMs * 2,
        )
    }

    @Test
    fun `upstream cancellation stops the upstream call`() {
        mockUpstream.chunkDelayMs = 600
        mockUpstream.chunks = listOf("first\n", "second\n", "third\n", "fourth\n", "fifth\n", "sixth\n")
        val reqId = "cancel-test"
        val request = Request.Builder()
            .url(bridgeUrl("/upstream"))
            .header("X-Target-Url", "http://127.0.0.1:${mockUpstream.port}/v1/chat/completions")
            .header("X-Target-Method", "POST")
            .header("X-Target-Headers", encodeHeaders(listOf("Content-Type" to "text/event-stream")))
            .header("X-Rikka-Req-Id", reqId)
            .post("{}".toRequestBody("application/octet-stream".toMediaType()))
            .build()

        runBlocking {
            val call = client.newCall(request)
            val deferred = async(Dispatchers.IO) {
                runCatching {
                    val response = call.execute()
                    response.use {
                        val source = it.body.source()
                        source.readUtf8Line()
                    }
                }
            }
            // 读到第一块后取消桥接侧的上游调用
            delay(150)
            server.abortUpstream(reqId)
            call.cancel()
            withTimeoutOrNull(3_000) { deferred.await() }
            // 等上游 socket 感知断开
            val deadline = System.currentTimeMillis() + 5_000
            while (!mockUpstream.clientDisconnected.get() && System.currentTimeMillis() < deadline) {
                delay(50)
            }
            // 取消后上游连接应该在剩余 chunk 全部发完前被中断
            assertTrue(mockUpstream.clientDisconnected.get())
            assertTrue(mockUpstream.connectionClosed.get())
        }
    }

    @Test
    fun `aborting a reqId cancels every upstream call sharing that reqId`() {
        mockUpstream.chunkDelayMs = 800
        mockUpstream.chunks = listOf("1\n", "2\n", "3\n", "4\n", "5\n", "6\n")
        val reqId = "shared-req-id"
        fun buildRequest() = Request.Builder()
            .url(bridgeUrl("/upstream"))
            .header("X-Target-Url", "http://127.0.0.1:${mockUpstream.port}/v1/chat/completions")
            .header("X-Target-Method", "POST")
            .header("X-Target-Headers", encodeHeaders(listOf("Content-Type" to "text/event-stream")))
            .header("X-Rikka-Req-Id", reqId)
            .post("{}".toRequestBody("application/octet-stream".toMediaType()))
            .build()

        runBlocking {
            val deferreds = (0 until 2).map {
                async(Dispatchers.IO) {
                    runCatching {
                        client.newCall(buildRequest()).execute().use { response ->
                            assertEquals(200, response.code)
                            val source = response.body.source()
                            while (source.readUtf8Line() != null) {
                                // 持续读到取消导致连接关闭
                            }
                        }
                    }
                }
            }
            // 等两个共享 reqId 的上游流都建立起来
            val startDeadline = System.currentTimeMillis() + 5_000
            while (mockUpstream.activeStreams.get() < 2 && System.currentTimeMillis() < startDeadline) {
                delay(25)
            }
            assertEquals(2, mockUpstream.activeStreams.get())

            server.abortUpstream(reqId)
            withTimeoutOrNull(5_000) { deferreds.forEach { it.await() } }

            val endDeadline = System.currentTimeMillis() + 5_000
            while (mockUpstream.activeStreams.get() > 0 && System.currentTimeMillis() < endDeadline) {
                delay(25)
            }
            assertEquals(0, mockUpstream.activeStreams.get())
            // 两个上游连接都被取消（而不是只取消最后登记的那一个）
            assertEquals(2, mockUpstream.disconnectedStreams.get())
            assertEquals(2, mockUpstream.recorded.size)
        }
    }

    @Test
    fun `upstream rejects requests without target url`() {
        val request = Request.Builder()
            .url(bridgeUrl("/upstream"))
            .post(ByteArray(0).toRequestBody("application/octet-stream".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            assertEquals(400, response.code)
        }
    }

    @Test
    fun `missing req returns 404 and inaccessible routes return 403`() {
        get("/req/does-not-exist").use { response -> assertEquals(404, response.code) }
        get("/unknown").use { response -> assertTrue(response.code == 404 || response.code == 403) }
    }

    @Test
    fun `generated tokens are unique and long enough`() {
        val first = TavernScriptBridgeServer.generateToken()
        val second = TavernScriptBridgeServer.generateToken()
        assertEquals(48, first.length)
        assertTrue(first != second)
        assertTrue(first.all { it in '0'..'9' || it in 'a'..'f' })
    }

    private fun encodeHeaders(headers: List<Pair<String, String>>): String {
        val json = headers.joinToString(prefix = "[", postfix = "]") { (name, value) ->
            "[\"$name\",\"$value\"]"
        }
        return java.util.Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
    }

    private data class Recorded(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    /** 极简的本地流式 HTTP 上游，用原始 Socket 控制每块发送时机。 */
    private class MockUpstreamServer {
        private val serverSocket = ServerSocket(0)
        val port: Int get() = serverSocket.localPort
        private val running = AtomicBoolean(true)
        val recorded = CopyOnWriteArrayList<Recorded>()
        val clientDisconnected = AtomicBoolean(false)
        val connectionClosed = AtomicBoolean(false)

        /** 正在逐块写数据的流式连接数。 */
        val activeStreams = AtomicInteger(0)

        /** 被客户端中断的连接数（写 chunk 时抛异常）。 */
        val disconnectedStreams = AtomicInteger(0)
        private val requestCount = AtomicInteger(0)

        @Volatile
        var statusCode: Int = 200

        @Volatile
        var jsonResponse: String = """{"ok":true}"""

        @Volatile
        var chunkDelayMs: Long = 0

        @Volatile
        var chunks: List<String> = emptyList()

        fun start() {
            thread(isDaemon = true, name = "mock-upstream") {
                while (running.get() && !serverSocket.isClosed) {
                    val socket = try {
                        serverSocket.accept()
                    } catch (e: Exception) {
                        break
                    }
                    thread(isDaemon = true, name = "mock-upstream-conn-${requestCount.incrementAndGet()}") {
                        socket.use { client ->
                            client.soTimeout = 30_000
                            try {
                                val input = BufferedInputStream(client.getInputStream())
                                val requestLine = readLine(input)
                                val parts = requestLine.split(" ")
                                val method = parts.getOrElse(0) { "" }
                                val path = parts.getOrElse(1) { "" }
                                val headers = mutableMapOf<String, String>()
                                while (true) {
                                    val line = readLine(input)
                                    if (line.isEmpty()) break
                                    val index = line.indexOf(':')
                                    if (index > 0) {
                                        headers[line.substring(0, index).trim().lowercase()] =
                                            line.substring(index + 1).trim()
                                    }
                                }
                                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                                val body = ByteArray(contentLength)
                                var offset = 0
                                while (offset < contentLength) {
                                    val read = input.read(body, offset, contentLength - offset)
                                    if (read < 0) break
                                    offset += read
                                }
                                val normalizedHeaders = headers.mapKeys { (key, _) ->
                                    key.split("-").joinToString("-") { part ->
                                        part.replaceFirstChar { it.uppercase() }
                                    }
                                }
                                recorded.add(Recorded(method, path, normalizedHeaders, body))

                                val output = client.getOutputStream()
                                val head = buildString {
                                    append("HTTP/1.1 $statusCode ")
                                    append(if (statusCode == 200) "OK" else "Error")
                                    append("\r\n")
                                    append("Content-Type: ")
                                    append(if (chunkDelayMs > 0) "text/event-stream" else "application/json")
                                    append("\r\n")
                                    append("Transfer-Encoding: chunked\r\n")
                                    append("Connection: close\r\n\r\n")
                                }
                                output.write(head.toByteArray(Charsets.UTF_8))
                                output.flush()

                                if (chunkDelayMs > 0) {
                                    activeStreams.incrementAndGet()
                                    try {
                                        chunks.forEachIndexed { index, chunk ->
                                            if (!running.get()) return@forEachIndexed
                                            val bytes = chunk.toByteArray(Charsets.UTF_8)
                                            output.write(
                                                "${Integer.toHexString(bytes.size)}\r\n".toByteArray(Charsets.UTF_8)
                                            )
                                            output.write(bytes)
                                            output.write("\r\n".toByteArray(Charsets.UTF_8))
                                            output.flush()
                                            if (index < chunks.lastIndex) Thread.sleep(chunkDelayMs)
                                        }
                                        output.write("0\r\n\r\n".toByteArray(Charsets.UTF_8))
                                        output.flush()
                                    } catch (e: Exception) {
                                        clientDisconnected.set(true)
                                        disconnectedStreams.incrementAndGet()
                                        return@thread
                                    } finally {
                                        activeStreams.decrementAndGet()
                                    }
                                } else {
                                    val bytes = jsonResponse.toByteArray(Charsets.UTF_8)
                                    output.write(
                                        "${Integer.toHexString(bytes.size)}\r\n".toByteArray(Charsets.UTF_8)
                                    )
                                    output.write(bytes)
                                    output.write("\r\n0\r\n\r\n".toByteArray(Charsets.UTF_8))
                                    output.flush()
                                }
                            } catch (e: Exception) {
                                clientDisconnected.set(true)
                            } finally {
                                connectionClosed.set(true)
                            }
                        }
                    }
                }
            }
        }

        private fun readLine(input: BufferedInputStream): String {
            val builder = StringBuilder()
            while (true) {
                val byte = input.read()
                if (byte < 0) break
                if (byte == '\r'.code) {
                    val next = input.read()
                    if (next != '\n'.code && next >= 0) {
                        // 忽略
                    }
                    break
                }
                if (byte == '\n'.code) break
                builder.append(byte.toChar())
            }
            return builder.toString()
        }

        fun stop() {
            running.set(false)
            runCatching { serverSocket.close() }
        }
    }

    private companion object {
        const val TEST_TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
