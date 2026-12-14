package me.rerere.rikkahub.data.tavern

import kotlinx.serialization.Serializable

/**
 * 已导入的酒馆脚本（TavernHelper 脚本）的元信息。
 *
 * 脚本正文不放进 Preferences DataStore（单个脚本动辄几 MB），统一保存在
 * `filesDir/tavern_scripts/<id>.js`，[fileName] 记录对应的文件名。
 */
@Serializable
data class TavernScriptMeta(
    val id: String,
    val name: String,
    val info: String = "",
    val enabled: Boolean = true,
    val fileName: String = "",
    val sizeBytes: Long = 0L,
    val importedAt: Long = 0L,
)
