package me.rerere.rikkahub.data.tavern

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 判断一条出站请求是否应该交给 WebView 里的酒馆脚本处理。
 *
 * 规则对齐卢克之光 V13.0 的 `isGenerateUrl`：只拦截 POST 的 LLM 生成端点，
 * 桥接服务自己的环回请求（以及带 bypass 头的请求）永远放行。
 */
object TavernScriptUrlMatcher {
    const val BYPASS_HEADER = "X-Rikka-Tavern-Bypass"

    private const val LOOPBACK_HOST = "127.0.0.1"
    private const val LOCALHOST = "localhost"

    private val V1_LLM_PATH =
        Regex("/v1/(?:chat/completions|completions|responses|messages)\\b", RegexOption.IGNORE_CASE)
    private val CHAT_COMPLETIONS_PATH = Regex("/chat/completions\\b", RegexOption.IGNORE_CASE)
    private val CHAT_COMPLETIONS_GENERATE_PATH = Regex("/chat-completions/generate\\b", RegexOption.IGNORE_CASE)
    private val GEMINI_PATH = Regex(":(?:stream)?[gG]enerateContent\\b")

    /**
     * @param bridgePort 当前桥接服务监听的端口，<= 0 表示桥接服务还没启动
     * @param hasBypassHeader 请求是否带有 [BYPASS_HEADER]
     */
    fun shouldBridge(
        method: String,
        url: String,
        bridgePort: Int,
        hasBypassHeader: Boolean = false,
    ): Boolean {
        if (!method.equals("POST", ignoreCase = true)) return false
        if (hasBypassHeader) return false
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (isBridgeInternal(parsed.host, parsed.port, bridgePort)) return false
        return matchesLlmPath(parsed.encodedPath)
    }

    fun isBridgeInternal(host: String, port: Int, bridgePort: Int): Boolean {
        if (bridgePort <= 0 || port != bridgePort) return false
        return host == LOOPBACK_HOST || host.equals(LOCALHOST, ignoreCase = true)
    }

    fun matchesLlmPath(path: String): Boolean {
        if (path.isEmpty()) return false
        if (V1_LLM_PATH.containsMatchIn(path)) return true
        if (CHAT_COMPLETIONS_PATH.containsMatchIn(path) && !path.contains("/chat-completions/")) return true
        if (CHAT_COMPLETIONS_GENERATE_PATH.containsMatchIn(path)) return true
        val trimmed = path.trimEnd('/')
        if (trimmed.endsWith("/responses", ignoreCase = true)) return true
        if (trimmed.endsWith("/messages", ignoreCase = true)) return true
        if (GEMINI_PATH.containsMatchIn(path)) return true
        return false
    }
}
