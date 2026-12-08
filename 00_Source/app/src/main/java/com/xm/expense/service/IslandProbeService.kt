package com.xm.expense.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.xm.expense.util.island.SuperxIsland

/**
 * 前台服务版 superx 探针（通知 id 4398）。
 *
 * ## 为什么还要一条「前台服务」实验
 *
 * 逆向灵动蓝盒时发现，它那条能出岛的卡片**是一个常驻前台服务（FGS）的通知**：
 * `ResidentIslandNotificationService` + `startForeground(...)`。
 * 而我们 v0.13.1~v0.13.11 的所有尝试，都是「在 Activity/进程里 notify 一下就完事」——
 * 通知没有挂在 FGS 上，系统只把它当一条普通常驻通知。
 *
 * 澎湃的超级岛更像「实时活动位」：媒体、通话、计时、导航这类**长时间在跑的活动**才配占岛。
 * 所以这一条把通知做成真正的前台服务通知，用同一套 extras 再试一次。
 *
 * 挂 [HOLD_MS] 之后自己摘掉并 stopSelf，不留常驻、不占电池。
 */
class IslandProbeService : Service() {

    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "支出 ¥25.00"
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "微信 · 待确认"
        val short = intent?.getStringExtra(EXTRA_SHORT) ?: "¥25.00"

        SuperxIsland.ensureChannel(this)
        val n = SuperxIsland.build(this, title, text, short, null)

        // startForeground 必须在 5 秒内调用，否则系统直接抛 ANR/Crash。
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(ID, n)
            }
        }

        main.postDelayed({
            runCatching {
                if (Build.VERSION.SDK_INT >= 24) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
            }
            stopSelf()
        }, HOLD_MS)

        return START_NOT_STICKY
    }

    companion object {
        const val ID = 4398
        const val HOLD_MS = 12_000L

        const val EXTRA_TITLE = "island_title"
        const val EXTRA_TEXT = "island_text"
        const val EXTRA_SHORT = "island_short"

        fun intent(context: Context, title: String, text: String, short: String): Intent =
            Intent(context, IslandProbeService::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_SHORT, short)

        fun start(context: Context) {
            val app = context.applicationContext
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(
                    app,
                    intent(app, "支出 ¥25.00", "微信 · 待确认", "¥25.00")
                )
            }
        }

        fun stop(context: Context) {
            runCatching { context.applicationContext.stopService(Intent(context, IslandProbeService::class.java)) }
        }
    }
}
