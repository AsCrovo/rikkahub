package me.rerere.rikkahub.ui.pages.extensions.tavern

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FileUtils
import me.rerere.rikkahub.data.tavern.TavernRuntimeState
import me.rerere.rikkahub.data.tavern.TavernScriptMeta
import me.rerere.rikkahub.data.tavern.TavernScriptRepository
import me.rerere.rikkahub.data.tavern.TavernScriptRuntime
import java.io.IOException

data class TavernScriptsUiState(
    val enabled: Boolean = false,
    val scripts: List<TavernScriptMeta> = emptyList(),
    val runtimeState: TavernRuntimeState = TavernRuntimeState.Disabled,
)

class TavernScriptsVM(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val repository: TavernScriptRepository,
    private val runtime: TavernScriptRuntime,
) : ViewModel() {

    private val initialSettings = settingsStore.settingsFlow.value

    val uiState: StateFlow<TavernScriptsUiState> = combine(
        settingsStore.settingsFlow,
        runtime.state,
    ) { settings, runtimeState ->
        TavernScriptsUiState(
            enabled = settings.tavernScriptsEnabled,
            scripts = settings.tavernScripts,
            runtimeState = runtimeState,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        TavernScriptsUiState(
            enabled = initialSettings.tavernScriptsEnabled,
            scripts = initialSettings.tavernScripts,
            runtimeState = runtime.state.value,
        ),
    )

    private val _events = MutableSharedFlow<TavernScriptsEvent>(extraBufferCapacity = 4)
    val events: MutableSharedFlow<TavernScriptsEvent> = _events

    fun setGloballyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setGloballyEnabled(enabled)
        }
    }

    fun setScriptEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.setEnabled(id, enabled)
        }
    }

    fun deleteScript(id: String) {
        viewModelScope.launch {
            repository.delete(id)
        }
    }

    fun reloadEngine() {
        runtime.reload()
    }

    fun openPanel() {
        runtime.openPanel()
    }

    /** 从系统文件选择器返回的 Uri 导入脚本。 */
    fun importFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val fileName = resolveFileName(uri) ?: "script.json"
                    val rawText = context.contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(Charsets.UTF_8)
                    } ?: throw IOException("无法读取所选文件")
                    repository.importScript(rawText, fileName).size
                }
                _events.tryEmit(TavernScriptsEvent.Imported(count))
            } catch (t: Throwable) {
                _events.tryEmit(TavernScriptsEvent.ImportFailed(t.message ?: "未知错误"))
            }
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        val fromResolver = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return fromResolver ?: FileUtils.getFileNameFromUri(context, uri) ?: uri.lastPathSegment
    }

    sealed interface TavernScriptsEvent {
        data class Imported(val count: Int) : TavernScriptsEvent
        data class ImportFailed(val message: String) : TavernScriptsEvent
    }
}
