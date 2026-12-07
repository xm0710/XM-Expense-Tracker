package com.xm.expense.util.island

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.xm.expense.data.Prefs
import com.xm.expense.util.FocusNotification
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 岛参数投递器：**先确认掐网成功，才允许挂参数**。
 *
 * v0.12 那次「通知被吞」的直接补丁。原来的写法是先把参数挂上再 notify，
 * 一旦鉴权失败，通知既上不了岛、也变不回普通通知。现在的顺序被反过来：
 *
 * ```
 * post → 后台串行队列 → 掐 xmsf 网络
 *                        ├─ 成功 → 挂参数 → notify → 1 秒后恢复网络 → 1.8 秒后复查
 *                        └─ 失败 → 不挂参数，原样发干净通知
 * ```
 *
 * 复查是第二道保险：如果 1.8 秒后发现这条通知不在系统的活跃列表里（被当成
 * 焦点通知解析失败、吞成轻提示），就**摘掉参数重发一次**，保证提醒一定收得到。
 *
 * 投递全部走单线程串行队列：掐网 → notify → 恢复是一组有先后顺序的动作，
 * 并发会互相踩（一条刚恢复网络，另一条的参数已经在飞了）。
 */
object IslandPoster {

    /** 掐网窗口：足够让 notify 进 SystemUI，又短到不影响小米推送。 */
    private const val RESTORE_DELAY_MS = 1000L

    /** 规则落地等待：HyperBridge 在掐网后等 50ms 才 notify，抢在规则生效前发出去等于白干。 */
    private const val SETTLE_DELAY_MS = 50L

    /** 先取消再发之间的间隔：让 SystemUI 把这条当成「新事件」，岛才会重新展开。 */
    private const val CANCEL_GAP_MS = 20L

    /** 复查时刻：必须晚于恢复，否则还在掐网窗口里查不出真实结果。 */
    private const val VERIFY_DELAY_MS = 1800L

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "island-post").apply { isDaemon = true }
    }

    private val timer = Executors.newScheduledThreadPool(2) { r ->
        Thread(r, "island-timer").apply { isDaemon = true }
    }

    /**
     * 是否具备真上岛条件：开关开 + 系统有岛形态 + Shizuku 授权 + xmsf 存在。
     * 四个条件缺一不可，缺任何一个都走干净通知。
     */
    fun canAttach(context: Context): Boolean = runCatching {
        val app = context.applicationContext
        Prefs(app).islandEnabled &&
            FocusNotification.hasIsland(app) &&
            XmsfGate.canAttempt(app)
    }.getOrDefault(false)

    /**
     * 投递一条通知：能上岛就上岛，不能就干净发。
     *
     * @param islandParams 岛参数 JSON 的惰性构造（只在真的掐网成功后才调用）；
     *                     传 null 等价于「这条不打算上岛」
     * @return true = 已入队（不代表一定显示，显示与否由系统决定）
     */
    fun post(
        context: Context,
        id: Int,
        notification: Notification,
        islandParams: (() -> String)? = null
    ): Boolean {
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val params = islandParams?.takeIf { canAttach(app) }

        return runCatching {
            worker.execute {
                val blocked = params != null &&
                    runCatching { XmsfGate.block(app) }.getOrDefault(false)

                // 双保险：只有掐网成功才挂参数；参数构造失败也只是少个岛，不影响通知
                val json = if (blocked) runCatching { params!!.invoke() }.getOrNull() else null
                if (json != null) {
                    notification.extras.putString(FocusNotification.EXTRA_KEY, json)
                    // 防火墙规则落地要一点时间；这里等 50ms 再发，别抢在规则生效之前
                    runCatching { Thread.sleep(SETTLE_DELAY_MS) }
                    // 同 id 的旧通知不先取消，SystemUI 有时只静默更新内容、不再展开岛
                    runCatching { nm.cancel(id) }
                    runCatching { Thread.sleep(CANCEL_GAP_MS) }
                }

                try {
                    nm.notify(id, notification)
                } catch (t: Throwable) {
                    // 投递失败绝不能影响记账本身
                } finally {
                    if (blocked) {
                        timer.schedule(
                            { runCatching { XmsfGate.restore(app) } },
                            RESTORE_DELAY_MS,
                            TimeUnit.MILLISECONDS
                        )
                    }
                }

                // 挂了参数才复查：岛没上成、通知还被吞了，就把参数摘掉重发
                if (json != null) {
                    timer.schedule(
                        { recoverIfSwallowed(app, nm, id, notification) },
                        VERIFY_DELAY_MS,
                        TimeUnit.MILLISECONDS
                    )
                }
            }
            true
        }.getOrDefault(false)
    }

    /**
     * 复查 + 兜底重发。
     *
     * [NotificationManager.getActiveNotifications] 只能看到本应用的通知，
     * 不需要额外权限；个别 ROM 会抛异常，此时按「还在」处理，宁可不动也不要乱重发。
     */
    private fun recoverIfSwallowed(
        context: Context,
        nm: NotificationManager,
        id: Int,
        notification: Notification
    ) {
        val alive = runCatching {
            nm.activeNotifications.any { it.id == id }
        }.getOrDefault(true)
        if (alive) return

        runCatching {
            notification.extras.remove(FocusNotification.EXTRA_KEY)
            nm.notify(id, notification)
        }
    }
}
