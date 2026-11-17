package me.rerere.rikkahub.utils

import kotlin.random.Random

/**
 * 匹配骰子占位符，两种括号、两个关键字、四种范围分隔符。
 *
 * - `{{dice:1-20}}` / `{{骰子:1至20}}` / `[dice:6]` / `[骰子:1~6]`
 */
private val DICE_REGEX = Regex(
    """(?i)\{\{(?:dice|骰子)[:：]\s*(-?\d+)(?:\s*(?:[-~,，至到])\s*(-?\d+))?\s*\}\}|\[(?:dice|骰子)[:：]\s*(-?\d+)(?:\s*(?:[-~,，至到])\s*(-?\d+))?\s*\]"""
)

/**
 * 掷骰子生成指定范围的随机整数，上下限包含在内。
 *
 * @param min 下限（包含）
 * @param max 上限（包含）
 * @return 范围内的随机整数，上下限相同时直接返回该值
 */
fun rollDice(min: Int, max: Int): Int {
    val lower = minOf(min, max)
    val upper = maxOf(min, max)
    if (lower == upper) return lower
    return Random.nextInt(lower, upper + 1)
}

/**
 * 解析并替换文本中的骰子占位符为随机数。
 *
 * 支持格式：
 * - `{{dice:1-100}}`, `{{dice:1~20}}`, `{{dice:1,6}}`, `{{dice:20}}`
 * - `{{骰子:1-100}}`, `{{骰子:1到100}}`, `{{骰子:1至100}}`
 * - `[dice:1-100]`, `[骰子:1-100]`
 *
 * 单参数时：`{{dice:6}}` → 1~6；`{{dice:-6}}` → -6~-1；`{{dice:0}}` → 0。
 * 只在用户消息发送时调用一次，历史消息不重复兑现。
 */
fun String.resolveDiceRolls(): String {
    // 快速失败：不含关键字时零开销返回原文
    if (!contains("dice", ignoreCase = true) && !contains("骰子")) {
        return this
    }
    return DICE_REGEX.replace(this) { matchResult ->
        val g1 = matchResult.groups[1]?.value
        val g2 = matchResult.groups[2]?.value
        val g3 = matchResult.groups[3]?.value
        val g4 = matchResult.groups[4]?.value

        val num1Str = g1 ?: g3
        val num2Str = g2 ?: g4

        if (num1Str != null) {
            val num1 = num1Str.toIntOrNull() ?: return@replace matchResult.value
            val (min, max) = if (num2Str != null) {
                val num2 = num2Str.toIntOrNull() ?: return@replace matchResult.value
                minOf(num1, num2) to maxOf(num1, num2)
            } else {
                if (num1 >= 1) {
                    1 to num1
                } else if (num1 <= -1) {
                    num1 to -1
                } else {
                    0 to 0
                }
            }
            rollDice(min, max).toString()
        } else {
            matchResult.value
        }
    }
}
