package me.rerere.rikkahub.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.R
import me.rerere.rikkahub.conversationIntent
import org.koin.android.ext.android.inject
import kotlin.uuid.Uuid

private const val TAG = "ChatGenerationFgs"

/**
 * Keeps the app process in the foreground while one or more chat generations are active.
 *
 * Generation itself remains owned by [ChatService]. This service only provides the Android
 * foreground-service lifetime required for streaming to continue after the activity is hidden.
 *
 * 存活判定改看 [ChatGenerationTracker] 而不是 ACQUIRE/RELEASE intent: 应用在后台时
 * `Context.startService()` 会被系统拒绝 (Android 8+ 的后台服务限制, OEM 还可能更严),
 * 原来那条 release 被 `runCatching` 吞掉, 服务里的登记表就永远清不空, `stopSelf()` 不执行,
 * 常驻的「正在生成回复…」通知就挂在通知栏上直到用户手动清 —— 这正是要修的现象。
 */
class ChatGenerationForegroundService : Service() {
    companion object {
        private const val ACTION_ACQUIRE = "me.rerere.rikkahub.action.CHAT_GENERATION_ACQUIRE"
        private const val ACTION_RELEASE = "me.rerere.rikkahub.action.CHAT_GENERATION_RELEASE"
        private const val EXTRA_GENERATION_ID = "generation_id"
        private const val EXTRA_CONVERSATION_ID = "conversation_id"
        private const val EXTRA_ACTIVITY = "activity"

        const val NOTIFICATION_ID = 2002

        fun acquire(
            context: Context,
            generationId: Uuid,
            conversationId: Uuid,
            activity: SessionActivity = SessionActivity.Generating,
        ): Boolean {
            val id = generationId.toString()
            // 先登记再拉起服务: 之后不管 startForegroundService 成功与否, 都有确定的状态可查
            ChatGenerationTracker.acquire(id, conversationId.toString(), activity)
            val intent = Intent(context, ChatGenerationForegroundService::class.java).apply {
                action = ACTION_ACQUIRE
                putExtra(EXTRA_GENERATION_ID, id)
                putExtra(EXTRA_CONVERSATION_ID, conversationId.toString())
                putExtra(EXTRA_ACTIVITY, activity.name)
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure {
                Log.e(TAG, "Unable to start chat generation foreground service", it)
                ChatGenerationTracker.release(id)
            }.getOrDefault(false)
        }

        fun release(context: Context, generationId: Uuid) {
            val id = generationId.toString()
            // 先改进程内状态: 服务的观察者据此退出, 不依赖后台能否 startService
            ChatGenerationTracker.release(id)
            val intent = Intent(context, ChatGenerationForegroundService::class.java).apply {
                action = ACTION_RELEASE
                putExtra(EXTRA_GENERATION_ID, id)
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                // 后台被拒不重要, 状态已经更新, 观察者会退出
                Log.w(TAG, "Unable to notify chat generation foreground service", it)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var isForeground = false
    private var generationObserver: Job? = null

    /** 正在展示的通知内容, 内容没变就不重复写通知 */
    private var shownGeneration: ChatGenerationTracker.Entry? = null

    /** 最近一次 start 请求, stopSelf 用它以免停掉后来者的前台状态 */
    private var latestStartId = 0

    private val appScope: AppScope by inject()
    private val chatService: ChatService by inject()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            ACTION_ACQUIRE -> {
                // 这里绝不能用 intent 里的 extras 补登记: 生成可能在服务启动前就结束了
                // (registry 已空), 补登记会把刚清掉的记录又加回去, 通知就再也不会消失。
                if (ChatGenerationTracker.activeCount > 0) {
                    observeGenerations()
                } else {
                    // 已经结束: 直接退出。不能在这里补一次 startForeground —— 应用若已被
                    // 切到后台, Android 12+ 会抛 ForegroundServiceStartNotAllowedException。
                    // startForegroundService 的「必须 startForeground」义务用 stopSelf 解除即可。
                    stopService()
                }
            }

            ACTION_RELEASE -> {
                intent.getStringExtra(EXTRA_GENERATION_ID)?.let(ChatGenerationTracker::release)
                if (ChatGenerationTracker.activeCount > 0) {
                    observeGenerations()
                } else {
                    stopService()
                }
            }

            else -> {
                if (ChatGenerationTracker.activeCount > 0) {
                    observeGenerations()
                } else {
                    stopService()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.e(TAG, "Foreground service timed out (type=$fgsType)")
        ChatGenerationTracker.generations.value.values
            .mapNotNull { runCatching { Uuid.parse(it.conversationId) }.getOrNull() }
            .distinct()
            .forEach { conversationId ->
                appScope.launch {
                    chatService.stopGeneration(conversationId)
                }
            }
        // Android only allows a few seconds after onTimeout before raising RemoteServiceException.
        ChatGenerationTracker.clear()
        stopService()
    }

    /**
     * 订阅生成登记簿。生成全部结束的那一刻立刻退出前台, 这条路径不依赖任何 intent 送达。
     */
    private fun observeGenerations() {
        if (generationObserver != null) return
        generationObserver = serviceScope.launch {
            ChatGenerationTracker.generations.collect { generations ->
                val latest = generations.entries.lastOrNull()?.value
                if (latest == null) {
                    shownGeneration = null
                    stopService()
                    return@collect
                }
                // 同一个 generationId 也可能从 Generating 变 Compressing, 要比整条记录
                if (latest == shownGeneration) return@collect
                showForeground(latest)
            }
        }
    }

    private fun showForeground(generation: ChatGenerationTracker.Entry) {
        try {
            val notification = buildNotification(generation)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForeground = true
            shownGeneration = generation
        } catch (e: Exception) {
            // Android 12+ 在应用处于后台时可能拒绝 startForeground
            // (ForegroundServiceStartNotAllowedException)。这时不要再尝试进前台,
            // 直接收掉服务与通知, 否则留下一条无主的常驻通知。
            Log.e(TAG, "Failed to enter foreground", e)
            ChatGenerationTracker.clear()
            stopService()
        }
    }

    private fun stopService() {
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        // 用 startId 收敛: 期间若有新的 start 请求进来就不会被误停
        stopSelf(latestStartId)
    }

    private fun buildNotification(generation: ChatGenerationTracker.Entry) =
        NotificationCompat.Builder(this, CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(
                getString(
                    when (generation.activity) {
                        SessionActivity.Generating -> R.string.notification_live_update_title
                        SessionActivity.Compressing -> R.string.chat_page_compressing
                    }
                )
            )
            .setContentIntent(getConversationPendingIntent(generation.conversationId))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun getConversationPendingIntent(conversationId: String): PendingIntent {
        return PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            conversationIntent(this, conversationId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
