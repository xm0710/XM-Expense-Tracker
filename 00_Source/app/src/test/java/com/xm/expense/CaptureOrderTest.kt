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
 *
 * v0.29.1 追加：页面指纹闸（借自钱迹 billMark）——同一页读几遍只算一笔，
 * 但不许吞掉「同价不同单号」的两笔真消费。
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

    // ---------------- v0.29.1：页面指纹闸（借自钱迹 billMark） ----------------

    /** 造一条「读屏来的」捕获，指纹按 PageMark 的口径算。 */
    private fun screen(
        amount: Long,
        at: Long,
        date: String = "2026-12-10",
        time: String = "",
        orderNo: String = "",
        pkg: String = "com.tencent.mm",
        kind: CaptureKind = CaptureKind.EXPENSE,
        merchant: String = "古茗"
    ) = Capture(
        id = "",
        fingerprint = "$pkg|$amount|${kind.name}|$merchant",
        source = "微信支付",
        packageName = pkg,
        amountCents = amount,
        merchant = merchant,
        date = date,
        capturedAt = at,
        kind = kind,
        orderNo = orderNo,
        title = "无障碍捕获 · " + if (time.isBlank()) "支付结果" else "账单详情",
        pageMark = com.xm.expense.domain.PageMark.of(pkg, kind, amount, date, time)
    )

    @Test
    fun `同一页被连发三枪读三遍，只能落一条`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        // 三枪的间隔就是 150 / 500 / 1200ms，页面内容完全一样
        assertTrue("第一枪落库", repo.insertCaptureIfNew(screen(600L, t0)))
        assertFalse("第二枪是同一页", repo.insertCaptureIfNew(screen(600L, t0 + 650L)))
        assertFalse("第三枪还是同一页", repo.insertCaptureIfNew(screen(600L, t0 + 1_850L)))
        assertEquals("待核对里只能有一行", 1, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `退出再切回来重读同一页，两分钟内也判重`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        val 详情 = screen(1_200L, t0, date = "2026-12-09", time = "19:25:44")
        assertTrue(repo.insertCaptureIfNew(详情))
        // 用户退出去看了下别的东西，40 秒后切回来，页面还是那页
        assertFalse(
            "有时刻的指纹窗口是 120 秒",
            repo.insertCaptureIfNew(详情.copy(capturedAt = t0 + 40_000L))
        )
        assertEquals(1, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `退出再切回来重读同一页，窗口期内仍判重`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        val 详情 = screen(1_200L, t0, date = "2026-12-09", time = "19:25:44")
        assertTrue(repo.insertCaptureIfNew(详情))
        // 100 秒后切回来：已超出 90 秒近重复窗口，这里只有指纹闸还认得出是同一页。
        // 商户写成另一个串，模拟读屏两次拿到的标题文案有抖动（指纹因此不同）。
        assertFalse(
            "120 秒内同一页只算一笔，靠的就是指纹闸",
            repo.insertCaptureIfNew(
                详情.copy(capturedAt = t0 + 100_000L, merchant = "古茗科技",
                    fingerprint = "com.tencent.mm|1200|EXPENSE|古茗科技")
            )
        )
        assertEquals(1, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `超过指纹窗口后同一页也不再算同一笔`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(screen(1_200L, t0, date = "2026-12-09", time = "19:25:44")))
        // 125 秒后：指纹窗口（120 秒）与近重复窗口（90 秒）都过期，这才允许第二笔。
        assertTrue(
            "两道窗口都过期就不该再吞",
            repo.insertCaptureIfNew(
                screen(1_200L, t0 + 125_000L, date = "2026-12-09", time = "19:25:44", merchant = "古茗二店")
            )
        )
    }

    @Test
    fun `只有金额的指纹窗口是十秒，之后交棒给近重复`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        val 结果页 = screen(50L, t0) // 结果页读不到时刻，只有金额
        assertTrue(repo.insertCaptureIfNew(结果页))
        // 10 秒内：指纹闸直接判同一页（比任何内容比对都早）
        assertFalse("10 秒内是同一页", repo.insertCaptureIfNew(结果页.copy(capturedAt = t0 + 5_000L)))
        // 15 秒：指纹闸已过期，但 90 秒近重复还在兜——这一层仍是合并，不是漏记
        assertFalse(
            "10 秒后由 90 秒近重复接棒",
            repo.insertCaptureIfNew(
                结果页.copy(capturedAt = t0 + 15_000L, merchant = "另一家店",
                    fingerprint = "com.tencent.mm|50|EXPENSE|另一家店")
            )
        )
        // 95 秒：两层窗口都过期，两笔同价才允许并存
        assertTrue(
            "两层窗口都过期才是两笔",
            repo.insertCaptureIfNew(
                结果页.copy(capturedAt = t0 + 95_000L, merchant = "另一家店",
                    fingerprint = "com.tencent.mm|50|EXPENSE|另一家店")
            )
        )
    }

    @Test
    fun `两个不同单号撞同一指纹，单号赢`() {
        // 钱迹没有单号，只能软判；我们有硬凭据，就不能让页面指纹吞掉真消费。
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(screen(1_000L, t0, date = "2026-12-09", time = "19:25:44", orderNo = "4500000000000000000031")))
        assertTrue(
            "同页面同金额但单号不同 = 两笔",
            repo.insertCaptureIfNew(screen(1_000L, t0 + 1_000L, date = "2026-12-09", time = "19:25:44", orderNo = "4500000000000000000032"))
        )
        assertEquals(2, repo.captures(CaptureStatus.PENDING).size)
    }

    @Test
    fun `老行没单号、新行有单号时按指纹就地补全`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        // 第一枪：详情页渲染好了时间，但单号那行还没出来（异步渲染的真实样子）
        assertTrue(repo.insertCaptureIfNew(screen(1_200L, t0, date = "2026-12-09", time = "19:25:44")))
        // 第二枪：单号出来了，指纹完全一样
        assertFalse(
            "同一页，不许插第二行",
            repo.insertCaptureIfNew(
                screen(1_200L, t0 + 1_200L, date = "2026-12-09", time = "19:25:44", orderNo = "4500000000000000000041")
            )
        )
        val list = repo.captures(CaptureStatus.PENDING)
        assertEquals(1, list.size)
        assertEquals("单号要补进去", "4500000000000000000041", list[0].orderNo)
        assertEquals("指纹也要跟着刷新，后续重读才认得出", "T|", list[0].pageMark.take(2))
    }

    @Test
    fun `指纹闸按包名隔离，但跨来源同价仍按既有口径合并`() {
        val repo = Repo.get(ctx)
        val t0 = 1_766_000_000_000L
        assertTrue(repo.insertCaptureIfNew(screen(300L, t0, pkg = "com.tencent.mm")))
        // 包名进了指纹，所以支付宝这条不会被「微信那一页」的指纹挡住；
        // 但它仍会被 v0.28 就定下的「跨来源 90 秒同价合并」接住——这是既有口径，不是新闸的锅。
        assertFalse(
            "跨来源同价 90 秒内合并（v0.28 口径，v0.29.1 不改）",
            repo.insertCaptureIfNew(screen(300L, t0, pkg = "com.eg.android.AlipayGphone"))
        )
    }
}
