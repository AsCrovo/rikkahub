package me.rerere.rikkahub.utils

import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.resolveDiceRolls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiceUtilsTest {
    @Test
    fun `text without a placeholder is returned unchanged`() {
        val text = "普通文本，没有骰子"
        assertEquals(text, text.resolveDiceRolls())
    }

    @Test
    fun `full range placeholder resolves to a number inside the range`() {
        repeat(50) {
            val result = "roll {{dice:1-20}}".resolveDiceRolls().removePrefix("roll ").toInt()
            assertTrue("expected 1-20 but was $result", result in 1..20)
        }
    }

    @Test
    fun `chinese keyword and range separator resolve`() {
        repeat(50) {
            val result = "{{骰子:1至6}}".resolveDiceRolls().toInt()
            assertTrue("expected 1-6 but was $result", result in 1..6)
        }
    }

    @Test
    fun `single argument is a one to n shorthand`() {
        repeat(50) {
            val result = "{{dice:6}}".resolveDiceRolls().toInt()
            assertTrue("expected 1-6 but was $result", result in 1..6)
        }
    }

    @Test
    fun `square bracket form resolves too`() {
        repeat(50) {
            val result = "[dice:1~6]".resolveDiceRolls().toInt()
            assertTrue("expected 1-6 but was $result", result in 1..6)
        }
    }

    @Test
    fun `reversed bounds are normalized`() {
        repeat(50) {
            val result = "{{dice:20-1}}".resolveDiceRolls().toInt()
            assertTrue("expected 1-20 but was $result", result in 1..20)
        }
    }

    @Test
    fun `a fixed range always yields the same value`() {
        assertEquals("7", "{{dice:7-7}}".resolveDiceRolls())
    }

    @Test
    fun `multiple placeholders in one message each resolve`() {
        val result = "{{dice:1-1}} / {{dice:2-2}} / {{骰子:3-3}}".resolveDiceRolls()
        assertEquals("1 / 2 / 3", result)
    }

    @Test
    fun `malformed placeholder is left untouched`() {
        val text = "{{dice:abc}}"
        assertEquals(text, text.resolveDiceRolls())
    }

    @Test
    fun `list level resolver only rewrites text parts`() {
        val parts = listOf(
            UIMessagePart.Text("{{dice:5-5}}"),
            UIMessagePart.Reasoning("{{dice:5-5}}"),
        )
        val resolved = parts.resolveDiceRolls()

        assertEquals("5", (resolved[0] as UIMessagePart.Text).text)
        assertEquals("{{dice:5-5}}", (resolved[1] as UIMessagePart.Reasoning).reasoning)
    }

    private fun assertSame(expected: String, actual: String) {
        assertEquals(expected, actual)
    }
}
