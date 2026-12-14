package me.rerere.rikkahub.data.tavern

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import java.io.File
import kotlin.uuid.Uuid

/**
 * 酒馆脚本的落盘与设置同步：正文写 `filesDir/tavern_scripts/<id>.js`，
 * 元信息写 `Settings.tavernScripts`，开关写 `Settings.tavernScriptsEnabled`。
 */
class TavernScriptRepository(
    private val context: Context,
    private val settingsStore: SettingsStore,
) {
    private val scriptsDir: File
        get() = File(context.filesDir, "tavern_scripts").apply { if (!exists()) mkdirs() }

    val settings: StateFlow<Settings> get() = settingsStore.settingsFlow

    fun scriptFile(fileName: String): File = File(scriptsDir, fileName)

    /**
     * 导入一个脚本文件（.json 或 .js），返回导入的脚本列表。
     * 读取与写盘都在 IO 线程。
     */
    suspend fun importScript(rawText: String, fileName: String): List<TavernScriptMeta> = withContext(Dispatchers.IO) {
        val parsed = TavernScriptParser.parse(rawText, fileName)
        val now = System.currentTimeMillis()
        val metas = parsed.mapIndexed { index, script ->
            val id = Uuid.random().toString()
            val storedFile = "$id.js"
            scriptFile(storedFile).writeText(script.content, Charsets.UTF_8)
            TavernScriptMeta(
                id = id,
                name = script.name,
                info = script.info,
                enabled = script.enabled,
                fileName = storedFile,
                sizeBytes = script.content.toByteArray(Charsets.UTF_8).size.toLong(),
                importedAt = now + index,
            )
        }

        settingsStore.update { current ->
            val autoEnable = !current.tavernScriptsEnabled && metas.any { it.enabled }
            current.copy(
                tavernScripts = current.tavernScripts + metas,
                tavernScriptsEnabled = current.tavernScriptsEnabled || autoEnable,
            )
        }
        metas
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        settingsStore.update { current ->
            current.copy(
                tavernScripts = current.tavernScripts.map { meta ->
                    if (meta.id == id) meta.copy(enabled = enabled) else meta
                }
            )
        }
    }

    suspend fun setGloballyEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        settingsStore.update { it.copy(tavernScriptsEnabled = enabled) }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val target = settingsStore.settingsFlow.value.tavernScripts.find { it.id == id }
        target?.let { meta ->
            val file = scriptFile(meta.fileName.ifEmpty { "${meta.id}.js" })
            runCatching {
                if (file.exists()) file.delete()
            }.onFailure { Log.w(TAG, "Failed to delete script file ${file.name}", it) }
        }
        settingsStore.update { current ->
            current.copy(tavernScripts = current.tavernScripts.filterNot { it.id == id })
        }
    }

    /** 读出某个脚本的正文；文件缺失时返回 null。 */
    suspend fun readScript(meta: TavernScriptMeta): String? = withContext(Dispatchers.IO) {
        val file = scriptFile(meta.fileName.ifEmpty { "${meta.id}.js" })
        if (!file.exists()) return@withContext null
        runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    private companion object {
        const val TAG = "TavernScriptRepository"
    }
}
