package me.rerere.rikkahub.service

import android.app.Notification
import android.app.NotificationManager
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.SSH_FORWARD_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.data.repository.SshForwardManager
import me.rerere.rikkahub.data.repository.SshForwardStatus
import org.koin.android.ext.android.inject

private const val TAG = "SshForwardService"

/**
 * 让 SSH 端口转发在应用退到后台后继续跑。
 *
 * Android 有后台执行限制: 应用离开前台一段时间后进程会被挂起/回收, 隧道就断了 —— 这正是
 * 用 ConnectBot 时会遇到的问题。这里用前台服务把进程拉住, 配合
 * [SshForwardManager] 的自动重连, 隧道就能一直在。
 *
 * 有转发在跑时显示常驻通知, 最后一台转发停掉后自动退出, 不白占内存。
 */
class SshForwardService : Service() {

    companion object {
        const val ACTION_SYNC = "me.rerere.rikkahub.action.SSH_FORWARD_SYNC"

        // 与 ChatGenerationForegroundService 的 2002 分开: 两条常驻通知若共用 ID 会互相覆盖,
        // 一方停掉时可能把另一方还在用的通知一起取消。
        const val NOTIFICATION_ID = 2006

        /** 转发状态变了就调用: 有转发就拉起服务, 全停了就让它自己退出 */
        fun sync(context: Context) {
            val intent = Intent(context, SshForwardService::class.java).apply {
                action = ACTION_SYNC
            }
            runCatching { context.startForegroundService(intent) }
                .onFailure { Log.w(TAG, "Failed to start SSH forward service", it) }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, SshForwardService::class.java))
            }.onFailure { Log.w(TAG, "Failed to stop SSH forward service", it) }
        }
    }

    private val sshForwardManager: SshForwardManager by inject()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var stateObserverJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!sshForwardManager.hasActiveForwards) {
            Log.i(TAG, "No active forwards, not staying in foreground")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startForegroundCompat()) {
            stopSelf()
            return START_NOT_STICKY
        }
        startObservingState()
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun startForegroundCompat(): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(sshForwardManager.state.value.values.toList()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(sshForwardManager.state.value.values.toList())
            )
        }
        true
    } catch (e: Exception) {
        // 和 WebServerService 一样兜住部分 OEM ROM 拒绝 FGS 的情况
        Log.e(TAG, "Failed to start foreground service", e)
        false
    }

    private fun startObservingState() {
        if (stateObserverJob != null) return
        stateObserverJob = serviceScope.launch {
            sshForwardManager.state
                .map { it.values.toList() }
                .distinctUntilChanged()
                .collect { statuses ->
                    val running = statuses.filter { it.running || it.starting }
                    if (running.isEmpty()) {
                        // 用户把最后一条转发关掉了, 服务没有存在的必要
                        ServiceCompat.stopForeground(this@SshForwardService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@collect
                    }
                    updateNotification(buildNotification(running))
                }
        }
    }

    private fun updateNotification(notification: Notification) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun buildLaunchPendingIntent() = PendingIntent.getActivity(
        this,
        0,
        packageManager.getLaunchIntentForPackage(packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(statuses: List<SshForwardStatus>): Notification {
        val running = statuses.count { it.running }
        val reconnecting = statuses.count { !it.running }
        val title = when {
            reconnecting > 0 -> getString(R.string.notification_ssh_forward_reconnecting)
            else -> getString(R.string.notification_ssh_forward_running)
        }
        val text = if (running + reconnecting <= 1) {
            statuses.firstOrNull()?.let { "${it.localEndpoint} → ${it.remoteEndpoint}" }
                ?: getString(R.string.notification_channel_ssh_forward)
        } else {
            getString(R.string.notification_ssh_forward_count, running + reconnecting)
        }
        return NotificationCompat.Builder(this, SSH_FORWARD_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(buildLaunchPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
