package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

/**
 * 骰子预设：一组常用的最小/最大值，显示在掷骰子弹窗的快捷 chip 上。
 *
 * 存在设置里（和快捷消息同一套 DataStore 机制），不进入会话数据库。
 */
@Serializable
data class DicePreset(
    val min: Int,
    val max: Int,
    val name: String = "",
) {
    /** chip 上显示的文案：有名字就带上名字，没有名字时按区间生成 D 表达式。 */
    val displayLabel: String
        get() = when {
            name.isNotBlank() && (name.contains("(") || name.contains("~") || name.contains("-")) -> name
            name.isNotBlank() -> "$name ($min~$max)"
            min == 1 -> "D$max (1~$max)"
            else -> "$min~$max"
        }
}

/** 内置的三个预设，删空了或重置时回到这一组。 */
val DEFAULT_DICE_PRESETS = listOf(
    DicePreset(min = 1, max = 6, name = "D6"),
    DicePreset(min = 1, max = 20, name = "D20"),
    DicePreset(min = 1, max = 100, name = "D100"),
)
