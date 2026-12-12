package com.xm.expense

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.CaptureStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 捕获的**来源优先**（v0.28.1）——用真 SQLite 跑。
 *
 * 用户看到的现场是：待核对里七条「微信支付」支出，商户名是「晚上 6:52」这种通知标题里的时间。
 * 原因不是解析器认不出详情页，而是**通知先到、占了近重复那个坑**，详情页那条被当重复丢掉。
 *
 * 这一组锁的就是：通知只能当兜底，详情页那条到了要**升级**原来那条，而不是被丢掉。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CapturePriorityTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        resetRepo()
        ctx.deleteDatabase(DbHelper.DB_NAME)
    }

    @After
    fun tearDown() {
        resetRepo()
        ctx.deleteDatabase(DbHelper.DB_NAME)
    }

    /** Repo 是进程级单例，测试之间必须重置，否则会拿到上个测试的 context。 */
    private fun resetRepo() {
        val f = Repo::class.java.getDeclaredField("instance")
        f.isAccessible = true
        f.set(null, null)
    }

    private fun capture(
        amount: Long,
        at: Long,
        merchant: String,
        title: String,
        orderNo: String = "",
        date: String = "2026-12-10"
    ) = Capture(
        id = "",
        fingerprint = if (orderNo.isBlank()) {
            "com.tencent.mm|$amount|EXPENSE|$merchant"
        } else {
            "com.tencent.mm|$orderNo${com.xm.expense.data.Repository.ORDER_KEY}$amount"
        },
        source = "微信支付",
        packageName = "com.tencent.mm",
        amountCents = amount,
        merchant = merchant,
        date = date,
        capturedAt = at,
        kind = CaptureKind.EXPENSE,
        title = title,
        // v0.29.0：没有单号的那条就是「通知占位」，有单号的是详情页读到的成品
        orderNo = orderNo,
        placeholder = orderNo.isBlank()
    )

    @Test
    fun `通知先到、详情页后到，只剩一条且写的是真商户`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L

        // 通知那条：商户只能写成「微信支付」，时间还是弹窗里的「晚上 6:52」
        assertTrue(
            "通知那条应当入库（此时是唯一来源）",
            repo.insertCaptureIfNew(capture(1_000L, t0, "微信支付", "晚上 6:52"))
        )

        // 详情页那条：有商户全称、交易单号、真实支付时间
        assertFalse(
            "同一笔不许再插一条",
            repo.insertCaptureIfNew(
                capture(1_000L, t0 + 40_000L, "古茗科技集团", "无障碍捕获 · 账单详情 · 单号尾 0112", "45000004242")
            )
        )

        val list = repo.captures(CaptureStatus.PENDING)
        assertEquals("七条微信支付的根源就在这里：同一笔只能有一条", 1, list.size)
        assertEquals("商户必须被详情页升级成真名字", "古茗科技集团", list[0].merchant)
        assertTrue("升级后要认得出这是读屏来的", list[0].fromScreen)
    }

    @Test
    fun `详情页先到时通知再来，通知直接认输`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(
            repo.insertCaptureIfNew(
                capture(1_250L, t0, "古茗科技集团", "无障碍捕获 · 账单详情 · 单号尾 0112", "45000004242")
            )
        )
        assertFalse(
            "详情页已经记过了，通知这条不能再插",
            repo.insertCaptureIfNew(capture(1_250L, t0 + 30_000L, "微信支付", "微信支付"))
        )
        val list = repo.captures(CaptureStatus.PENDING)
        assertEquals(1, list.size)
        assertEquals("不能被通知那条覆盖回去", "古茗科技集团", list[0].merchant)
    }

    @Test
    fun `金额不同的两笔都要留下`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(capture(600L, t0, "微信支付", "晚上 6:52")))
        assertTrue(
            "金额不同就是两笔，近重复窗口不能把正常消费吃掉",
            repo.insertCaptureIfNew(capture(1_000L, t0 + 20_000L, "微信支付", "晚上 6:52"))
        )
        assertEquals(2, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `同一单号重复读到只入一次`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(
            repo.insertCaptureIfNew(
                capture(500L, t0, "古茗科技集团", "无障碍捕获 · 账单详情", "45000009999")
            )
        )
        assertFalse(
            "同一单号隔多久都只算一笔",
            repo.insertCaptureIfNew(
                capture(500L, t0 + 30 * 60_000L, "古茗科技集团", "无障碍捕获 · 账单详情", "45000009999", "2026-12-09")
            )
        )
    }
}
