package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Dices
import me.rerere.hugeicons.stroke.PlusSign
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.DEFAULT_DICE_PRESETS
import me.rerere.rikkahub.data.model.DicePreset
import me.rerere.rikkahub.utils.rollDice

/**
 * 骰子输入弹窗。
 *
 * - 「立即投掷」：立即掷出结果，把数字插入输入框
 * - 「插入占位符」：插入 `{{dice:min-max}}`，等消息发送时才兑现
 * - 预设 chip：一键套用常用区间，可自行增删（存在设置里，不进会话数据库）
 */
@Composable
fun DiceInsertDialog(
    onDismissRequest: () -> Unit,
    onInsertModule: (min: Int, max: Int) -> Unit,
    onDirectRoll: (result: Int) -> Unit,
    presets: List<DicePreset> = DEFAULT_DICE_PRESETS,
    onUpdatePresets: ((List<DicePreset>) -> Unit)? = null,
) {
    var minText by remember { mutableStateOf("1") }
    var maxText by remember { mutableStateOf("100") }
    var showManageDialog by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }

    val min = minText.trim().toIntOrNull()
    val max = maxText.trim().toIntOrNull()

    val errorMessage = when {
        min == null || max == null -> stringResource(R.string.chat_input_dice_invalid_number)
        min > max -> stringResource(R.string.chat_input_dice_invalid_range)
        else -> null
    }

    val isValid = errorMessage == null && min != null && max != null
    val alreadyInPresets = min != null && max != null && presets.any { it.min == min && it.max == max }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = {
            Icon(
                imageVector = HugeIcons.Dices,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(stringResource(R.string.chat_input_dice_title))
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.chat_input_dice_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // 预设标题 + 管理入口
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.chat_input_dice_presets),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onUpdatePresets != null) {
                        TextButton(
                            onClick = { showManageDialog = true },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.chat_input_dice_presets_manage),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }

                // 预设 chips，多了可以横向滑
                if (presets.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_input_dice_presets_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        presets.forEach { preset ->
                            val selected = min == preset.min && max == preset.max
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    minText = preset.min.toString()
                                    maxText = preset.max.toString()
                                },
                                label = { Text(preset.displayLabel) },
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = minText,
                        onValueChange = { minText = it },
                        label = { Text(stringResource(R.string.chat_input_dice_min)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        isError = errorMessage != null,
                    )
                    OutlinedTextField(
                        value = maxText,
                        onValueChange = { maxText = it },
                        label = { Text(stringResource(R.string.chat_input_dice_max)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        isError = errorMessage != null,
                    )
                }

                // 当前区间还不在预设里时，提供存为预设的入口
                if (isValid && onUpdatePresets != null && !alreadyInPresets) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = { showSavePresetDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = HugeIcons.PlusSign,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.size(4.dp))
                            Text(
                                text = stringResource(R.string.chat_input_dice_preset_save),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        if (min != null && max != null && min <= max) {
                            onDirectRoll(rollDice(min, max))
                            onDismissRequest()
                        }
                    },
                    enabled = isValid,
                ) {
                    Text(stringResource(R.string.chat_input_dice_roll_and_insert))
                }
                Button(
                    onClick = {
                        if (min != null && max != null && min <= max) {
                            onInsertModule(min, max)
                            onDismissRequest()
                        }
                    },
                    enabled = isValid,
                ) {
                    Text(stringResource(R.string.chat_input_dice_insert_module))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        },
    )

    // 存为预设：只问名字，区间用当前输入框里的值
    if (showSavePresetDialog && min != null && max != null && onUpdatePresets != null) {
        var presetName by remember { mutableStateOf(if (min == 1) "D$max" else "") }
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = { Text(stringResource(R.string.chat_input_dice_preset_save)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${stringResource(R.string.chat_input_dice_min)}: $min, " +
                            "${stringResource(R.string.chat_input_dice_max)}: $max",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = presetName,
                        onValueChange = { presetName = it },
                        label = { Text(stringResource(R.string.chat_input_dice_preset_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdatePresets(presets + DicePreset(min = min, max = max, name = presetName.trim()))
                        showSavePresetDialog = false
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showManageDialog && onUpdatePresets != null) {
        DicePresetsManageDialog(
            presets = presets,
            onUpdatePresets = onUpdatePresets,
            onDismiss = { showManageDialog = false },
        )
    }
}

/** 预设管理弹窗：删掉不要的、加新的、或者恢复成内置的三个。 */
@Composable
private fun DicePresetsManageDialog(
    presets: List<DicePreset>,
    onUpdatePresets: (List<DicePreset>) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    var newMinText by remember { mutableStateOf("1") }
    var newMaxText by remember { mutableStateOf("6") }
    var addError by remember { mutableStateOf<String?>(null) }

    val invalidNumberMsg = stringResource(R.string.chat_input_dice_invalid_number)
    val invalidRangeMsg = stringResource(R.string.chat_input_dice_invalid_range)
    val alreadyExistsMsg = stringResource(R.string.chat_input_dice_preset_already_exists)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_input_dice_presets_manage_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (presets.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_input_dice_presets_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    presets.forEachIndexed { index, preset ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.name.ifBlank { "D${preset.max}" },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "${preset.min} ~ ${preset.max}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    onUpdatePresets(presets.toMutableList().apply { removeAt(index) })
                                }
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Delete01,
                                    contentDescription = stringResource(R.string.chat_input_dice_preset_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.chat_input_dice_preset_add),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )

                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.chat_input_dice_preset_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = newMinText,
                        onValueChange = {
                            newMinText = it
                            addError = null
                        },
                        label = { Text(stringResource(R.string.chat_input_dice_min)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = newMaxText,
                        onValueChange = {
                            newMaxText = it
                            addError = null
                        },
                        label = { Text(stringResource(R.string.chat_input_dice_max)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (addError != null) {
                    Text(
                        text = addError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { onUpdatePresets(DEFAULT_DICE_PRESETS) }) {
                        Text(stringResource(R.string.chat_input_dice_preset_reset))
                    }

                    Button(
                        onClick = {
                            val minVal = newMinText.trim().toIntOrNull()
                            val maxVal = newMaxText.trim().toIntOrNull()
                            when {
                                minVal == null || maxVal == null -> addError = invalidNumberMsg
                                minVal > maxVal -> addError = invalidRangeMsg
                                presets.any { it.min == minVal && it.max == maxVal } -> addError = alreadyExistsMsg
                                else -> {
                                    onUpdatePresets(
                                        presets + DicePreset(min = minVal, max = maxVal, name = newName.trim())
                                    )
                                    newName = ""
                                    newMinText = "1"
                                    newMaxText = "6"
                                    addError = null
                                }
                            }
                        }
                    ) {
                        Text(stringResource(R.string.chat_input_dice_preset_add))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.confirm))
            }
        },
    )
}
