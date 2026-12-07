package com.xm.expense.util

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.xm.expense.R
import com.xm.expense.domain.Capture
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity
import com.xm.expense.util.island.IslandPoster

/**
 * 捕获提醒上岛：识别到一笔支付通知、落进「待确认」表之后，立刻推一张岛卡片。
 *
 * 和 [BudgetIsland] 的区别：
 *  - [BudgetIsland] 是「已经入账」的收支回执，点开进首页看余额；
 *  - 本卡片是「还没入账」的待确认，点开要直达确认页（`CapturesPage`），
 *    所以走 [CheckReminder.EXTRA_OPEN_CAPTURES] 这个既有入口，不另造一套跳转。
 *
 * 通知 id 必须与 [BudgetIsland] 的 4301 不同：共用一个 id 会被系统当成同一条通知刷新，
 * 用户永远只看到最后来的那一类（记账回执和待确认会互相顶掉）。
 *
 * 渠道复用「核对提醒」：语义一致（都是「有东西等你核」），不给用户多出一个可静音的渠道。
 */
object CaptureIsland {

    /** 复用核对提醒渠道，见 [CheckReminder.CHANNEL]。 */
    private const val CHANNEL = CheckReminder.CHANNEL

    /** 独立通知 id：绝不与 [BudgetIsland] 的 4301 冲突。 */
    private const val NOTIFY_ID = 4302

    /**
     * 推一张「待确认」岛卡片。
     *
     * @param capture 刚入库的那条捕获记录
     * @param pendingCount 当前待核对总笔数（>1 时在正文里补一句「另有 N 笔」）
     * @return true = 已尝试推送
     */
    fun notifyCaptured(context: Context, capture: Capture, pendingCount: Int): Boolean {
        val app = context.applicationContext
        if (!BudgetIsland.canPost(app)) return false

        return runCatching {
            CheckReminder.ensureChannel(app)

            val amount = Money.formatYuan(capture.amountCents)
            val title = app.getString(R.string.capture_island_title, capture.source, amount)
            val body = if (capture.merchant.isBlank()) {
                app.getString(R.string.capture_island_text_plain)
            } else {
                app.getString(R.string.capture_island_text, capture.merchant)
            }
            val more = if (pendingCount > 1) {
                app.getString(R.string.capture_island_more, pendingCount - 1)
            } else {
                ""
            }
            val text = listOf(body, more).filter { it.isNotBlank() }.joinToString(" · ")

            val intent = Intent(app, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                // 直达确认页，而不是首页：待确认的东西拖到明天就没人看了
                putExtra(CheckReminder.EXTRA_OPEN_CAPTURES, true)
            }
            val pi = PendingIntent.getActivity(
                app,
                NOTIFY_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification: Notification = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText("$title\n$text"))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()

            IslandPoster.post(app, NOTIFY_ID, notification) {
                FocusNotification.buildPayload(title, text, title)
            }
        }.getOrDefault(false)
    }
}
