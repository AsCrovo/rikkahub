# RikkaHub v3.3.0 对话骰子实施方案

> 基于官方上游 `rikkahub/rikkahub` v3.3.0（versionCode 197, DB v34）
> 目标：在对话输入时添加"即时骰子"（立即掷出数字插入文本）和"发送后可见骰子"（插入 `{{dice:min-max}}` 占位符，发送时才兑现为随机数）。
> 一期零 DB 改动；二期可选加预设（需升 DB）。

---

## 1. 方案总览

| 功能 | 实现方式 | 用户可见效果 |
|------|---------|------------|
| 即时骰子 | 输入框工具栏 🎲 按钮 → 弹窗选范围 → 立即掷出 → 结果数字插入光标处 | 输入框里直接出现 `17` 这类数字 |
| 发送后可见骰子 | 输入框工具栏 🎲 按钮 → 弹窗选范围 → 插入 `{{dice:1-20}}` | 发送前显示占位符，发送后自动替换为随机数 |

**核心原则：**
- 骰子只在**用户消息发送时**兑现一次（写入会话前定死），不要在 `PlaceholderTransformer` 里做（那会让历史消息每轮重掷、破坏缓存）。
- 支持 `{{dice:6}}`（简写，即 1-6）和 `{{dice:1-20}}`（完整范围）。
- 同时支持中文：`{{骰子:6}}`、`{{骰子:1-20}}`。

---

## 2. 文件修改清单

| 文件 | 操作 | 说明 |
|------|------|------|
| `app/src/main/java/me/rerere/rikkahub/utils/DiceUtils.kt` | **新增** | 骰子工具类（正则 + 掷骰 + 解析） |
| `app/src/main/java/me/rerere/rikkahub/ui/components/ai/DiceInsertDialog.kt` | **新增** | 骰子输入弹窗 |
| `app/src/main/java/me/rerere/rikkahub/ui/hooks/ChatInputState.kt` | **修改** | 添加 `insertTextAtCursor` 扩展函数 |
| `app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatInput.kt` | **修改** | 工具栏加骰子入口 + 弹窗状态管理 |
| `app/src/main/java/me/rerere/rikkahub/service/ChatService.kt` | **修改** | `sendQueuedMessage` 里在 `replaceUserRegexes` 前插入骰子兑现 |
| `app/src/main/res/values/strings.xml` | **修改** | 英文 8 条 |
| `app/src/main/res/values-zh/strings.xml` | **修改** | 简体中文 8 条 |
| `app/src/main/res/values-zh-rTW/strings.xml` | **修改** | 繁体中文 8 条 |

---

## 3. 新增文件

### 3.1 `app/src/main/java/me/rerere/rikkahub/utils/DiceUtils.kt`

```kotlin
package me.rerere.rikkahub.utils

import kotlin.random.Random

private val DICE_REGEX = Regex(
    """(?i)\{\{(?:dice|骰子)[:：]\s*(-?\d+)(?:\s*(?:[-~,，至到])\s*(-?\d+))?\s*\}\}|\[(?:dice|骰子)[:：]\s*(-?\d+)(?:\s*(?:[-~,，至到])\s*(-?\d+))?\s*\]"""
)

fun rollDice(min: Int, max: Int): Int {
    val lower = minOf(min, max)
    val upper = maxOf(min, max)
    if (lower == upper) return lower
    return Random.nextInt(lower, upper + 1)
}

fun String.resolveDiceRolls(): String {
    if (!contains("dice", ignoreCase = true) && !contains("骰子")) return this

    return DICE_REGEX.replace(this) { match ->
        val g1 = match.groups[1]?.value?.toIntOrNull()
        val g2 = match.groups[2]?.value?.toIntOrNull()
        val g3 = match.groups[3]?.value?.toIntOrNull()
        val g4 = match.groups[4]?.value?.toIntOrNull()

        val num1 = g1 ?: g3 ?: 0
        val num2 = g2 ?: g4

        val (min, max) = if (num2 != null) {
            num1 to num2
        } else {
            when {
                num1 >= 1 -> 1 to num1
                num1 <= -1 -> num1 to -1
                else -> 0 to 0
            }
        }

        rollDice(min, max).toString()
    }
}
```

