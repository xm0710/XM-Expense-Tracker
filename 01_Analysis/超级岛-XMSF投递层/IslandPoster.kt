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
 * 这是 v0.12 那次「通知被吞」事故的直接补丁。原来的写法是先把参数挂上再 notify，
 * 一旦鉴权失败，通知既上不了岛也变不回普通通知。现在的顺序被反过来：
 *
 * ```
 * notify 请求 → 后台线程 → 掐 xmsf 网络（成功？）
 *                          ├─ 成功 → 挂参数 + notify → 1 秒后恢复网络
 *                          └─ 失败 → 不挂参数，原样发干净通知
 * ```
 *
 * 也就是说：**只有掐网成功这一条分支会碰 `notification.extras`**，
 * 任何失败路径拿到的都是一条普通通知，不会再出现「提醒彻底消失」。
 *
 * 投递全部放在单线程串行队列里：掐网 → notify → 恢复是一组有先后顺序的动作，
 * 并发会互相踩（一个刚恢复网络，另一个的参数已经在飞了）。
 */
object IslandPoster {

    /** 掐网窗口：足够让 notify 进 SystemUI，又短到不影响小米推送。 */
    private const val RESTORE_DELAY_MS = 1000L

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "island-post").apply { isDaemon = true }
    }

    private val restorer = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "island-restore").apply { isDaemon = true }
    }

    /**
     * 是否具备真上岛条件：开关开 + 系统有岛形态 + Shizuku 授权 + xmsf 存在。
     *
     * 四个条件缺一不可，缺任何一个都走干净通知。
     */
    fun canAttach(context: Context): Boolean = runCatching {
        val app = context.applicationContext
        Prefs(app).islandEnabled &&
            FocusNotification.hasIsland(app) &&
            XmsfGate.canAttempt(app)
    }.getOrDefault(false)

    /**
     * 投递一条通知，能上岛就上岛，不能就干净发。
     *
     * @param islandParams 岛参数 JSON 的惰性构造（只在真的掐网成功后才调用，避免白算）；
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

                try {
                    // 双保险：只有掐网成功才挂参数；参数构造失败也只是少个岛，不影响通知
                    val json = if (blocked) runCatching { params!!.invoke() }.getOrNull() else null
                    if (json != null) {
                        notification.extras.putString(FocusNotification.EXTRA_KEY, json)
                    }
                    nm.notify(id, notification)
                } catch (t: Throwable) {
                    // 投递失败绝不能影响记账本身
                } finally {
                    if (blocked) {
                        restorer.schedule(
                            { runCatching { XmsfGate.restore(app) } },
                            RESTORE_DELAY_MS,
                            TimeUnit.MILLISECONDS
                        )
                    }
                }
            }
            true
        }.getOrDefault(false)
    }
}
