package me.rerere.rikkahub.ui.pages.extensions.tavern

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Bug01
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Settings01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.tavern.TavernRuntimeState
import me.rerere.rikkahub.data.tavern.TavernScriptRuntime
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TavernScriptPanelPage(
    runtime: TavernScriptRuntime = koinInject(),
) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val state by runtime.state.collectAsStateWithLifecycle()
    val logs by runtime.logs.collectAsStateWithLifecycle()
    val viewGeneration by runtime.viewGeneration.collectAsStateWithLifecycle()
    var showConsole by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // 进入页面触发脚本自己的控制面板（卢克之光走 window.__AR6__.openPanel）
    LaunchedEffect(state) {
        if (state is TavernRuntimeState.Ready) {
            runtime.openPanel()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runtime.detachFromActivity()
        }
    }

    BackHandler(enabled = true) {
        navController.popBackStack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tavern_panel_page_title)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = { runtime.reload() }) {
                        Icon(
                            imageVector = HugeIcons.Refresh01,
                            contentDescription = stringResource(R.string.tavern_panel_page_reload),
                        )
                    }
                    IconButton(onClick = { showConsole = true }) {
                        Icon(
                            imageVector = HugeIcons.Bug01,
                            contentDescription = stringResource(R.string.tavern_panel_page_console),
                        )
                    }
                    IconButton(onClick = { navController.navigate(Screen.TavernScripts) }) {
                        Icon(
                            imageVector = HugeIcons.Settings01,
                            contentDescription = stringResource(R.string.tavern_panel_page_manage),
                        )
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.imePadding(),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (val runtimeState = state) {
                TavernRuntimeState.Disabled, TavernRuntimeState.Starting -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (runtimeState is TavernRuntimeState.Starting) {
                                stringResource(R.string.tavern_scripts_page_state_starting)
                            } else {
                                stringResource(R.string.tavern_panel_page_not_ready)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                is TavernRuntimeState.Error -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        Text(
                            text = stringResource(R.string.tavern_scripts_page_state_error, runtimeState.message),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                        FilledTonalButton(onClick = { runtime.reload() }) {
                            Text(stringResource(R.string.tavern_panel_page_reload))
                        }
                    }
                }

                else -> {
                    // 渲染进程崩溃重建后 viewGeneration 自增，用 key 强制 AndroidView 重新取新实例
                    key(viewGeneration) {
                        AndroidView(
                            factory = { ctx ->
                                runtime.attachToActivity(ctx).also { view ->
                                    // 等 WebView 完成一次真实布局（innerWidth > 0）后再唤起脚本面板
                                    view.post { runtime.openPanel() }
                                }
                            },
                            onRelease = { view ->
                                (view.parent as? android.view.ViewGroup)?.removeView(view)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }

    if (showConsole) {
        ModalBottomSheet(
            onDismissRequest = { showConsole = false },
            sheetState = sheetState,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.tavern_panel_page_console),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = { runtime.clearLogs() }) {
                    Text(stringResource(R.string.tavern_panel_page_console_clear))
                }
            }
            if (logs.isEmpty()) {
                Text(
                    text = stringResource(R.string.tavern_panel_page_console_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.padding(horizontal = 16.dp)) {
                    itemsIndexed(logs) { _, log ->
                        Text(
                            text = "[${log.level}] ${log.message}" +
                                if (log.source.isNotBlank()) "\n${log.source}:${log.line}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = JetbrainsMono,
                            color = when (log.level) {
                                "ERROR" -> MaterialTheme.colorScheme.error
                                "WARNING" -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
