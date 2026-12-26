package com.xm.expense

import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Dates
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 吃饭安全底线模型（v0.10）的纯逻辑测试。
 *
 * 核心口径：
 *  - 余额 = 到账 + 到账外收入 − 已计入支出（吃饭不吃饭都在内）；
 *  - 安全底线 = 剩余天数（**含今天**）× 每日吃饭保底；
 *  - 吃饭支出不受限制；非吃饭支出触线 → 风险确认；
 *  - 保护关闭：不校验、不提醒；
 *  - 日期坏掉：降级不抛异常。
 */
class FloorBudgetTest {

    private fun period(
        start: String = "2026-12-01",
        end: String = "2026-12-10",
        income: Long = 100_000L,
        floorDaily: Long = 2_500L
    ) = Period(
        id = "p1", name = "测试账期", startDate = start, endDate = end,
        incomeCents = income, floorDailyCents = floorDaily
    )

    private fun expense(
        cents: Long,
        date: String,
        category: String = "c_shop",
        type: BillType = BillType.EXPENSE,
        imported: Boolean = false,
        excluded: Boolean = false
    ) = Bill(
        id = "b-${date}-${cents}-${category}", periodId = "p1", date = date,
        amountCents = cents, categoryId = category, needType = NeedType.NEED,
        pool = Pool.BASE, type = type, imported = imported, excludedFromPeriod = excluded
    )

    // ---------------- 快照：余额 ----------------

