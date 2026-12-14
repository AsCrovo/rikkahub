package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.tavern.TavernScriptRuntime
import me.rerere.rikkahub.data.tavern.TavernScriptUrlMatcher
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 把出站的 LLM 生成请求交给酒馆脚本宿主处理；脚本未启用或 URL 不匹配时原样放行。
 */
class AIRequestInterceptor(
    private val tavernScriptRuntime: TavernScriptRuntime? = null,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val runtime = tavernScriptRuntime ?: return chain.proceed(request)
        val bridgePort = runtime.currentBridgePort()
        val shouldBridge = TavernScriptUrlMatcher.shouldBridge(
            method = request.method,
            url = request.url.toString(),
            bridgePort = bridgePort,
            hasBypassHeader = request.header(TavernScriptUrlMatcher.BYPASS_HEADER) != null,
        )
        if (shouldBridge) {
            val response = runtime.executeIntercepted(request, chain.call())
            if (response != null) return response
        }
        return chain.proceed(request)
    }
}
