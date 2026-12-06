package com.xm.expense.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 更新下载的前台服务：后台下载不能中断，尽量保活。
 *
 * 服务本身不下载——真正的下载由 [UpdateDownloader] 的进程级协程执行，
 * 服务只做两件事：① 占住前台优先级；② 把 StateFlow 的进度映射到通知。
 */
class UpdateDownloadService : Service() {

    companion object {
        private const val CHANNEL = "update_download"
        private const val NOTIFY_ID = 2102

        fun start(context: Context) {
            val intent = Intent(context, UpdateDownloadService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, UpdateDownloadService::class.java)) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        startForeground(NOTIFY_ID, buildNotification(UpdateDownloader.state.value))
        observeJob?.cancel()
        observeJob = scope.launch {
            // 先恢复持久化状态，再开始订阅。顺序反了的话，START_STICKY 复活时
            // StateFlow 已是 Idle，collectLatest 立刻 stopSelf，Ready 永远设不上。
            withContext(Dispatchers.IO) {
                UpdateDownloader.refreshPending(applicationContext, Prefs(applicationContext))
            }
            if (UpdateDownloader.state.value !is UpdateDownloader.DownloadState.Progress) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@launch
            }
            UpdateDownloader.state.collectLatest { state ->
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                when (state) {
                    is UpdateDownloader.DownloadState.Progress -> {
                        nm.notify(NOTIFY_ID, buildNotification(state))
                    }
                    else -> {
                        // Ready 后要复制 APK 再 startActivity；从后台拉起需要前台服务豁免，
                        // 给足 30 秒窗口（慢存储 + 国产 ROM 首启）
                        if (state is UpdateDownloader.DownloadState.Ready) {
                            kotlinx.coroutines.delay(30_000L)
                        }
                        nm.cancel(NOTIFY_ID)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        observeJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    getString(R.string.update_notify_channel),
                    NotificationManager.IMPORTANCE_LOW   // 常驻进度条：安静，不每次刷新都响
                ).apply { setSound(null, null); enableVibration(false) }
            )
        }
    }

    private fun buildNotification(state: UpdateDownloader.DownloadState): Notification {
        val text = when (state) {
            is UpdateDownloader.DownloadState.Progress ->
                if (state.total > 0) getString(R.string.update_downloading_state, state.percent)
                else getString(R.string.update_download_prepare)
            is UpdateDownloader.DownloadState.Ready ->
                getString(R.string.update_installing_state)
            else -> getString(R.string.update_download_prepare)
        }
        val intent = Intent(this, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            this, 2103, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.update_notify_download_title))
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (state is UpdateDownloader.DownloadState.Progress && state.total > 0) {
            builder.setProgress(100, state.percent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }
}