    @Test
    fun `余额 = 到账减去已计入支出，吃饭不吃饭都在内`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(
                expense(3_000L, "2026-12-01", "c_meal"),
                expense(2_000L, "2026-12-02", "c_shop")
            ),
            "2026-12-02",
            protectEnabled = true
        )
        assertEquals(95_000L, snap.balanceCents)
    }

    @Test
    fun `生活费收入与到账对账，不重复计入余额`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(expense(3_000L, "2026-12-01", type = BillType.INCOME, category = "i_allowance")),
            "2026-12-01",
            protectEnabled = true
        )
        // 记的生活费没超过到账：余额仍按到账算，不重复加
        assertEquals(100_000L, snap.balanceCents)
        assertEquals(0L, snap.extraIncomeCents)
    }

    @Test
    fun `其他收入计入余额`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(expense(20_000L, "2026-12-01", type = BillType.INCOME, category = "i_parttime")),
            "2026-12-01",
            protectEnabled = true
        )
        assertEquals(120_000L, snap.balanceCents)
        assertEquals(20_000L, snap.extraIncomeCents)
    }

    @Test
    fun `生活费超过到账的部分也计入余额`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(expense(110_000L, "2026-12-01", type = BillType.INCOME, category = "i_allowance")),
            "2026-12-01",
            protectEnabled = true
        )
        assertEquals(110_000L, snap.balanceCents)
        assertEquals(10_000L, snap.extraIncomeCents)
    }

    @Test
    fun `首页结余为正时余额不能变成负数`() {
        // 到账 1900，收入合计 2346.87（生活费 1900 + 其他 446.87），支出 2178.78
        // 实际结余 168.09 = 余额，不能再按 1900 − 2178.78 算成 −278.78
        // 与线上截图同一组数：到账 1900、支出 2178.78、其他收入 446.87、
        // 手填还要吃 2 天（底线 50）
        val p = period(start = "2026-11-30", end = "2027-01-01", income = 190_000L)
            .copy(floorDaysOverride = 2, floorDaysSetOn = "2026-12-26")
        val bills = listOf(
            expense(190_000L, "2026-11-30", type = BillType.INCOME, category = "i_allowance"),
            expense(44_687L, "2026-12-05", type = BillType.INCOME, category = "i_parttime"),
            expense(217_878L, "2026-12-20", category = "c_shop")
        )
        val snap = FloorBudget.snapshot(p, bills, "2026-12-26", protectEnabled = true)
        assertEquals(16_809L, snap.balanceCents)
        assertEquals(217_878L, snap.spentCents)
        assertEquals(44_687L, snap.extraIncomeCents)
        assertEquals(5_000L, snap.safeFloorCents)
        assertFalse("余额 ¥168.09 高于底线 ¥50，不该报风险", snap.isBelowFloor)
    }

    @Test
    fun `导入或不计入的收入不进余额`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(
                expense(5_000L, "2026-12-01", type = BillType.INCOME, category = "i_parttime", imported = true),
                expense(6_000L, "2026-12-01", type = BillType.INCOME, category = "i_other", excluded = true),
                expense(1_000L, "2026-12-01", type = BillType.INCOME, category = "i_other")
            ),
            "2026-12-01",
            protectEnabled = true
        )
        assertEquals(101_000L, snap.balanceCents)
        assertEquals(1_000L, snap.extraIncomeCents)
    }

    @Test
    fun `导入账单与不计入的都不扣余额`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(
                expense(3_000L, "2026-12-01", imported = true),
                expense(2_000L, "2026-12-01", excluded = true),
                expense(1_000L, "2026-12-01")
            ),
            "2026-12-01",
            protectEnabled = true
        )
        assertEquals(99_000L, snap.balanceCents)
    }

    @Test
    fun `退款冲减支出，余额回升`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(
                expense(5_000L, "2026-12-01"),
                expense(2_000L, "2026-12-02", type = BillType.REFUND)
            ),
            "2026-12-02",
            protectEnabled = true
        )
        assertEquals(97_000L, snap.balanceCents)
    }

    @Test
    fun `未来的支出不提前扣余额`() {
        val p = period(income = 100_000L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(expense(5_000L, "2026-12-05")),
            "2026-12-02",
            protectEnabled = true
        )
        assertEquals(100_000L, snap.balanceCents)
    }

    // ---------------- 快照：安全底线 ----------------

    @Test
    fun `安全底线 = 剩余天数含今天 乘以 保底`() {
        // 12-01 ~ 12-10 共 10 天；今天是 12-03 → 剩余 8 天（含今天）
        val p = period(income = 100_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-03", protectEnabled = true)
        assertEquals(10, snap.totalDays)
        assertEquals(8, snap.daysRemaining)
        assertEquals(20_000L, snap.safeFloorCents)
        assertEquals(80_000L, snap.freeCents)
    }

    @Test
    fun `每过完一天底线自动降一档`() {
        val p = period(floorDaily = 2_500L)
        val d1 = FloorBudget.snapshot(p, emptyList(), "2026-12-01", protectEnabled = true)
        val d2 = FloorBudget.snapshot(p, emptyList(), "2026-12-02", protectEnabled = true)
        assertEquals(25_000L, d1.safeFloorCents)
        assertEquals(22_500L, d2.safeFloorCents)
    }

    @Test
    fun `吃饭浮动不影响底线，吃超直接扣余额`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(
            p,
            listOf(
                expense(8_000L, "2026-12-01", "c_meal"),
                expense(500L, "2026-12-02", "c_meal")
            ),
            "2026-12-02",
            protectEnabled = true
        )
        // 今天 12-02，账期到 12-10：剩余 9 天（含今天）× 2500 = 22500，不因吃多吃少变化
        assertEquals(22_500L, snap.safeFloorCents)
        // 余额扣掉了全部吃饭支出（8500），这就是「吃超直接扣、吃少留缓冲」
        assertEquals(91_500L, snap.balanceCents)
        assertEquals(8_500L, snap.mealSpentCents)
    }

    @Test
    fun `账期过完后底线归零，余额全部可自由支配`() {
        val p = period(end = "2026-12-10")
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-15", protectEnabled = true)
        assertEquals(0, snap.daysRemaining)
        assertEquals(0L, snap.safeFloorCents)
        assertEquals(100_000L, snap.freeCents)
    }

    @Test
    fun `今天早于账期开始时底线按整期算`() {
        val p = period(start = "2026-12-10", end = "2026-12-19")
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-01", protectEnabled = true)
        assertEquals(0, snap.daysElapsed)
        assertEquals(10, snap.daysRemaining)
        assertEquals(25_000L, snap.safeFloorCents)
    }

    // ---------------- 触线判定 ----------------

    @Test
    fun `非吃饭消费触线返回风险`() {
        // 12-01~12-10 共 10 天 → 底线 25000；到账 30000，余额充足但一笔 8000 会压穿
        val p = period(income = 30_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-01", protectEnabled = true)
        val risk = FloorBudget.checkExpense(snap, 8_000L, "c_shop")
        assertNotNull(risk)
        assertEquals(22_000L, risk!!.balanceAfterCents)
        assertEquals(25_000L, risk.safeFloorCents)
        assertEquals(3_000L, risk.shortfallCents)
        assertFalse(risk.alreadyBelow)
    }

    @Test
    fun `不触线的非吃饭消费不弹确认`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-01", protectEnabled = true)
        assertNull(FloorBudget.checkExpense(snap, 5_000L, "c_shop"))
    }

    @Test
    fun `吃饭消费永不触发确认`() {
        val p = period(income = 10_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-01", protectEnabled = true)
        // 余额 100 < 底线 25000，吃饭照吃、不弹确认
        assertNull(FloorBudget.checkExpense(snap, 8_000L, "c_meal"))
    }

    @Test
    fun `保护关闭时不校验底线`() {
        val p = period(income = 10_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-01", protectEnabled = false)
        assertNull(FloorBudget.checkExpense(snap, 9_000L, "c_shop"))
        assertFalse(snap.isBelowFloor)
    }

    @Test
    fun `余额已在底线以下时，后续非吃饭每笔都要确认`() {
        val p = period(income = 20_000L, floorDaily = 2_500L)
        // 先花掉 18000：余额 2000 < 底线 25000
        val snap = FloorBudget.snapshot(
            p,
            listOf(expense(18_000L, "2026-12-01")),
            "2026-12-01",
            protectEnabled = true
        )
        assertTrue(snap.isBelowFloor)
        val risk = FloorBudget.checkExpense(snap, 500L, "c_shop")
        assertNotNull(risk)
        assertTrue(risk!!.alreadyBelow)
    }

    @Test
    fun `金额为零或负不触发确认`() {
        val p = period(income = 10_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-01", protectEnabled = true)
        assertNull(FloorBudget.checkExpense(snap, 0L, "c_shop"))
        assertNull(FloorBudget.checkExpense(snap, -100L, "c_shop"))
    }

    // ---------------- 降级 ----------------

    @Test
    fun `坏日期账期降级不抛异常`() {
        val p = period(start = "2026-1-5", end = "2026-2-4")
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-06", protectEnabled = true)
        assertEquals(0, snap.totalDays)
        assertEquals(0L, snap.safeFloorCents)
        assertEquals(100_000L, snap.balanceCents)
    }

    @Test
    fun `今天不是合法日期时降级`() {
        val p = period()
        val snap = FloorBudget.snapshot(p, emptyList(), "not-a-date", protectEnabled = true)
        assertNotNull(snap)
        assertEquals(0L, snap.safeFloorCents)
    }

    // ---------------- 吃饭分类 ----------------

    @Test
    fun `只有三餐算吃饭，咖啡奶茶不算`() {
        assertTrue(FloorBudget.isMeal("c_meal"))
        assertFalse(FloorBudget.isMeal("c_coffee"))
        assertFalse(FloorBudget.isMeal("c_milktea"))
        assertFalse(FloorBudget.isMeal("c_dine"))
        assertFalse(FloorBudget.isMeal("c_water"))
        assertFalse(FloorBudget.isMeal("c_shop"))
    }

    // ---------------- v0.28：自动保底口径 ----------------

    @Test
    fun `自动保底 = 到账除以账期天数，而不是余额除以剩余天数`() {
        // 用户原话是「按本账期剩余天数计算每日吃饭」。但 保底 = 余额 ÷ 剩余天数
        // 会让 底线 = 剩余天数 × 保底 = 余额，自由支配恒为 0——那不是预算，是「不许花钱」。
        // 所以自动口径定成「到账 ÷ 账期天数」，并在快照里另给 dailyFreeCents。
        val p = period(income = 100_000L, floorDaily = 9_999L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true, autoFloorDaily = true)
        // 1000.00 元 ÷ 10 天 = 100.00 元/天
        assertEquals("自动保底必须盖掉手填值", 10_000L, snap.mealFloorDailyCents)
        // 剩余 7 天（12-04..12-10）：底线 700.00，自由支配 300.00 —— 关键是不能是 0
        assertEquals(7, snap.daysRemaining)
        assertEquals(70_000L, snap.safeFloorCents)
        assertEquals(30_000L, snap.freeCents)
        assertTrue("自由支配必须为正，否则这个功能等于自锁", snap.freeCents > 0L)
    }

    @Test
    fun `关闭自动时仍用手填的保底`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true, autoFloorDaily = false)
        assertEquals(2_500L, snap.mealFloorDailyCents)
        assertEquals(17_500L, snap.safeFloorCents)
    }

    @Test
    fun `每日可花 = 自由支配除以剩余天数`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true)
        // 余额 1000.00，底线 175.00 → 自由 825.00，剩 7 天 → 117.85/天
        assertEquals(82_500L, snap.freeCents)
        assertEquals(11_785L, snap.dailyFreeCents)
    }

    @Test
    fun `账期过完后每日可花就是全部自由支配`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-20", protectEnabled = true)
        assertEquals(0, snap.daysRemaining)
        assertEquals(0L, snap.safeFloorCents)
        assertEquals(snap.freeCents, snap.dailyFreeCents)
    }

    @Test
    fun `自动保底不会因为到账为 0 而算出 0`() {
        val p = period(income = 0L, floorDaily = 2_500L)
        assertEquals("到账为 0 时不能把保底算成 0，否则底线形同不存在", 1L, FloorBudget.autoFloorRate(p, 10))
        assertEquals("天数不可用时退回手填值", 2_500L, FloorBudget.autoFloorRate(p, 0))
    }

    // ---------------- v0.29.4：本期吃饭天数可手动改 ----------------

    @Test
    fun `没设天数时底线按剩余天数算，和以前完全一样`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true)
        assertEquals(7, snap.daysRemaining)
        assertEquals("0 = 自动", 7, snap.floorDays)
        assertFalse(snap.floorDaysManual)
        assertEquals(17_500L, snap.safeFloorCents)
    }

    @Test
    fun `放假回家只在学校吃 3 天，底线按 3 天算`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
            .copy(floorDaysOverride = 3)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true)
        assertEquals(7, snap.daysRemaining)
        assertEquals(3, snap.floorDays)
        assertTrue(snap.floorDaysManual)
        assertEquals("底线 = 3 × 25.00", 7_500L, snap.safeFloorCents)
        // 余额 1000.00 − 底线 75.00 = 925.00，除以 3 天
        assertEquals(92_500L, snap.freeCents)
        assertEquals(30_833L, snap.dailyFreeCents)
    }

    @Test
    fun `手动天数大于剩余天数时按剩余天数封顶，不许把预算凭空做大`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
            .copy(floorDaysOverride = 99)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true)
        assertEquals("封顶到剩余天数", 7, snap.floorDays)
        assertEquals("底线 = 7 × 25.00，和自动一样多", 17_500L, snap.safeFloorCents)
    }

    @Test
    fun `账期过完后手动天数也不生效，底线归零`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
            .copy(floorDaysOverride = 3)
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-20", protectEnabled = true)
        assertEquals(0, snap.daysRemaining)
        assertEquals(0, snap.floorDays)
        assertFalse(snap.floorDaysManual)
        assertEquals(0L, snap.safeFloorCents)
        assertEquals(snap.freeCents, snap.dailyFreeCents)
    }

    // ---------------- v0.31：手填天数每天自动减 1 ----------------

    @Test
    fun `手填天数从设定那天起每天减一，减到 0 为止`() {
        // 用户原话：「首页余额的吃饭保底手填单价应该每天自动减一，吓我一跳，我说怎么天天负债」
        val p = period(income = 100_000L, floorDaily = 2_500L)
            .copy(floorDaysOverride = 3, floorDaysSetOn = "2026-12-04")

        val 当天 = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true)
        assertEquals("设定当天就是填的数", 3, 当天.floorDays)
        assertTrue(当天.floorDaysManual)
        assertEquals(7_500L, 当天.safeFloorCents)

        val 第二天 = FloorBudget.snapshot(p, emptyList(), "2026-12-05", protectEnabled = true)
        assertEquals("第二天自动减 1", 2, 第二天.floorDays)
        assertEquals(5_000L, 第二天.safeFloorCents)

        val 第三天 = FloorBudget.snapshot(p, emptyList(), "2026-12-06", protectEnabled = true)
        assertEquals(1, 第三天.floorDays)
        assertEquals(2_500L, 第三天.safeFloorCents)

        val 第四天 = FloorBudget.snapshot(p, emptyList(), "2026-12-07", protectEnabled = true)
        assertEquals("减到 0 就按 0 天算", 0, 第四天.floorDays)
        assertEquals("底线归零，不再预留饭钱", 0L, 第四天.safeFloorCents)
        assertEquals("余额全部可自由支配", 100_000L, 第四天.freeCents)
        assertTrue("减到 0 仍算手动，不许悄悄跳回剩余天数", 第四天.floorDaysManual)
    }

    @Test
    fun `减到 0 之后不会跳回自动，也不会变负数`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
            .copy(floorDaysOverride = 1, floorDaysSetOn = "2026-12-01")
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-09", protectEnabled = true)
        assertEquals(2, snap.daysRemaining)
        assertEquals("过期很多天也只是 0，不能变负", 0, snap.floorDays)
        assertTrue(snap.floorDaysManual)
        assertEquals(0L, snap.safeFloorCents)
        assertEquals("floorDays = 0 时每日可花 = 全部自由支配", snap.freeCents, snap.dailyFreeCents)
    }

    @Test
    fun `没记设定日的老数据按今天设的算，行为和升级前一致`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
            .copy(floorDaysOverride = 3, floorDaysSetOn = "")
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true)
        assertEquals(3, snap.floorDays)
        assertTrue(snap.floorDaysManual)
        assertEquals(7_500L, snap.safeFloorCents)
    }

    @Test
    fun `设定日比今天还晚（时钟倒退）时按原值算，不减成负数`() {
        val p = period(income = 100_000L, floorDaily = 2_500L)
            .copy(floorDaysOverride = 3, floorDaysSetOn = "2026-12-08")
        val snap = FloorBudget.snapshot(p, emptyList(), "2026-12-04", protectEnabled = true)
        assertEquals(3, snap.floorDays)
    }
}