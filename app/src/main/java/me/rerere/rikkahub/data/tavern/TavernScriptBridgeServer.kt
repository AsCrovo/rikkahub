package me.rerere.rikkahub.data.tavern

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

/**
 * 拦截请求在桥接服务里的登记项：WebView 里的桥接脚本用 `GET /req/{reqId}` 取回原始请求信息。
 */
data class BridgeInterceptedRequest(
    val targetUrl: String,
    val method: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray,
)

/**
 * 本地 Ktor CIO 环回桥接服务：WebView 里的酒馆脚本与 RikkaHub 原生网络栈之间的双向通道。
 *
 * 路由：
 * - `GET /host`：轻量宿主 HTML
 * - `GET /bridge.js`：`window.fetch` 底层垫片与 `window.__RIKKA_BRIDGE__`
 * - `GET /scripts.js`：拼接所有启用脚本
 * - `GET /req/{reqId}`：取回被拦截请求的目标、方法与请求体
 * - `POST /upstream`：用 [directOkHttpClient] 转发外部请求并把上游字节真流式写回
 *
 * 本类不依赖 Android API，可在 JVM 单测中直接启动。
 */
class TavernScriptBridgeServer(
    private val directOkHttpClient: OkHttpClient,
    private val scriptProvider: () -> List<Pair<String, String>>,
    private val scriptCountProvider: () -> Int = { scriptProvider().size },
    val token: String = generateToken(),
    private val portCandidates: List<Int> = PREFERRED_PORTS,
) {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    @Volatile
    var port: Int = 0
        private set

    private val interceptedRequests = ConcurrentHashMap<String, BridgeInterceptedRequest>()

    // 同一 reqId 可能对应多个并发上游调用（V13 重试/续接/副 API 复用 reqId），逐个记录避免覆盖
    private val activeUpstreamCalls = ConcurrentHashMap<String, MutableSet<okhttp3.Call>>()

    /** WebView 侧上报的就绪状态，供运行时读取。 */
    @Volatile
    var webScripts: Int = 0
        private set

    @Volatile
    var fetchHooked: Boolean = false
        private set

    fun onWebReady(scriptCount: Int, hooked: Boolean) {
        webScripts = scriptCount
        fetchHooked = hooked
    }

    fun registerIntercepted(reqId: String, request: BridgeInterceptedRequest) {
        interceptedRequests[reqId] = request
    }

    fun unregisterIntercepted(reqId: String) {
        interceptedRequests.remove(reqId)
        abortUpstream(reqId)
    }

    fun abortUpstream(reqId: String) {
        activeUpstreamCalls.computeIfPresent(reqId) { _, calls ->
            calls.toList().forEach { call -> runCatching { call.cancel() } }
            null
        }
    }

    /**
     * 启动服务，优先使用固定端口以保持 WebView 的 origin 稳定（localStorage 持久化依赖它），
     * 都不可用时退回系统分配的临时端口。
     */
    fun start(): Int {
        if (server != null && port > 0) return port
        val candidates = portCandidates + 0
        var lastError: Throwable? = null
        for (candidate in candidates) {
            val embedded = embeddedServer(CIO, port = candidate, host = HOST) {
                configureRoutes()
            }
            try {
                embedded.start(wait = false)
                val resolved = runBlocking { embedded.engine.resolvedConnectors() }
                    .firstOrNull()?.port
                    ?: candidate
                if (resolved > 0) {
                    server = embedded
                    port = resolved
                    return resolved
                }
                embedded.stop(0, 0)
            } catch (t: Throwable) {
                lastError = t
                runCatching { embedded.stop(0, 0) }
            }
        }
        throw IOException("无法启动酒馆脚本桥接服务", lastError)
    }

    fun stop() {
        activeUpstreamCalls.values.forEach { calls ->
            calls.toList().forEach { call -> runCatching { call.cancel() } }
        }
        activeUpstreamCalls.clear()
        interceptedRequests.clear()
        runCatching { server?.stop(500, 1000) }
        server = null
        port = 0
    }

    private fun Application.configureRoutes() {
        routing {
            get("/host") {
                if (!authorized(call)) return@get call.respondForbidden()
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                call.respondText(hostHtml(token), ContentType.Text.Html.withCharset(Charsets.UTF_8))
            }

            get("/bridge.js") {
                if (!authorized(call)) return@get call.respondForbidden()
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                call.respondText(
                    bridgeScript(
                        port = port,
                        token = token,
                        scriptCount = scriptCountProvider(),
                    ),
                    ContentType.Application.JavaScript.withCharset(Charsets.UTF_8),
                )
            }

            get("/scripts.js") {
                if (!authorized(call)) return@get call.respondForbidden()
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                val scripts = scriptProvider()
                call.respondOutputStream(
                    contentType = ContentType.Application.JavaScript.withCharset(Charsets.UTF_8),
                    status = HttpStatusCode.OK,
                ) {
                    scripts.forEach { (name, content) ->
                        val safeName = name.replace("\n", " ").replace("\r", " ")
                        val scriptUrl = "rikka-tavern://script/${safeName.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                        write("/* TavernScript: $safeName */\n".toByteArray(Charsets.UTF_8))
                        write("try {\n".toByteArray(Charsets.UTF_8))
                        write(content.toByteArray(Charsets.UTF_8))
                        write(
                            "\n} catch (e) { console.error('[TavernScript]', ${jsonString(
                                safeName
                            )}, e); }\n".toByteArray(Charsets.UTF_8)
                        )
                        write("//# sourceURL=$scriptUrl\n\n".toByteArray(Charsets.UTF_8))
                        flush()
                    }
                }
            }

            get("/req/{reqId}") {
                if (!authorized(call)) return@get call.respondForbidden()
                val reqId = call.parameters["reqId"].orEmpty()
                val entry = interceptedRequests[reqId]
                if (entry == null) {
                    call.respondText("Not Found", status = HttpStatusCode.NotFound)
                    return@get
                }
                call.response.headers.append(HEADER_TARGET_URL, entry.targetUrl)
                call.response.headers.append(HEADER_TARGET_METHOD, entry.method)
                call.response.headers.append(HEADER_TARGET_HEADERS, encodeHeaders(entry.headers))
                call.respondBytes(entry.body, contentType = ContentType.Application.OctetStream)
            }

            post("/upstream") {
                if (!authorized(call)) return@post call.respondForbidden()
                handleUpstream(call)
            }
        }
    }

    private suspend fun ApplicationCall.respondForbidden() = respondText(
        text = "Forbidden",
        status = HttpStatusCode.Forbidden,
    )

    private fun authorized(call: ApplicationCall): Boolean {
        val queryToken = call.request.queryParameters["token"]
        val headerToken = call.request.headers[HEADER_TOKEN]
        val provided = queryToken ?: headerToken ?: return false
        return MessageDigest.isEqual(provided.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))
    }

    private suspend fun handleUpstream(call: ApplicationCall) {
        val targetUrl = call.request.headers[HEADER_TARGET_URL]
        if (targetUrl.isNullOrBlank()) {
            call.respondText("Missing $HEADER_TARGET_URL", status = HttpStatusCode.BadRequest)
            return
        }
        val targetMethod = call.request.headers[HEADER_TARGET_METHOD]?.takeIf { it.isNotBlank() } ?: "POST"
        val targetHeaders = decodeHeaders(call.request.headers[HEADER_TARGET_HEADERS])
        val bodyBytes = call.receiveChannel().toByteArray()
        val reqId = call.request.headers[HEADER_REQ_ID].orEmpty()
        val body = bodyBytes.toRequestBody(
            contentType = targetHeaders.firstOrNull { it.first.equals("Content-Type", ignoreCase = true) }
                ?.second?.toMediaTypeOrNull()
        )
        val requestBuilder = Request.Builder()
            .url(targetUrl)
            .method(targetMethod.uppercase(), if (targetMethod.equals("GET", true) ||
                targetMethod.equals("HEAD", true)) {
                null
            } else {
                body
            })
        targetHeaders.forEach { (name, value) ->
            if (name.equals("Content-Length", ignoreCase = true)) return@forEach
            if (name.equals("Host", ignoreCase = true)) return@forEach
            runCatching { requestBuilder.addHeader(name, value) }
        }
        val request = requestBuilder.build()
        val upstreamCall = directOkHttpClient.newCall(request)
        if (reqId.isNotEmpty()) {
            activeUpstreamCalls.compute(reqId) { _, calls ->
                (calls ?: ConcurrentHashMap.newKeySet()).apply { add(upstreamCall) }
            }
        }
        // 客户端断开/请求协程被取消时立即取消上游 OkHttp 调用
        val completionHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) runCatching { upstreamCall.cancel() }
        }

        var response: Response? = null
        try {
            val upstream = withContext(Dispatchers.IO) { upstreamCall.execute() }
            response = upstream
            val upstreamContentType = upstream.body?.contentType()
                ?.let { raw -> runCatching { ContentType.parse(raw.toString()) }.getOrNull() }
                ?: ContentType.Application.OctetStream
            upstream.headers.forEach { (name, value) ->
                if (name.lowercase() !in STRIPPED_RESPONSE_HEADERS &&
                    !name.equals("Content-Type", ignoreCase = true)
                ) {
                    call.response.headers.append(name, value)
                }
            }
            val upstreamBody = upstream.body
            call.respondOutputStream(
                contentType = upstreamContentType,
                status = HttpStatusCode.fromValue(upstream.code),
            ) {
                if (upstreamBody != null) {
                    val buffer = ByteArray(RESPONSE_BUFFER_SIZE)
                    val input = upstreamBody.byteStream()
                    while (true) {
                        if (upstreamCall.isCanceled()) break
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        write(buffer, 0, read)
                        flush()
                    }
                }
            }
        } catch (e: IOException) {
            if (response == null) {
                if (!call.response.isCommitted) {
                    call.respondText(
                        text = "Upstream error: ${e.message ?: "unknown"}",
                        status = HttpStatusCode.BadGateway,
                    )
                }
            } else {
                throw e
            }
        } finally {
            completionHandle.dispose()
            if (reqId.isNotEmpty()) {
                activeUpstreamCalls.computeIfPresent(reqId) { _, calls ->
                    calls.remove(upstreamCall)
                    if (calls.isEmpty()) null else calls
                }
            }
            runCatching { response?.close() }
        }
    }

    /** 服务端生成的外部请求转发脚本，全部在 WebView 中执行。 */
    private fun bridgeScript(port: Int, token: String, scriptCount: Int): String {
        val baseUrl = "http://$HOST:$port"
        return BRIDGE_JS
            .replace("__BASE_URL__", baseUrl)
            .replace("__TOKEN__", token)
            .replace("__SCRIPT_COUNT__", scriptCount.toString())
    }

    private fun encodeHeaders(headers: List<Pair<String, String>>): String {
        val array: JsonArray = buildJsonArray {
            headers.forEach { (name, value) ->
                add(buildJsonArray {
                    add(JsonPrimitive(name))
                    add(JsonPrimitive(value))
                })
            }
        }
        return java.util.Base64.getEncoder()
            .encodeToString(array.toString().toByteArray(Charsets.UTF_8))
    }

    private fun decodeHeaders(encoded: String?): List<Pair<String, String>> {
        if (encoded.isNullOrBlank()) return emptyList()
        return runCatching {
            val decoded = String(java.util.Base64.getDecoder().decode(encoded), Charsets.UTF_8)
            val array = Json.parseToJsonElement(decoded).jsonArray
            array.mapNotNull { element ->
                val pair = element.jsonArray
                val name = pair.getOrNull(0)?.jsonPrimitive?.content ?: return@mapNotNull null
                val value = pair.getOrNull(1)?.jsonPrimitive?.content ?: return@mapNotNull null
                name to value
            }
        }.getOrDefault(emptyList())
    }

    private fun jsonString(value: String): String = JsonPrimitive(value).toString()

    companion object {
        const val HOST = "127.0.0.1"
        val PREFERRED_PORTS = (47891..47910).toList()
        const val HEADER_TOKEN = "X-Rikka-Bridge-Token"
        const val HEADER_TARGET_URL = "X-Target-Url"
        const val HEADER_TARGET_METHOD = "X-Target-Method"
        const val HEADER_TARGET_HEADERS = "X-Target-Headers"
        const val HEADER_REQ_ID = "X-Rikka-Req-Id"
        private const val RESPONSE_BUFFER_SIZE = 16 * 1024
        private val STRIPPED_RESPONSE_HEADERS = setOf(
            "content-encoding",
            "transfer-encoding",
            "content-length",
            "connection",
        )

        fun generateToken(): String {
            val bytes = ByteArray(24)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun newRequestId(): String = Uuid.random().toString()

        val HOST_HTML: String = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover">
            <title>Tavern Scripts Host</title>
            <style>
            html, body {
              margin: 0;
              padding: 0;
              width: 100%;
              height: 100%;
              background: transparent;
              overflow: hidden;
              font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
              color-scheme: light;
            }
            </style>
            </head>
            <body>
            <script src="/bridge.js?token=__TOKEN__"></script>
            <script src="/scripts.js?token=__TOKEN__"></script>
            <script>window.__RIKKA_BRIDGE__ && window.__RIKKA_BRIDGE__.notifyReady();</script>
            </body>
            </html>
        """.trimIndent()

        private val BRIDGE_JS = """
            (function () {
              'use strict';
              var BASE_URL = '__BASE_URL__';
              var TOKEN = '__TOKEN__';
              var BRIDGE_ORIGIN = BASE_URL;
              var SCRIPT_COUNT = __SCRIPT_COUNT__;
              var rawFetch = window.fetch.bind(window);
              var activeControllers = Object.create(null);
              var signalReqIds = typeof WeakMap === 'function' ? new WeakMap() : null;

              function isBridgeUrl(url) {
                try {
                  if (typeof url === 'string') {
                    return url.indexOf(BRIDGE_ORIGIN) === 0 || url.indexOf('/') === 0 && url.indexOf('//') !== 0;
                  }
                  if (url && typeof url.url === 'string') {
                    return url.url.indexOf(BRIDGE_ORIGIN) === 0;
                  }
                } catch (e) {}
                return false;
              }

              function encodeHeaders(headers) {
                var arr = [];
                try {
                  if (!headers) return '';
                  if (typeof headers.forEach === 'function' && !Array.isArray(headers)) {
                    headers.forEach(function (value, name) { arr.push([String(name), String(value)]); });
                  } else if (Array.isArray(headers)) {
                    for (var i = 0; i < headers.length; i++) {
                      if (headers[i] && headers[i].length >= 2) arr.push([String(headers[i][0]), String(headers[i][1])]);
                    }
                  } else if (typeof headers === 'object') {
                    for (var name in headers) {
                      if (Object.prototype.hasOwnProperty.call(headers, name)) {
                        arr.push([String(name), String(headers[name])]);
                      }
                    }
                  }
                } catch (e) {}
                var bytes = new TextEncoder().encode(JSON.stringify(arr));
                var binary = '';
                for (var j = 0; j < bytes.length; j++) binary += String.fromCharCode(bytes[j]);
                return btoa(binary);
              }

              function rawFetchShim(input, init) {
                if (isBridgeUrl(input)) {
                  return rawFetch(input, init);
                }
                var url = '';
                var method = 'GET';
                var headers = null;
                var body = null;
                var signal = null;
                if (typeof input === 'string') {
                  url = input;
                } else if (input && typeof input === 'object') {
                  url = String(input.url || '');
                  if (input.method) method = String(input.method);
                  if (input.headers) headers = input.headers;
                  if (input.signal) signal = input.signal;
                  if (input.body != null && !init) body = input.body;
                }
                if (init && typeof init === 'object') {
                  if (init.method) method = String(init.method);
                  if (init.headers) headers = init.headers;
                  if (init.body != null) body = init.body;
                }
                // Fetch 规范：init.signal 优先于 Request.signal
                if (init && init.signal) signal = init.signal;
                var reqId = '';
                try {
                  if (signal && signalReqIds && typeof signalReqIds.get === 'function') {
                    reqId = String(signalReqIds.get(signal) || '');
                  }
                } catch (e) {}
                var encodedHeaders = encodeHeaders(headers);
                var requestInit = {
                  method: 'POST',
                  headers: {
                    'X-Rikka-Bridge-Token': TOKEN,
                    'X-Target-Url': url,
                    'X-Target-Method': method,
                    'X-Target-Headers': encodedHeaders,
                    'X-Rikka-Req-Id': reqId,
                    'Content-Type': 'application/octet-stream'
                  },
                  body: body == null ? null : body,
                  signal: signal
                };
                if (body == null && input && typeof input === 'object' && typeof input.clone === 'function' && input.body != null) {
                  return input.clone().text().then(function (text) {
                    requestInit.body = text;
                    return rawFetch(BASE_URL + '/upstream', requestInit);
                  });
                }
                return rawFetch(BASE_URL + '/upstream', requestInit);
              }
              rawFetchShim.__rikkaRaw = true;

              window.fetch = rawFetchShim;

              function b64FromUint8(bytes) {
                var binary = '';
                var chunk = 0x8000;
                for (var i = 0; i < bytes.length; i += chunk) {
                  binary += String.fromCharCode.apply(null, bytes.subarray(i, Math.min(i + chunk, bytes.length)));
                }
                return btoa(binary);
              }

              function plainHeaders(resp) {
                var out = {};
                try {
                  if (resp && resp.headers && typeof resp.headers.forEach === 'function') {
                    resp.headers.forEach(function (value, name) { out[String(name)] = String(value); });
                  }
                } catch (e) {}
                return out;
              }

              function nativeCall(name, args) {
                try {
                  if (window.__RikkaNative && typeof window.__RikkaNative[name] === 'function') {
                    return window.__RikkaNative[name].apply(window.__RikkaNative, args);
                  }
                } catch (e) {
                  console.error('[RikkaBridge] native call failed', name, e);
                }
              }

              function dispatch(reqId) {
                var ac = null;
                try {
                  ac = new AbortController();
                } catch (e) {}
                if (ac) activeControllers[reqId] = ac;
                try {
                  if (ac && ac.signal && signalReqIds) signalReqIds.set(ac.signal, reqId);
                } catch (e) {}
                var reqUrl = BASE_URL + '/req/' + encodeURIComponent(reqId) + '?token=' + encodeURIComponent(TOKEN);
                rawFetch(reqUrl, { method: 'GET', headers: { 'X-Rikka-Bridge-Token': TOKEN } })
                  .then(function (res) {
                    if (!res.ok) {
                      throw new Error('Bridge request ' + reqId + ' HTTP ' + res.status);
                    }
                    var targetUrl = res.headers.get('X-Target-Url') || '';
                    var targetMethod = res.headers.get('X-Target-Method') || 'POST';
                    var headersB64 = res.headers.get('X-Target-Headers') || '';
                    return res.arrayBuffer().then(function (buf) {
                      var bodyBytes = new Uint8Array(buf);
                      var decoder = new TextDecoder();
                      var targetHeaders = [];
                      try {
                        var enc = atob(headersB64);
                        var bytes = new Uint8Array(enc.length);
                        for (var i = 0; i < enc.length; i++) bytes[i] = enc.charCodeAt(i);
                        targetHeaders = JSON.parse(decoder.decode(bytes));
                      } catch (e) {
                        targetHeaders = [];
                      }
                      var plain = {};
                      if (Array.isArray(targetHeaders)) {
                        for (var k = 0; k < targetHeaders.length; k++) {
                          var entry = targetHeaders[k];
                          if (entry && entry.length >= 2) plain[String(entry[0])] = String(entry[1]);
                        }
                      }
                      var bodyString = '';
                      if (bodyBytes.length > 0) {
                        try {
                          bodyString = decoder.decode(bodyBytes);
                        } catch (e) {
                          bodyString = '';
                        }
                      }
                      var init = {
                        method: String(targetMethod || 'POST'),
                        headers: plain
                      };
                      if (init.method !== 'GET' && init.method !== 'HEAD' && bodyBytes.length > 0) {
                        init.body = bodyString;
                      }
                      if (ac && ac.signal) init.signal = ac.signal;
                      return window.fetch(String(targetUrl), init);
                    });
                  })
                  .then(function (resp) {
                    nativeCall('onHead', [TOKEN, reqId, resp.status, resp.statusText || '', JSON.stringify(plainHeaders(resp))]);
                    if (resp && resp.body && typeof resp.body.getReader === 'function') {
                      var reader = resp.body.getReader();
                      var MAX_CHUNK = 48 * 1024;
                      var pump = function () {
                        return reader.read().then(function (result) {
                          if (result.done) {
                            delete activeControllers[reqId];
                            nativeCall('onComplete', [TOKEN, reqId]);
                            return;
                          }
                          var value = result.value;
                          if (value && value.length) {
                            for (var offset = 0; offset < value.length; offset += MAX_CHUNK) {
                              var slice = value.subarray(offset, Math.min(offset + MAX_CHUNK, value.length));
                              nativeCall('onChunkBase64', [TOKEN, reqId, b64FromUint8(slice)]);
                            }
                          }
                          return pump();
                        });
                      };
                      return pump().catch(function (err) {
                        delete activeControllers[reqId];
                        nativeCall('onError', [TOKEN, reqId, String(err && err.message || err)]);
                      });
                    }
                    return resp.arrayBuffer().then(function (buf) {
                      var bytes = new Uint8Array(buf);
                      for (var offset = 0; offset < bytes.length; offset += 48 * 1024) {
                        var slice = bytes.subarray(offset, Math.min(offset + 48 * 1024, bytes.length));
                        nativeCall('onChunkBase64', [TOKEN, reqId, b64FromUint8(slice)]);
                      }
                      delete activeControllers[reqId];
                      nativeCall('onComplete', [TOKEN, reqId]);
                    });
                  })
                  .catch(function (err) {
                    delete activeControllers[reqId];
                    nativeCall('onError', [TOKEN, reqId, String(err && err.message || err)]);
                  });
              }

              function abort(reqId) {
                var ac = activeControllers[reqId];
                if (ac) {
                  try { ac.abort(); } catch (e) {}
                  delete activeControllers[reqId];
                }
              }

              function openPanel() {
                try {
                  if (window.__AR6__ && typeof window.__AR6__.openPanel === 'function') {
                    window.__AR6__.openPanel();
                    return true;
                  }
                } catch (e) {
                  console.error('[RikkaBridge] openPanel failed', e);
                }
                return false;
              }

              function notifyReady() {
                var hooked = window.fetch !== rawFetchShim;
                nativeCall('onReady', [TOKEN, SCRIPT_COUNT, hooked]);
                if (!hooked && SCRIPT_COUNT > 0) {
                  // 有些脚本异步替换 window.fetch，300ms 后补检一次
                  setTimeout(function () {
                    if (window.fetch !== rawFetchShim) {
                      nativeCall('onReady', [TOKEN, SCRIPT_COUNT, true]);
                    }
                  }, 300);
                }
              }

              window.__RIKKA_BRIDGE__ = {
                rawFetch: rawFetch,
                dispatch: dispatch,
                abort: abort,
                openPanel: openPanel,
                notifyReady: notifyReady,
                isReady: true,
                token: TOKEN
              };
              window.__RIKKA_NATIVE_FETCH__ = rawFetch;
              window.__RIKKA_BRIDGE_ORIGIN__ = BASE_URL;
            })();
        """.trimIndent()

        fun hostHtml(token: String): String = HOST_HTML.replace("__TOKEN__", token)
    }
}
