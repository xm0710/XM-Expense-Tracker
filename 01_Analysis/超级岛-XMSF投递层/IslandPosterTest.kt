package com.xm.expense

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.util.FocusNotification
import com.xm.expense.util.island.IslandPoster
import com.xm.expense.util.island.XmsfGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * 落地路径：`app/src/test/java/com/xm/expense/IslandPosterTest.kt`
 *
 * 守的是「上不了岛也绝不能丢通知」这条底线：
 * Robolectric 里没有 Shizuku、也没有 com.xiaomi.xmsf，等于最坏情况，
 * 此时必须原样发出干净通知、且绝不挂 `miui.focus.param`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IslandPosterTest {

    private fun ctx(): Context = ApplicationProvider.getApplicationContext()

    private fun notification(context: Context) = NotificationCompat.Builder(context, "test")
        .setSmallIcon(android.R.drawable.ic_menu_info_details)
        .setContentTitle("支出 ¥25.00")
        .setContentText("余额 ¥100.00")
        .build()

    private fun nm(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Test
    fun `没有 Shizuku 时不具备上岛条件`() {
        assertFalse(IslandPoster.canAttach(ctx()))
    }

    @Test
    fun `条件不满足时通知照常发且绝不挂岛参数`() {
        val context = ctx()
        val n = notification(context)
        assertTrue(IslandPoster.post(context, 4301, n) { FocusNotification.buildPayload("t", "c", "t") })
        Thread.sleep(400)

        val posted = shadowOf(nm(context)).allNotifications
        assertEquals("通知必须照常投递，不能被吞", 1, posted.size)
        assertFalse(
            "掐网没成功就挂参数 = v0.12 那次通知被吞的复现",
            posted[0].extras.containsKey(FocusNotification.EXTRA_KEY)
        )
    }

    @Test
    fun `条件不满足时连参数构造函数都不该被调用`() {
        val context = ctx()
        val calls = AtomicInteger(0)
        assertTrue(IslandPoster.post(context, 4302, notification(context)) {
            calls.incrementAndGet()
            FocusNotification.buildPayload("t", "c", "t")
        })
        Thread.sleep(400)
        assertEquals("白算 JSON 是浪费，更说明分支走错了", 0, calls.get())
    }

    @Test
    fun `非小米系统闸门直接返回 false`() {
        val context = ctx()
        assertNull("Robolectric 里没有 com.xiaomi.xmsf", XmsfGate.xmsfUid(context))
        assertFalse(XmsfGate.canAttempt(context))
        assertFalse(XmsfGate.block(context))
    }
}
