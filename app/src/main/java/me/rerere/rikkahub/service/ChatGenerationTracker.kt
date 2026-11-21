package me.rerere.rikkahub.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 进程内在跑的生成任务登记簿, [ChatGenerationForegroundService] 靠它决定前台服务的存活。
 *
 * 为什么不用 Intent 传 release: release 原来走 `context.startService()`, 应用在后台时
 * (Android 8+ 的后台服务限制, 或 OEM 更严格的策略) 这个调用会被系统拒绝, 只是被
 * runCatching 吞掉打个日志。那条 release 丢了以后服务里的 activeGenerations 永远清不空,
 * stopSelf 也就不会执行, 常驻的「正在生成回复…」通知就一直挂在通知栏上 —— 正是要修的现象。
 *
 * 现在改成本进程内的状态流: 生成结束直接改这里, 与能否从后台拉起服务无关。
 */
internal object ChatGenerationTracker {

    internal data class Entry(val conversationId: String, val activity: SessionActivity)

    private val _generations = MutableStateFlow<Map<String, Entry>>(emptyMap())

    /** generationId -> 该次生成所属的会话与阶段 */
    val generations: StateFlow<Map<String, Entry>> = _generations.asStateFlow()

    val activeCount: Int get() = _generations.value.size

    fun acquire(generationId: String, conversationId: String, activity: SessionActivity) {
        _generations.update { current -> current + (generationId to Entry(conversationId, activity)) }
    }

    fun release(generationId: String) {
        _generations.update { current -> current - generationId }
    }

    fun clear() {
        _generations.value = emptyMap()
    }

    /** 最近登记的一次生成, 前台通知展示它的阶段 */
    fun latest(): Entry? = _generations.value.values.lastOrNull()
}
