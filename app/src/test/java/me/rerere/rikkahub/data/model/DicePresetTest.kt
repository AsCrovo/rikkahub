package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DicePresetTest {
    @Test
    fun `named preset without range markers shows name and range`() {
        assertEquals("D6 (1~6)", DicePreset(min = 1, max = 6, name = "D6").displayLabel)
    }

    @Test
    fun `named preset already containing a range keeps the name as is`() {
        assertEquals("攻击 (2~8)", DicePreset(min = 2, max = 8, name = "攻击 (2~8)").displayLabel)
        assertEquals("1-100", DicePreset(min = 1, max = 100, name = "1-100").displayLabel)
        assertEquals("3~9", DicePreset(min = 3, max = 9, name = "3~9").displayLabel)
    }

    @Test
    fun `unnamed preset starting at one is shown as a d expression`() {
        assertEquals("D20 (1~20)", DicePreset(min = 1, max = 20, name = "").displayLabel)
    }

    @Test
    fun `unnamed preset with another lower bound is shown as a bare range`() {
        assertEquals("5~10", DicePreset(min = 5, max = 10, name = "").displayLabel)
    }

    @Test
    fun `blank name falls back to the range label`() {
        assertEquals("D6 (1~6)", DicePreset(min = 1, max = 6, name = "   ").displayLabel)
    }

    @Test
    fun `default presets cover the three common dice`() {
        assertEquals(3, DEFAULT_DICE_PRESETS.size)
        assertEquals(listOf("D6 (1~6)", "D20 (1~20)", "D100 (1~100)"), DEFAULT_DICE_PRESETS.map { it.displayLabel })
    }

    @Test
    fun `presets survive a json round trip`() {
        val json = Json
        val presets = listOf(
            DicePreset(min = 1, max = 6, name = "D6"),
            DicePreset(min = -5, max = 5, name = ""),
        )
        val encoded = json.encodeToString(presets)
        assertEquals(presets, json.decodeFromString<List<DicePreset>>(encoded))
    }

    @Test
    fun `presets can be deduplicated by range`() {
        val presets = listOf(
            DicePreset(min = 1, max = 6, name = "D6"),
            DicePreset(min = 1, max = 6, name = "再来一个 D6"),
            DicePreset(min = 1, max = 20, name = "D20"),
        )
        val deduplicated = presets.distinctBy { it.min to it.max }

        assertEquals(2, deduplicated.size)
        assertEquals("D6", deduplicated[0].name)
        assertTrue(deduplicated.none { it.max == 6 && it.name != "D6" })
    }
}