**说明：**
- 正则同时匹配 `{{dice:6}}`、`{{dice:1-20}}`、`{{骰子:6}}`、`{{骰子:1-20}}`。
- 单参数时：`{{dice:6}}` → 1~6；`{{dice:-6}}` → -6~-1；`{{dice:0}}` → 0。
- 支持 `~`、`-`、`,`、`，`、`至`、`到` 作为范围分隔符。
- 快速失败：不含 "dice"/"骰子" 时直接返回原文，零开销。

---

### 3.2 `app/src/main/java/me/rerere/rikkahub/ui/components/ai/DiceInsertDialog.kt`

```kotlin
package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import me.rerere.hugeicons.stroke.Dices
import me.rerere.hugeicons.stroke.HugeIcons
import me.rerere.rikkahub.R
import me.rerere.rikkahub.utils.rollDice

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

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SuggestionChip(
                        onClick = { minText = "1"; maxText = "6" },
                        label = { Text("D6 (1~6)") },
                    )
                    SuggestionChip(
                        onClick = { minText = "1"; maxText = "20" },
                        label = { Text("D20 (1~20)") },
                    )
                    SuggestionChip(
                        onClick = { minText = "1"; maxText = "100" },
                        label = { Text("D100 (1~100)") },
                    )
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
                            val result = rollDice(min, max)
                            onDirectRoll(result)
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
```

**说明：**
- 图标用 `HugeIcons.Dices`（如果 HugeIcons 里没有 Dices，fallback 用 `Icons.Default.Casino`）。
- 三个快捷 chips：D6 / D20 / D100。
- 两个按钮：「立即投掷」（直接插入数字）和「插入模块」（插入 `{{dice:min-max}}`）。

---

## 4. 修改现有文件

### 4.1 `app/src/main/java/me/rerere/rikkahub/ui/hooks/ChatInputState.kt`

在文件末尾（或合适位置）添加扩展函数：

```kotlin
fun ChatInputState.insertTextAtCursor(text: String) {
    val sel = textContent.selection
    textContent.edit {
        replace(sel.min, sel.max, text)
        selection = TextRange(sel.min + text.length)
    }
}
```

**说明：**
- `textContent` 是 `TextFieldState`，`selection` 是当前光标/选区。
- 替换选区（或光标处）为新文本，并将光标移到插入文本末尾。

---

### 4.2 `app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatInput.kt`

在 `ChatInput` composable 里：

1. **加状态**（在现有 `var showXxxDialog` 附近）：
```kotlin
var showDiceDialog by remember { mutableStateOf(false) }
```

2. **工具栏加入口**（在 `ActionIconButton(onClick = onMoreClick)` 附近，比如放在 AsrButton 之前）：
```kotlin
ActionIconButton(onClick = { showDiceDialog = true }) {
    Icon(
        imageVector = HugeIcons.Dices,
        contentDescription = stringResource(R.string.chat_input_dice_title),
        modifier = Modifier.size(20.dp),
    )
}
```

3. **弹窗调用**（在 `ChatInput` 函数体末尾，或其他 dialog 附近）：
```kotlin
if (showDiceDialog) {
    DiceInsertDialog(
        onDismissRequest = { showDiceDialog = false },
        onInsertModule = { min, max ->
            insertTextAtCursor("{{dice:$min-$max}}")
            showDiceDialog = false
        },
        onDirectRoll = { result ->
            insertTextAtCursor(result.toString())
            showDiceDialog = false
        },
    )
}
```

