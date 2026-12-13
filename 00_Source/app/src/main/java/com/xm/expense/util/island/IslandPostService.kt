package com.xm.expense.util.island

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * 用「前台服务」代发岛卡。
 *
 * ## 为什么非要多一个服务
 *
 * 参考 App（灵动蓝盒 1.7.1）的岛卡不是普通 `notify`，而是从
 * `ResidentIslandNotificationService`（`foregroundServiceType=specialUse`）里
 * `startForeground` 发出去的。清单里那句
 * `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE = user_started_resident_island_notification`
 * 说明这是它刻意走的一条路。
 *
 * 系统的提升通知/岛卡对「常驻」这件事挑得很细：一条普通通知哪怕带了
 * `FLAG_ONGOING_EVENT`，也可能被当静态通知处理；而前台服务的通知是系统认定的
 * 正在进行的任务。我们先把这一层补齐，再看岛认不认。
 *
 * ## 怎么用
 *
 * [post] 把已经装饰好的通知塞进 Intent 启动本服务；服务 `startForeground` 之后
 * 停 1.2 秒，再 `stopForeground(DETACH)` 把服务摘掉、通知留在通知栏（由投递层
 * 20 秒后统一收）。
 *
 * 任何一步失败都退回普通 `notify`，绝不让提醒丢。
 */
class IslandPostService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getIntExtra(EXTRA_ID, 0) ?: 0
        val n = intent?.getParcelableExtra(EXTRA_NOTIFICATION) as? Notification
        if (id == 0 || n == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(id, n)
            }
            // 关键：不能 1 秒就摘。参考 App 的岛卡一直挂在一个「常驻」前台服务上，
            // 一旦 stopForeground，系统就不再把它当「正在进行的任务」，又会掉回普通通知。
            // 所以整张卡的生命周期都保持前台，收卡时再一起摘。
            //
            // v0.29.2：这个时长跟着设置页的「超级岛停留」走，与投递层同一个数——
            // 服务先摘、卡还没到点，卡就会从岛掉回普通通知；反过来则是进程白占着。
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching {
                    if (Build.VERSION.SDK_INT >= 33) {
                        stopForeground(STOP_FOREGROUND_DETACH)
                    } else {
                        @Suppress("DEPRECATION")
                        stopForeground(false)
                    }
                }
                stopSelf()
            }, detachDelayMs(this))
            START_NOT_STICKY
        }.getOrElse {
            runCatching {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
            }
            stopSelf()
            START_NOT_STICKY
        }
    }

    companion object {
        /**
         * 前台服务驻留多久：与投递层 [PromotedIsland.holdMs] 同源（都读设置页那个档位）。
         * 短了会掉回普通通知，长了会跟收卡时间打架。
         */
        private fun detachDelayMs(context: Context): Long =
            PromotedIsland.holdMs(context)

        private const val EXTRA_ID = "island_id"
        private const val EXTRA_NOTIFICATION = "island_notification"

        /**
         * 尝试用前台服务发这条通知。
         *
         * @return true = 服务已启动（真发由服务负责）；false = 起不来，调用方自己 notify
         */
        fun post(context: Context, id: Int, n: Notification): Boolean = runCatching {
            val intent = Intent(context, IslandPostService::class.java).apply {
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_NOTIFICATION, n)
            }
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            true
        }.getOrDefault(false)
    }
}
