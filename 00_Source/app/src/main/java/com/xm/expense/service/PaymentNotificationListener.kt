package com.xm.expense.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Dates
import com.xm.expense.domain.NotificationParser
import com.xm.expense.util.CaptureChangeBus
import com.xm.expense.util.CaptureNotify
import java.util.concurrent.Executors

/**
 * 支付通知监听：把微信支付 / 支付宝 / 云闪付的消费通知捕获成「待确认」记录。
 *
 * 边界（都是刻意的）：
 *  - 只解析白名单包名，其它应用的通知看都不看；
 *  - 只保存金额、商户、时间、来源和标题，不保存通知全文；
 *  - 捕获不直接入账——三池模型要求每笔明确刚需/弹性，必须由用户确认；
 *  - 开关由用户在设置里打开，默认关闭。
 */
class PaymentNotificationListener : NotificationListenerService() {

    private val io = Executors.newSingleThreadExecutor()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val target = sbn ?: return
        val prefs = Prefs(this)
        if (!prefs.captureEnabled) return

        // v0.29.0：通知不再「让位」，改当**占位**。
        //
        // v0.28.1 曾经让通知直接 return，结果是一旦无障碍没读到（没开、页面没停住、
        // 支付宝不弹详情），这一笔就彻底没了。现在的分工是：
        //  - 通知先到 → 只落一条 placeholder 占位（金额 / 来源 / 到达时间）；
        //  - 用户点开账单详情 → 无障碍读到单号与真实支付时间 → **就地升级这一行**；
        //  - 一直没补上 → 它只是「待补全」，不会被当成两条。
        // 所以这里不再判断无障碍是否授权，也不重复推卡片（去重交给仓库）。

        val notification = target.notification ?: return
        // 分组摘要通知没有正文，且会跟着子通知重复到达
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        // 持续型通知（进度条、正在播放之类）不是交易
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        // 正文可能藏在三处：折叠态 TEXT、展开态 BIG_TEXT、状态栏 ticker。
        // 有些 ROM 只填 ticker（尤其锁屏时），只看 EXTRA_TEXT 会整条漏掉。
        val body = listOf(
            extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
            notification.tickerText?.toString().orEmpty()
        ).filter { it.isNotBlank() }.joinToString(" ")
        val parsed = NotificationParser.parse(target.packageName, title, body) ?: return

        val capturedAt = target.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val capture = Capture(
            id = "",
            fingerprint = NotificationParser.fingerprint(
                parsed.packageName, parsed.amountCents, parsed.kind, parsed.merchant
            ),
            source = parsed.source,
            packageName = parsed.packageName,
            amountCents = parsed.amountCents,
            merchant = parsed.merchant,
            date = Dates.fromEpochMillis(capturedAt),
            capturedAt = capturedAt,
            kind = parsed.kind,
            title = parsed.title,
            // 关键：这是占位，不是这一笔的最终身份。等详情页来补单号与真实时间。
            placeholder = true
        )

        // 写库不阻塞通知回调线程
        io.execute {
            runCatching {
                val repo = Repo.get(applicationContext)
                if (repo.insertCaptureIfNew(capture)) {
                    prefs.captureLastAt = capturedAt
                    // 落库成功才推「待确认」通知：没进库就推，用户点进去会找不到这条记录。
                    // 重复通知被指纹去重时这里不会执行，也就不会重复弹卡片。
                    val pending = runCatching {
                        repo.captures(CaptureStatus.PENDING).size
                    }.getOrDefault(1)
                    CaptureNotify.notifyCaptured(applicationContext, capture, pending)
                    CaptureChangeBus.notifyChanged()
                }
            }
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
