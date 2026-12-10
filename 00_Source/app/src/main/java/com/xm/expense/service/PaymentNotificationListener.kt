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
import com.xm.expense.util.A11yAccess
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

        // v0.28.1：无障碍能读账单详情页时，**通知这条就别再抢着记了**。
        //
        // 通知能给的最多是一句「微信支付 ¥10.00」+ 弹窗时间，商户是「微信支付」、
        // 时间还常常是通知标题里的「晚上 6:52」；详情页有商户全称、交易单号、真实支付时间。
        // 两条都进库就是用户在待核对里看到的「一堆微信支付 ¥10.00」——正是他要求停掉的东西。
        //
        // 只在**无障碍确实已授权**时让位：没授权就还得靠通知兜底，否则一笔都收不到。
        if (prefs.a11yEnabled && A11yAccess.isGranted(this)) return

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
            title = parsed.title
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
                }
            }
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
