package me.rerere.rikkahub.ui.pages.extensions.tavern

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.CodeSimple
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.FileScript
import me.rerere.hugeicons.stroke.PlayCircle
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.tavern.TavernRuntimeState
import me.rerere.rikkahub.data.tavern.TavernScriptMeta
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.fileSizeToString
import me.rerere.rikkahub.utils.plus
import me.rerere.rikkahub.Screen
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import org.koin.androidx.compose.koinViewModel

@Composable
fun TavernScriptsPage(vm: TavernScriptsVM = koinViewModel()) {
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navController = LocalNavController.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    var deleteTarget by remember { mutableStateOf<TavernScriptMeta?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) vm.importFromUri(uri)
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is TavernScriptsVM.TavernScriptsEvent.Imported -> {
                    toaster.show(
                        message = context.getString(R.string.tavern_scripts_page_import_success, event.count),
                        type = ToastType.Success,
                    )
                }

                is TavernScriptsVM.TavernScriptsEvent.ImportFailed -> {
                    toaster.show(
                        message = context.getString(R.string.tavern_scripts_page_import_failed, event.message),
                        type = ToastType.Error,
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.extensions_page_tavern_scripts)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                val containerColor = MaterialTheme.colorScheme.primaryContainer
                val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                CardGroup(
                    title = { Text(stringResource(R.string.tavern_scripts_page_section_engine)) },
                ) {
                    switchItem(
                        checked = uiState.enabled,
                        onCheckedChange = { vm.setGloballyEnabled(it) },
                        leadingContent = {
                            CardGroupIcon(
                                icon = HugeIcons.FileScript,
                                containerColor = containerColor,
                                contentColor = contentColor,
                            )
                        },
                        headlineContent = { Text(stringResource(R.string.tavern_scripts_page_engine_enabled_title)) },
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.tavern_scripts_page_engine_enabled_desc))
                                Text(
                                    text = runtimeStateLabel(uiState.runtimeState),
                                    color = runtimeStateColor(uiState.runtimeState),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        },
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionChipButton(
                        text = stringResource(R.string.tavern_scripts_page_import_json),
                        icon = HugeIcons.FileScript,
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "text/json", "application/octet-stream", "text/plain"))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    ActionChipButton(
                        text = stringResource(R.string.tavern_scripts_page_import_js),
                        icon = HugeIcons.CodeSimple,
                        onClick = {
                            importLauncher.launch(arrayOf("application/javascript", "text/javascript", "text/plain", "application/octet-stream"))
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionChipButton(
                        text = stringResource(R.string.tavern_scripts_page_open_panel),
                        icon = HugeIcons.PlayCircle,
                        onClick = {
                            vm.openPanel()
                            navController.navigate(Screen.TavernScriptPanel)
                        },
                        enabled = uiState.enabled && uiState.scripts.any { it.enabled },
                        modifier = Modifier.weight(1f),
                    )
                    ActionChipButton(
                        text = stringResource(R.string.tavern_scripts_page_reload),
                        icon = HugeIcons.Refresh01,
                        onClick = { vm.reloadEngine() },
                        enabled = uiState.enabled,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (uiState.enabled && uiState.scripts.none { it.enabled }) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.tavern_scripts_page_no_enabled_scripts),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }

            if (uiState.scripts.isEmpty()) {
                item {
                    ExtensionEmptyState(
                        message = stringResource(R.string.tavern_scripts_page_empty_title),
                        description = stringResource(R.string.tavern_scripts_page_empty_hint),
                        icon = HugeIcons.FileScript,
                    )
                }
            } else {
                item {
                    Text(
                        text = stringResource(R.string.tavern_scripts_page_section_scripts),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                    )
                }
                items(uiState.scripts, key = { it.id }) { script ->
                    TavernScriptRow(
                        script = script,
                        onToggle = { enabled -> vm.setScriptEnabled(script.id, enabled) },
                        onDelete = { deleteTarget = script },
                    )
                }
            }
        }
    }

    deleteTarget?.let { script ->
        RikkaConfirmDialog(
            show = true,
            title = stringResource(R.string.tavern_scripts_page_delete_title),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                vm.deleteScript(script.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        ) {
            Text(
                stringResource(
                    R.string.tavern_scripts_page_delete_message,
                    script.name.ifBlank { stringResource(R.string.tavern_scripts_page_untitled_script) },
                )
            )
        }
    }
}

@Composable
private fun runtimeStateLabel(state: TavernRuntimeState): String = when (state) {
    TavernRuntimeState.Disabled -> stringResource(R.string.tavern_scripts_page_state_disabled)
    TavernRuntimeState.Starting -> stringResource(R.string.tavern_scripts_page_state_starting)
    is TavernRuntimeState.Ready -> if (state.fetchHooked) {
        stringResource(R.string.tavern_scripts_page_state_ready, state.port)
    } else {
        stringResource(R.string.tavern_scripts_page_state_ready_unhooked, state.port)
    }

    is TavernRuntimeState.Error -> stringResource(R.string.tavern_scripts_page_state_error, state.message)
}

@Composable
private fun runtimeStateColor(state: TavernRuntimeState) = when (state) {
    TavernRuntimeState.Disabled -> MaterialTheme.colorScheme.onSurfaceVariant
    TavernRuntimeState.Starting -> MaterialTheme.colorScheme.tertiary
    is TavernRuntimeState.Ready -> MaterialTheme.colorScheme.primary
    is TavernRuntimeState.Error -> MaterialTheme.colorScheme.error
}

@Composable
private fun ActionChipButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text = text, maxLines = 1)
    }
}

@Composable
private fun TavernScriptRow(
    script: TavernScriptMeta,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val displayName = script.name.ifBlank { stringResource(R.string.tavern_scripts_page_untitled_script) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = CustomColors.listItemColors.containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CardGroupIcon(
                icon = HugeIcons.FileScript,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val info = script.info.trim()
                if (info.isNotEmpty()) {
                    Text(
                        text = info,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = script.sizeBytes.fileSizeToString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(
                checked = script.enabled,
                onCheckedChange = onToggle,
            )
            androidx.compose.material3.IconButton(onClick = onDelete) {
                Icon(
                    imageVector = HugeIcons.Delete01,
                    contentDescription = stringResource(R.string.delete),
                )
            }
        }
    }
}