**说明：**
- 如果 `HugeIcons.Dices` 不存在，换成 `Icons.Default.Casino`（Material Icons）或任何可用图标。
- `ActionIconButton` 是文件内已有的 private composable，直接复用。

---

### 4.3 `app/src/main/java/me/rerere/rikkahub/service/ChatService.kt`

找到 `private fun sendQueuedMessage(session: ConversationSession, queued: QueuedMessage)` 函数。

在 `val processedContent = queued.parts.replaceUserRegexes(assistant)` 之前插入骰子兑现：

```kotlin
val diceResolved = queued.parts.map { part ->
    if (part is UIMessagePart.Text) {
        part.copy(text = part.text.resolveDiceRolls())
    } else {
        part
    }
}
val processedContent = diceResolved.replaceUserRegexes(assistant)
```

**说明：**
- 确保 `import me.rerere.rikkahub.utils.resolveDiceRolls` 在文件顶部。
- 这一处同时覆盖 `sendMessage` 和 `enqueueVoiceMessage`（语音消息也走这里）。
- 不要动 `PlaceholderTransformer` —— 那会让历史消息每轮重掷。

---

### 4.4 字符串资源

#### `app/src/main/res/values/strings.xml`（英文）

```xml
<string name="chat_input_dice_title">Roll Dice</string>
<string name="chat_input_dice_desc">Insert a dice roll placeholder that resolves when sent, or roll immediately and insert the result.</string>
<string name="chat_input_dice_min">Min</string>
<string name="chat_input_dice_max">Max</string>
<string name="chat_input_dice_invalid_number">Invalid number</string>
<string name="chat_input_dice_invalid_range">Min must be ≤ max</string>
<string name="chat_input_dice_roll_and_insert">Roll Now</string>
<string name="chat_input_dice_insert_module">Insert Placeholder</string>
```

#### `app/src/main/res/values-zh/strings.xml`（简体中文）

```xml
<string name="chat_input_dice_title">掷骰子</string>
<string name="chat_input_dice_desc">插入一个发送时才兑现的骰子占位符，或立即掷出并插入结果。</string>
<string name="chat_input_dice_min">最小值</string>
<string name="chat_input_dice_max">最大值</string>
<string name="chat_input_dice_invalid_number">无效数字</string>
<string name="chat_input_dice_invalid_range">最小值必须 ≤ 最大值</string>
<string name="chat_input_dice_roll_and_insert">立即投掷</string>
<string name="chat_input_dice_insert_module">插入模块</string>
```

#### `app/src/main/res/values-zh-rTW/strings.xml`（繁体中文）

```xml
<string name="chat_input_dice_title">擲骰子</string>
<string name="chat_input_dice_desc">插入一個發送時才兌現的骰子佔位符，或立即擲出並插入結果。</string>
<string name="chat_input_dice_min">最小值</string>
<string name="chat_input_dice_max">最大值</string>
<string name="chat_input_dice_invalid_number">無效數字</string>
<string name="chat_input_dice_invalid_range">最小值必須 ≤ 最大值</string>
<string name="chat_input_dice_roll_and_insert">立即投擲</string>
<string name="chat_input_dice_insert_module">插入模組</string>
```

---

## 5. 二期可选：骰子预设（需 DB 改动）

如果你希望保存常用骰子组合（如 "D6"、"D20"、"D100"、"自定义"），需要：

### 5.1 新建 `app/src/main/java/me/rerere/rikkahub/data/model/DicePreset.kt`

```kotlin
package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

@Serializable
data class DicePreset(
    val min: Int,
    val max: Int,
    val name: String = "",
) {
    val displayLabel: String
        get() = when {
            name.isNotBlank() && (name.contains("(") || name.contains("~") || name.contains("-")) -> name
            name.isNotBlank() -> "$name ($min~$max)"
            min == 1 -> "D$max (1~$max)"
            else -> "$min~$max"
        }
}

val DEFAULT_DICE_PRESETS = listOf(
    DicePreset(min = 1, max = 6, name = "D6"),
    DicePreset(min = 1, max = 20, name = "D20"),
    DicePreset(min = 1, max = 100, name = "D100"),
)
```

