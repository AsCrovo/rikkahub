package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Dices
import me.rerere.rikkahub.R
import me.rerere.rikkahub.utils.rollDice

/**
 * 骰子输入弹窗。
 *
 * - 「立即投掷」：立即掷出结果，把数字插入输入框
 * - 「插入占位符」：插入 `{{dice:min-max}}`，等消息发送时才兑现
 */
@Composable
fun DiceInsertDialog(
    onDismissRequest: () -> Unit,
    onInsertModule: (min: Int, max: Int) -> Unit,
    onDirectRoll: (result: Int) -> Unit,
) {
    var minText by remember { mutableStateOf("1") }
    var maxText by remember { mutableStateOf("100") }

    val min = minText.trim().toIntOrNull()
    val max = maxText.trim().toIntOrNull()

    val errorMessage = when {
        min == null || max == null -> stringResource(R.string.chat_input_dice_invalid_number)
        min > max -> stringResource(R.string.chat_input_dice_invalid_range)
        else -> null
    }

    val isValid = errorMessage == null && min != null && max != null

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

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    DICE_PRESETS.forEach { (label, presetMin, presetMax) ->
                        SuggestionChip(
                            onClick = {
                                minText = presetMin.toString()
                                maxText = presetMax.toString()
                            },
                            label = { Text(label) },
                        )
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
}

private val DICE_PRESETS = listOf(
    Triple("D6 (1~6)", 1, 6),
    Triple("D20 (1~20)", 1, 20),
    Triple("D100 (1~100)", 1, 100),
)
