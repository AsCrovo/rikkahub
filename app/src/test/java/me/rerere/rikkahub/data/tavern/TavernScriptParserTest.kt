package me.rerere.rikkahub.data.tavern

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class TavernScriptParserTest {

    @Test
    fun `parses a single TavernHelper script object`() {
        val json = buildJsonObject {
            put("type", "script")
            put("enabled", true)
            put("name", "My Script")
            put("info", "Some info")
            put("content", "console.log('hello');")
            put("unknownField", JsonPrimitive("ignored"))
        }.toString()

        val result = TavernScriptParser.parse(json, "my-script.json")

        assertEquals(1, result.size)
        val script = result.first()
        assertEquals("My Script", script.name)
        assertEquals("Some info", script.info)
        assertTrue(script.enabled)
        assertEquals("console.log('hello');", script.content)
    }

    @Test
    fun `parses a JSON array of scripts and skips non-script entries`() {
        val json = """
            [
              { "type": "script", "name": "A", "content": "a()" },
              { "type": "button", "name": "B", "content": "b()" },
              { "type": "script", "name": "C", "content": "c()", "enabled": false }
            ]
        """.trimIndent()

        val result = TavernScriptParser.parse(json, "bundle.json")

        assertEquals(listOf("A", "C"), result.map { it.name })
        assertTrue(result[0].enabled)
        assertFalse(result[1].enabled)
    }

    @Test
    fun `treats raw JavaScript as a single script named after the file`() {
        val result = TavernScriptParser.parse(
            "(function () { window.demo = true; })();",
            "demo.js",
        )

        assertEquals(1, result.size)
        assertEquals("demo.js", result.first().name)
        assertEquals("(function () { window.demo = true; })();", result.first().content)
        assertTrue(result.first().enabled)
    }

    @Test
    fun `raw JS fallback also works when the file content starts with a brace`() {
        val js = "{ const notJson = true; }"
        val result = TavernScriptParser.parse(js, "script.mjs")

        assertEquals(1, result.size)
        assertEquals("script.mjs", result.first().name)
        assertEquals(js, result.first().content)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects empty content`() {
        TavernScriptParser.parse("   \n  ", "empty.json")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects a JSON object with empty script content`() {
        TavernScriptParser.parse(
            """{"type":"script","name":"Empty","content":"   "}""",
            "empty.json",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects invalid JSON with a json extension`() {
        TavernScriptParser.parse("{ not valid json", "broken.json")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported entry types in a single object`() {
        TavernScriptParser.parse(
            """{"type":"button","name":"Btn","content":"x"}""",
            "button.json",
        )
    }

    @Test
    fun `parses the real V13 script when it is present on disk`() {
        val file = File("E:\\download\\V13.0.json")
        assumeTrue("V13.0.json is not available", file.exists())

        val result = TavernScriptParser.parse(file.readText(Charsets.UTF_8), file.name)

        assertEquals(1, result.size)
        val script = result.first()
        assertEquals("卢克之光 V13.0·全端通用版", script.name)
        assertTrue(script.content.isNotEmpty())
        assertTrue(script.content.length > 100_000)
        assertTrue(script.enabled)
    }

    @Test
    fun `parse result survives a JSON round trip`() {
        val parsed = TavernScriptParser.ParsedScript(
            name = "x",
            info = "i",
            enabled = false,
            content = "\"quoted\" \\ content",
        )
        val meta = TavernScriptMeta(
            id = "id-1",
            name = parsed.name,
            info = parsed.info,
            enabled = parsed.enabled,
            fileName = "id-1.js",
            sizeBytes = 12,
            importedAt = 34,
        )
        val encoded = Json.encodeToString(TavernScriptMeta.serializer(), meta)
        val decoded = Json.decodeFromString(TavernScriptMeta.serializer(), encoded)
        assertEquals(meta, decoded)
    }
}
