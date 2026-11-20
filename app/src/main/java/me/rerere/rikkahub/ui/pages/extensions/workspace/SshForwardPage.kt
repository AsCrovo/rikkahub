package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Network
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.repository.SshForwardStatus
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.workspace.ssh.SshForwardRule
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SshForwardPage(workspaceId: String) {
    val vm: SshForwardVM = koinViewModel(
        key = "ssh-forward-$workspaceId",
        parameters = { parametersOf(workspaceId) },
    )
    val state by vm.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ssh_forward_title)) },
                navigationIcon = { BackButton() },
                actions = {
                    if (state.rules.isNotEmpty()) {
                        TextButton(onClick = vm::startAll) {
                            Text(stringResource(R.string.ssh_forward_start_all))
                        }
                        TextButton(onClick = vm::stopAll) {
                            Text(stringResource(R.string.ssh_forward_stop_all))
                        }
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
        floatingActionButton = {
            if (!state.loading) {
                ExtendedFloatingActionButton(
                    onClick = vm::editNew,
                    icon = { Icon(HugeIcons.Add01, contentDescription = null) },
                    text = { Text(stringResource(R.string.ssh_forward_add)) },
                )
            }
        },
    ) { innerPadding ->
        if (state.loading) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.ssh_forward_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            if (state.rules.isEmpty()) {
                item {
                    CardGroup {
                        item(
                            leadingContent = { CardGroupIcon(HugeIcons.Network) },
                            headlineContent = { Text(stringResource(R.string.ssh_forward_empty)) },
                        )
                    }
                }
            } else {
                item {
                    CardGroup {
                        state.rules.forEach { rule ->
                            val status = state.statuses[rule.id]
                            item(
                                onClick = { vm.toggle(rule) },
                                leadingContent = { CardGroupIcon(HugeIcons.Network) },
                                // 标题只放端口, 完整地址放 supporting, 否则右侧开关加两个按钮会把标题挤成竖排
                                headlineContent = { Text("${rule.localPort} → ${rule.remoteHost}:${rule.remotePort}") },
                                supportingContent = {
                                    Text(statusText(rule, status))
                                },
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Switch(
                                            checked = status?.running == true || status?.starting == true,
                                            onCheckedChange = { vm.toggle(rule) },
                                        )
                                        ItemActionMenu(
                                            actions = listOf(
                                                ItemAction(
                                                    text = stringResource(R.string.ssh_forward_edit),
                                                    icon = HugeIcons.PencilEdit01,
                                                    onClick = { vm.edit(rule) },
                                                ),
                                                ItemAction(
                                                    text = stringResource(R.string.ssh_forward_delete),
                                                    icon = HugeIcons.Delete01,
                                                    destructive = true,
                                                    onClick = { vm.askDelete(rule) },
                                                ),
                                            )
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    state.editor?.let { editor ->
        SshForwardEditorDialog(
            editor = editor,
            error = state.editorError,
            onUpdate = vm::updateEditor,
            onDismiss = vm::dismissEditor,
            onConfirm = vm::saveEditor,
        )
    }

    state.pendingDelete?.let { rule ->
        AlertDialog(
            onDismissRequest = vm::dismissDelete,
            title = { Text(stringResource(R.string.ssh_forward_delete)) },
            text = { Text(stringResource(R.string.ssh_forward_delete_confirm) + "\n\n" + rule.toString()) },
            confirmButton = {
                TextButton(onClick = { vm.delete(rule) }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissDelete) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    state.error?.let { error ->
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(stringResource(R.string.workspace_ssh_editor_error)) },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = vm::dismissError) {
                    Text(stringResource(R.string.confirm))
                }
            },
        )
    }
}

@Composable
private fun statusText(rule: SshForwardRule, status: SshForwardStatus?): String {
    data class Descriptor(val labelRes: Int, val error: String?)

    val descriptor = when {
        status?.error != null -> Descriptor(R.string.ssh_forward_status_stopped, status.error)
        status?.starting == true -> Descriptor(R.string.ssh_forward_status_starting, null)
        status?.running == true -> Descriptor(R.string.ssh_forward_status_running, null)
        else -> Descriptor(R.string.ssh_forward_status_stopped, null)
    }
    val label = stringResource(descriptor.labelRes)
    val local = status?.localEndpoint?.takeIf { it.isNotBlank() } ?: rule.localEndpoint
    return buildString {
        append(local)
        append("  ·  ")
        append(label)
        descriptor.error?.let {
            append("  ·  ")
            append(it)
        }
    }
}

@Composable
private fun SshForwardEditorDialog(
    editor: SshForwardEditorState,
    error: SshForwardEditorError?,
    onUpdate: ((SshForwardEditorState) -> SshForwardEditorState) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var showAdvanced by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (editor.ruleId == null) R.string.ssh_forward_add else R.string.ssh_forward_edit
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = editor.localPort,
                    onValueChange = { value ->
                        onUpdate { it.copy(localPort = value.filter(Char::isDigit).take(5)) }
                    },
                    label = { Text(stringResource(R.string.ssh_forward_local_port)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = editor.remoteHost,
                    onValueChange = { value ->
                        onUpdate { it.copy(remoteHost = value.trim()) }
                    },
                    label = { Text(stringResource(R.string.ssh_forward_remote_host)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("127.0.0.1") },
                )
                OutlinedTextField(
                    value = editor.remotePort,
                    onValueChange = { value ->
                        onUpdate { it.copy(remotePort = value.filter(Char::isDigit).take(5)) }
                    },
                    label = { Text(stringResource(R.string.ssh_forward_remote_port)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = editor.localhostOnly,
                        onCheckedChange = { value -> onUpdate { it.copy(localhostOnly = value) } },
                    )
                    Spacer(Modifier.size(8.dp))
                    Column {
                        Text(stringResource(R.string.ssh_forward_localhost_only))
                        Text(
                            text = stringResource(R.string.ssh_forward_localhost_only_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = editor.autoStart,
                        onCheckedChange = { value -> onUpdate { it.copy(autoStart = value) } },
                    )
                    Spacer(Modifier.size(8.dp))
                    Column {
                        Text(stringResource(R.string.ssh_forward_auto_start))
                        Text(
                            text = stringResource(R.string.ssh_forward_auto_start_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                error?.let {
                    Text(
                        text = stringResource(
                            when (it) {
                                SshForwardEditorError.InvalidPort -> R.string.ssh_forward_invalid_port
                                SshForwardEditorError.InvalidHost -> R.string.ssh_forward_invalid_host
                                SshForwardEditorError.DuplicateLocalPort -> R.string.ssh_forward_duplicate_local_port
                            }
                        ),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.ssh_forward_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
