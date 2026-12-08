package com.xm.expense.util

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.xm.expense.R
import com.xm.expense.domain.Capture
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity
import com.xm.expense.util.island.SuperxIsland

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
 * 渠道走 [SuperxIsland]：v0.13.13 起生产改走 superx 新协议（真机已验证两条实验都能上岛），
 * 不再借媒体通道伪装播放器。
 */
object CaptureIsland {

    /** 独立通知 id：绝不与 [BudgetIsland] 的 4301 冲突。 */
    private const val NOTIFY_ID = 4302

    /** 用户回到 App（尤其是点开卡片直达核对页）时收掉：岛位不该继续被占。 */
    fun dismiss(context: Context) {
        SuperxIsland.dismiss(context.applicationContext, NOTIFY_ID)
    }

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

            // v0.13.13：改走 superx 新协议（真机已验证能上岛），不再借媒体岛。
            val shortCritical = amount
            SuperxIsland.ensureChannel(app)
            SuperxIsland.post(app, NOTIFY_ID, title, text, shortCritical, pi)
        }.getOrDefault(false)
    }
}