### 5.2 修改 `app/src/main/java/me/rerere/rikkahub/data/db/entity/ConversationEntity.kt`

在 `config` 字段后追加：

```kotlin
@ColumnInfo("dice_presets", defaultValue = "[]")
val dicePresets: String = "[]",
```

### 5.3 修改 `app/src/main/java/me/rerere/rikkahub/data/db/AppDatabase.kt`

- `version = 34` → `version = 35`
- `autoMigrations` 数组末尾追加 `AutoMigration(from = 34, to = 35),`

**注意**：追加后需要让 Room 生成 `app/schemas/me.rerere.rikkahub.data.db.AppDatabase/35.json`。方法：项目根目录执行 `./gradlew :app:kspDebugKotlin`（Room 的 schema 导出由 KSP 触发，`app/build.gradle.kts` 里需有 `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`——上游已有此配置）。生成后把 `35.json` 提交进版本控制，否则 CI 的 `RoomSchemaTest` 会挂。

### 5.4 修改 `app/src/main/java/me/rerere/rikkahub/data/db/dao/ConversationDAO.kt`

在接口内追加：

```kotlin
@Query("UPDATE conversationentity SET dice_presets = :dicePresets WHERE id = :id")
suspend fun updateDicePresets(id: String, dicePresets: String)
```

### 5.5 修改 `app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt`

在数据类字段中追加：

```kotlin
val dicePresets: List<DicePreset> = DEFAULT_DICE_PRESETS,
```

### 5.6 修改 `app/src/main/java/me/rerere/rikkahub/data/repository/ConversationRepository.kt`

三处（参考 antigravity 版 `ConversationRepository.kt:371/393-396/436`）：

1. **写入**（conversation → entity）：`dicePresets = JsonInstant.encodeToString(conversation.dicePresets),`
2. **读取**（entity → conversation）：
```kotlin
dicePresets = if (conversationEntity.dicePresets.isBlank() || conversationEntity.dicePresets == "[]") {
    DEFAULT_DICE_PRESETS
} else {
    runCatching { JsonInstant.decodeFromString<List<DicePreset>>(conversationEntity.dicePresets) }
        .getOrDefault(DEFAULT_DICE_PRESETS)
},
```
3. **新增更新方法**：
```kotlin
suspend fun updateDicePresets(conversationId: String, presets: List<DicePreset>) {
    conversationDao.updateDicePresets(conversationId, JsonInstant.encodeToString(presets))
}
```

### 5.7 修改 `ChatVM`（`app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatVM.kt`）

追加：

```kotlin
fun updateDicePresets(presets: List<DicePreset>) {
    viewModelScope.launch {
        conversationRepository.updateDicePresets(conversationId, presets)
        // 同时更新内存态（具体取决于 v3.3.0 的 ConversationSession 实现，
        // 参考 antigravity ChatService.kt:1070：
        // updateConversationState(conversationId) { it.copy(dicePresets = presets) }）
    }
}
```

### 5.8 修改 `ChatPage.kt` 透传

在 `ChatInput(...)` 调用处加两个参数：

```kotlin
dicePresets = conversation.dicePresets,
onUpdateDicePresets = { vm.updateDicePresets(it) },
```

### 5.9 修改 `ChatInput.kt` 签名 + `DiceInsertDialog.kt` 预设 UI

`ChatInput` 增加参数 `dicePresets: List<DicePreset> = DEFAULT_DICE_PRESETS` 和 `onUpdateDicePresets: (List<DicePreset>) -> Unit = {}`，透传给 `DiceInsertDialog(presets = dicePresets, onUpdatePresets = onUpdateDicePresets, ...)`。

