package com.xm.expense

import android.content.ContentValues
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v0.29.0：**一笔到底算几笔**——用真 SQLite 跑。
 *
 * 这一组锁四件事：
 *  1. 单号是硬键，数据库唯一索引真的挡得住（不是靠应用层 if）；
 *  2. 通知占位被详情页读到后就地升级，全程只有一行；
 *  3. 两笔同价、单号不同的真实消费不许被近重复窗口合并；
 *  4. 已经确认入账的账单（bills.source_order_no）也参与去重。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaptureOrderTest {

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

    private fun resetRepo() {
        val f = Repo::class.java.getDeclaredField("instance")
        f.isAccessible = true
        f.set(null, null)
    }

    private fun placeholder(amount: Long, at: Long, merchant: String = "微信支付") = Capture(
        id = "",
        fingerprint = "com.tencent.mm|$amount|EXPENSE|$merchant",
        source = "微信支付",
        packageName = "com.tencent.mm",
        amountCents = amount,
        merchant = merchant,
        date = "2026-12-10",
        capturedAt = at,
        kind = CaptureKind.EXPENSE,
        title = "微信支付",
        placeholder = true
    )

    private fun detail(
        amount: Long,
        at: Long,
        orderNo: String,
        merchant: String = "古茗科技集团有限公司",
        paidAt: Long = 0L
    ) = Capture(
        id = "",
        fingerprint = "com.tencent.mm|order|$orderNo",
        source = "微信支付",
        packageName = "com.tencent.mm",
        amountCents = amount,
        merchant = merchant,
        date = "2026-12-09",
        capturedAt = at,
        kind = CaptureKind.EXPENSE,
        title = "无障碍捕获 · 账单详情 · 单号尾 ${orderNo.takeLast(4)}",
        orderNo = orderNo,
        paidAt = paidAt,
        paidAtSource = Capture.TIME_DETAIL,
        merchantFull = merchant
    )

    @Test
    fun `通知占位被详情页升级后只剩一行且字段都补齐`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L

        assertTrue("占位先落地", repo.insertCaptureIfNew(placeholder(1_200L, t0)))
        assertEquals(1, repo.captures(CaptureStatus.PENDING).size)

        // 用户点开账单详情：真实时间 19:25:44，单号 4500…
        val paid = t0 - 5 * 60_000L
        assertFalse(
            "同一笔不许再插第二条",
            repo.insertCaptureIfNew(detail(1_200L, t0 + 40_000L, "4500000424202612101358810112", paidAt = paid))
        )

        val list = repo.captures(CaptureStatus.PENDING)
        assertEquals("占位必须被就地升级，而不是并存", 1, list.size)
        val c = list[0]
        assertEquals("单号要落进独立列", "4500000424202612101358810112", c.orderNo)
        assertEquals("要写详情页的全称", "古茗科技集团有限公司", c.merchantFull)
        assertEquals("支付时间要到毫秒级", paid, c.paidAt)
        assertEquals(Capture.TIME_DETAIL, c.paidAtSource)
        assertFalse("升级完就不该再是占位", c.placeholder)
        assertTrue("来源要认得出是读屏", c.fromScreen)
    }

    @Test
    fun `同一单号插两次，数据库唯一索引必须挡住`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(detail(500L, t0, "4500000000000000000001")))
        assertFalse(
            "隔多久都只算一笔",
            repo.insertCaptureIfNew(detail(500L, t0 + 60 * 60_000L, "4500000000000000000001"))
        )
        assertEquals(1, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `唯一索引是数据库层拦的，绕过仓库直接插也插不进去`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(detail(700L, t0, "4500000000000000000002")))

        // 绕过 insertCaptureIfNew，直接往表里塞同一单号——这正是并发双写的样子
        val db = DbHelper(ctx).writableDatabase
        val caught = runCatching {
            db.insertOrThrow(
                "captures",
                null,
                ContentValues().apply {
                    put("id", "cap-manual")
                    put("fingerprint", "com.tencent.mm|order|4500000000000000000002")
                    put("source", "微信支付")
                    put("package_name", "com.tencent.mm")
                    put("amount_cents", 700L)
                    put("merchant", "古茗")
                    put("date", "2026-12-09")
                    put("captured_at", t0 + 1_000L)
                    put("kind", CaptureKind.EXPENSE.name)
                    put("title", "无障碍捕获 · 账单详情")
                    put("status", CaptureStatus.PENDING.name)
                    put("order_no", "4500000000000000000002")
                }
            )
        }.isFailure
        assertTrue("唯一索引必须让第二条插不进去", caught)
    }

    @Test
    fun `同价不同单号的两笔都要留下`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(detail(1_000L, t0, "4500000000000000000011")))
        assertTrue(
            "单号不同就是两笔真实消费，90 秒窗口不许合并",
            repo.insertCaptureIfNew(detail(1_000L, t0 + 30_000L, "4500000000000000000012"))
        )
        assertEquals(2, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `已入账账单的单号会挡住重复捕获`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(detail(1_800L, t0, "4500000000000000000021")))

        // 模拟用户确认入账：账单带上同一个单号
        val period = repo.insertPeriod(
            name = "2026-12",
            startDate = "2026-12-01",
            endDate = "2026-12-31",
            incomeCents = 300_000L,
            floorDailyCents = 2_000L
        )
        repo.insertBill(
            periodId = period.id,
            date = "2026-12-09",
            amountCents = 1_800L,
            categoryId = "c_meal",
            needType = com.xm.expense.domain.NeedType.FLEX,
            pool = com.xm.expense.domain.Pool.DAILY,
            sourceOrderNo = "4500000000000000000021"
        )
        repo.deleteCapture(repo.captures().first().id)

        assertFalse(
            "已经入账的单号不能再被当成新捕获",
            repo.insertCaptureIfNew(detail(1_800L, t0 + 10 * 60_000L, "4500000000000000000021"))
        )
        assertEquals(0, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `详情页读到的秒级时间能单独解析出来`() {
        val nodes = listOf(
            "账单详情",
            "古茗",
            "-12.00",
            "交易成功",
            "支付时间",
            "2026年12月9日 19:25:44",
            "交易单号 4500000424202612101358810112",
            "商户全称 古茗科技集团有限公司"
        )
        val hit = com.xm.expense.domain.ScreenCaptureParser.parse("com.tencent.mm", nodes)
        assertNotNull(hit)
        assertEquals("2026-12-09", hit!!.date)
        assertEquals("19:25:44", hit.time)
        assertEquals("4500000424202612101358810112", hit.orderNo)
        assertTrue(hit.fromDetail)
    }
}
