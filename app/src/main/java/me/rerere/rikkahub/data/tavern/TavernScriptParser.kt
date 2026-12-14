package me.rerere.rikkahub.data.tavern

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * TavernHelper 脚本导入解析器，纯 Kotlin 实现，便于 JVM 单测。
 *
 * 支持三种输入：
 * 1. 单个 TavernHelper JSON 对象（`{ "type": "script", "name": ..., "content": ... }`）；
 * 2. TavernHelper JSON 数组（`[ { "type": "script", ... }, ... ]`）；
 * 3. 原始 `.js` 文本（以文件名作为脚本名，全文作为脚本正文）。
 */
object TavernScriptParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    data class ParsedScript(
        val name: String,
        val info: String,
        val enabled: Boolean,
        val content: String,
    )

    fun parse(rawText: String, fileName: String): List<ParsedScript> {
        val text = rawText.removePrefix("\uFEFF")
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "脚本内容为空" }

        val looksLikeJson = trimmed.startsWith("{") || trimmed.startsWith("[")
        if (!looksLikeJson) {
            return listOf(parseRawJs(text, fileName))
        }

        val element = try {
            json.parseToJsonElement(trimmed)
        } catch (e: Exception) {
            if (isJsFile(fileName)) return listOf(parseRawJs(text, fileName))
            throw IllegalArgumentException("不是有效的 TavernHelper JSON: ${e.message}")
        }

        val scripts: List<ParsedScript> = when (element) {
            is JsonArray -> element.mapIndexedNotNull { index, item ->
                val obj = item as? JsonObject
                    ?: throw IllegalArgumentException("脚本数组第 ${index + 1} 项不是 JSON 对象")
                parseJsonObject(obj, index)
            }

            is JsonObject -> listOfNotNull(parseJsonObject(element, index = null))
            else -> throw IllegalArgumentException("不是有效的 TavernHelper JSON")
        }

        require(scripts.isNotEmpty()) { "没有找到可导入的脚本（content 为空）" }
        return scripts
    }

    private fun parseJsonObject(obj: JsonObject, index: Int?): ParsedScript? {
        val type = obj.stringOrNull("type")
        val content = obj.stringOrNull("content")
        // 数组里可能混有 button 等非脚本条目，跳过即可；单个对象或显式声明 script 的必须有正文
        if (type != null && !type.equals("script", ignoreCase = true)) {
            if (index == null) throw IllegalArgumentException("不支持的 TavernHelper 条目类型: $type")
            return null
        }
        if (content.isNullOrBlank()) {
            if (index != null && type == null) return null
            throw IllegalArgumentException("脚本 content 为空")
        }
        val name = obj.stringOrNull("name")?.trim().orEmpty().ifEmpty { "未命名脚本" }
        val info = obj.stringOrNull("info").orEmpty()
        val enabled = obj["enabled"]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() } ?: true
        return ParsedScript(
            name = name,
            info = info,
            enabled = enabled,
            content = content,
        )
    }

    private fun parseRawJs(text: String, fileName: String): ParsedScript {
        require(text.isNotBlank()) { "脚本内容为空" }
        val name = fileName.trim().ifEmpty { "未命名脚本" }
        return ParsedScript(
            name = name,
            info = "",
            enabled = true,
            content = text,
        )
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val element = this[key] ?: return null
        return (element as? JsonPrimitive)?.contentOrNull
    }

    private fun isJsFile(fileName: String): Boolean =
        fileName.endsWith(".js", ignoreCase = true) || fileName.endsWith(".mjs", ignoreCase = true)
}