`DiceInsertDialog` 扩展为 antigravity 版（453 行）：在快捷 chips 行渲染 `presets.forEach { preset -> SuggestionChip(onClick = { minText = preset.min.toString(); maxText = preset.max.toString() }, label = { Text(preset.displayLabel) }) }`，并加「保存为预设」按钮（当前 min/max 追加进列表）、长按 chip 删除、管理弹窗 `DicePresetsManageDialog`（重置为默认）。完整代码可直接从 `D:\dsh\aistudio2api\rikkahub-edited\rikkahub-antigravity\app\src\main\java\me\rerere\rikkahub\ui\components\ai\DiceInsertDialog.kt` 拷贝，只需把 `Lucide.Dices` 换成 `HugeIcons.Dices`。

新增字符串（antigravity 版已有的键）：`chat_input_dice_presets_manage` / `chat_input_dice_preset_save` / `chat_input_dice_preset_name` / `chat_input_dice_preset_add` / `chat_input_dice_preset_reset` / `chat_input_dice_preset_delete` / `chat_input_dice_preset_already_exists` / `chat_input_dice_preset_saved`（zh/zh-rTW/en 三语，文案可从 antigravity 的 strings.xml 拷贝）。

**⚠️ 二期 DB 升级代价**：装上后 DB 到 v35，回退到官方 v3.3.0（v34）会触发 Room 的降级崩溃，需要清数据或写 `Migration(35, 34)` 删列。一期无此问题。

**一期建议先不做预设**，零 DB 改动更安全，后续随时可加。

---

## 6. 验证清单

- [ ] 编译通过（`./gradlew assembleDebug`）
- [ ] 输入框工具栏出现 🎲 图标
- [ ] 点击 🎲 弹出骰子对话框
- [ ] 「立即投掷」插入数字到光标处
- [ ] 「插入模块」插入 `{{dice:1-20}}`
- [ ] 发送消息后，`{{dice:1-20}}` 变成随机数
- [ ] 中文 `{{骰子:6}}` 也能正确兑现
- [ ] 历史消息里的骰子**不会**重新掷出
- [ ] 语音消息里的骰子占位符也能兑现

---

## 7. 已知风险与注意事项

| 风险 | 说明 | 缓解 |
|------|------|------|
| `HugeIcons.Dices` 不存在 | HugeIcons 图标库可能没有这个图标 | 在 IDE 里输入 `HugeIcons.` 看自动补全，或用 `Icons.Default.Casino` 替代 |
| 助手消息输出 `{{dice:...}}` | 助手消息走 `PlaceholderTransformer`，不会触发骰子（我们只在 `sendQueuedMessage` 做用户消息兑现） | 这是 feature 不是 bug —— 防止历史重掷 |
| 用户手动输入 `{{dice:...}}` | 发送时会正常兑现 | 正常行为 |
| 正则误匹配 | 只匹配 `{{dice:...}}` / `{{骰子:...}}` / `[dice:...]` / `[骰子:...]`，不会误伤普通文本 | 已做 ignoreCase 和快速失败 |

---

## 8. 参考来源

- 本地两版实现：`D:\dsh\aistudio2api\rikkahub-edited\rikkahub-antigravity`（功能全，DB v26）和 `rikkahub-mimo`（精简，DB v25，推荐）
- 上游 v3.3.0：`https://github.com/rikkahub/rikkahub`
- 宏引擎参考（不移植）：`MiaoWuNYA/rikkahub-huadeng`（华灯）、`heikeyangle-code/rikkahub-plus`（mingli2）

---

## 9. 执行顺序建议

1. 先改 `DiceUtils.kt` + `ChatService.kt` + strings → 测试发送后可见骰子是否兑现
2. 再改 `ChatInputState.kt` + `ChatInput.kt` + `DiceInsertDialog.kt` → 测试 UI 入口和即时骰子
3. 跑 `./gradlew test` 确认无回归
4. 打包 `./gradlew assembleDebug` 安装测试

祝顺利！有问题随时回来问。
