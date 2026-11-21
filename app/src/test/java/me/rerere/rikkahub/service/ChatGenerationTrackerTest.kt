package me.rerere.rikkahub.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatGenerationTrackerTest {

    @Test
    fun `starts empty`() {
        ChatGenerationTracker.clear()
        assertEquals(0, ChatGenerationTracker.activeCount)
        assertNull(ChatGenerationTracker.latest())
    }

    @Test
    fun `acquire registers a generation`() {
        ChatGenerationTracker.clear()
        ChatGenerationTracker.acquire("gen-1", "conv-1", SessionActivity.Generating)

        assertEquals(1, ChatGenerationTracker.activeCount)
        val entry = ChatGenerationTracker.latest()
        assertEquals("conv-1", entry?.conversationId)
        assertEquals(SessionActivity.Generating, entry?.activity)
    }

    @Test
    fun `release removes only its own generation`() {
        ChatGenerationTracker.clear()
        ChatGenerationTracker.acquire("gen-1", "conv-1", SessionActivity.Generating)
        ChatGenerationTracker.acquire("gen-2", "conv-2", SessionActivity.Compressing)

        ChatGenerationTracker.release("gen-1")

        assertEquals(1, ChatGenerationTracker.activeCount)
        // 剩下的那条仍在, 前台服务不应该退出
        assertEquals("conv-2", ChatGenerationTracker.latest()?.conversationId)
        assertEquals(SessionActivity.Compressing, ChatGenerationTracker.latest()?.activity)
    }

    @Test
    fun `release of unknown id is a no-op`() {
        ChatGenerationTracker.clear()
        ChatGenerationTracker.acquire("gen-1", "conv-1", SessionActivity.Generating)

        ChatGenerationTracker.release("missing")

        assertEquals(1, ChatGenerationTracker.activeCount)
    }

    @Test
    fun `releasing twice is idempotent`() {
        ChatGenerationTracker.clear()
        ChatGenerationTracker.acquire("gen-1", "conv-1", SessionActivity.Generating)

        ChatGenerationTracker.release("gen-1")
        ChatGenerationTracker.release("gen-1")

        assertEquals(0, ChatGenerationTracker.activeCount)
        assertNull(ChatGenerationTracker.latest())
    }

    @Test
    fun `latest wins for the notification text`() {
        ChatGenerationTracker.clear()
        ChatGenerationTracker.acquire("gen-1", "conv-1", SessionActivity.Generating)
        ChatGenerationTracker.acquire("gen-2", "conv-2", SessionActivity.Compressing)

        assertEquals("conv-2", ChatGenerationTracker.latest()?.conversationId)
    }

    @Test
    fun `state flow reflects the registry`() {
        ChatGenerationTracker.clear()
        assertFalse(ChatGenerationTracker.generations.value.isNotEmpty())

        ChatGenerationTracker.acquire("gen-1", "conv-1", SessionActivity.Generating)
        assertTrue(ChatGenerationTracker.generations.value.containsKey("gen-1"))

        ChatGenerationTracker.release("gen-1")
        assertFalse(ChatGenerationTracker.generations.value.isNotEmpty())
    }
}
