package me.rerere.rikkahub.data.tavern

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TavernScriptUrlMatcherTest {

    @Test
    fun `matches OpenAI chat completions`() {
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.openai.com/v1/chat/completions",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `matches Claude messages and legacy completions`() {
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.anthropic.com/v1/messages",
                bridgePort = 47891,
            )
        )
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.openai.com/v1/completions",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `matches OpenAI responses endpoints`() {
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.openai.com/v1/responses",
                bridgePort = 47891,
            )
        )
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://proxy.example.com/custom/responses",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `matches Gemini generateContent and streamGenerateContent`() {
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-pro:generateContent",
                bridgePort = 47891,
            )
        )
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-pro:streamGenerateContent?alt=sse",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `matches Tavern style chat-completions generate endpoint`() {
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://example.com/chat-completions/generate",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `does not match non POST methods`() {
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "GET",
                url = "https://api.openai.com/v1/chat/completions",
                bridgePort = 47891,
            )
        )
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "DELETE",
                url = "https://api.openai.com/v1/responses",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `does not match non LLM endpoints`() {
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.openai.com/v1/models",
                bridgePort = 47891,
            )
        )
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://example.com/v1/embeddings",
                bridgePort = 47891,
            )
        )
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://example.com/api/chat-completions/list",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `does not match non http urls`() {
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "not a url /v1/chat/completions",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `excludes the loopback bridge port`() {
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "http://127.0.0.1:47891/upstream",
                bridgePort = 47891,
            )
        )
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "http://localhost:47891/req/abc",
                bridgePort = 47891,
            )
        )
        // 另一个端口的回环地址不算桥接内部请求，仍按路径匹配
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "http://127.0.0.1:8080/v1/chat/completions",
                bridgePort = 47891,
            )
        )
    }

    @Test
    fun `excludes requests with the bypass header`() {
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.openai.com/v1/chat/completions",
                bridgePort = 47891,
                hasBypassHeader = true,
            )
        )
    }

    @Test
    fun `matches paths regardless of case and trailing slashes`() {
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.openai.com/V1/Chat/Completions/",
                bridgePort = 0,
            )
        )
        assertTrue(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://example.com/v1/messages/",
                bridgePort = 0,
            )
        )
        assertFalse(
            TavernScriptUrlMatcher.shouldBridge(
                method = "POST",
                url = "https://api.openai.com/v1/chat/completions",
                bridgePort = 0,
                hasBypassHeader = true,
            )
        )
    }
}
