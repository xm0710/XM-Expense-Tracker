package com.xm.expense

import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Dates
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import com.xm.expense.domain.Reports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportsTest {

    private fun bill(
        date: String,
        cents: Long,
        categoryId: String = "c_meal",
        type: BillType = BillType.EXPENSE,
        needType: NeedType = NeedType.NEED,
        pool: Pool = Pool.BASE
    ) = Bill(
        id = "b-$date-$cents-$categoryId",
        periodId = "p1",
        date = date,
        amountCents = cents,
        categoryId = categoryId,
        type = type,
        needType = needType,
        pool = pool
    )

    private val sample = listOf(
        bill("2026-12-01", 1000L),
        bill("2026-12-01", 500L, "c_shop", needType = NeedType.FLEX, pool = Pool.DAILY),
        bill("2026-12-15", 2000L, "c_commute"),
        bill("2026-12-20", 30000L, "i_allowance", type = BillType.INCOME),
        bill("2026-11-30", 9999L),
        bill("2027-01-02", 8888L)
    )

    // ---------------- 过滤 ----------------

    @Test
    fun `按月过滤只留该月账单`() {
        val r = Reports.inMonth(sample, "2026-12")
        assertEquals(4, r.size)
        assertTrue(r.all { it.date.startsWith("2026-12") })
    }

    @Test
    fun `按年过滤跨月不跨年`() {
        val r = Reports.inYear(sample, "2026")
        assertEquals(5, r.size)
        assertTrue(r.all { it.date.startsWith("2026") })
    }

    @Test
    fun `按日过滤`() {
        assertEquals(2, Reports.onDate(sample, "2026-12-01").size)
    }

    // ---------------- 合计 ----------------

    @Test
    fun `合计区分收入与支出`() {
        val t = Reports.totals(Reports.inMonth(sample, "2026-12"))
        assertEquals(30000L, t.income)
        assertEquals(3500L, t.expense)
        assertEquals(26500L, t.balance)
    }

    @Test
    fun `空列表合计为零`() {
        val t = Reports.totals(emptyList())
        assertEquals(0L, t.income)
        assertEquals(0L, t.expense)
        assertEquals(0L, t.balance)
    }

    @Test
    fun `结余可以为负`() {
        val t = Reports.totals(listOf(bill("2026-12-01", 5000L)))
        assertEquals(-5000L, t.balance)
    }

    @Test
    fun `退款冲减支出，不能把同一笔钱记两次`() {
        // 花 100 又退 100：净支出必须是 0，收入也不能被退款抬高（退款不是收入）。
        val t = Reports.totals(
            listOf(
                bill("2026-12-01", 10000L),
                bill("2026-12-02", 10000L, type = BillType.REFUND)
            )
        )
        assertEquals(0L, t.expense)
        assertEquals(0L, t.income)
        assertEquals(0L, t.balance)
    }

    @Test
    fun `退款退的是上一期的钱，支出可以为负`() {
        // 只退款没消费：净支出是负数，代表这一期净退回。不许夹成 0，否则余额会多算。
        val t = Reports.totals(listOf(bill("2026-12-02", 8000L, type = BillType.REFUND)))
        assertEquals(-8000L, t.expense)
        assertEquals(8000L, t.balance)
    }

    // ---------------- 序列 ----------------

    @Test
    fun `每日序列补零且长度等于当月天数`() {
        val s = Reports.dailySeries(sample, "2026-12")
        assertEquals(31, s.size)
        // 12-02 没有账单，必须补 0 而不是缺席
        assertEquals(0L, s[1].expense)
        // 12-01 两笔支出合计 1500
        assertEquals(1500L, s[0].expense)
        // 12-20 有收入
        assertEquals(30000L, s[19].income)
    }

    @Test
    fun `闰年二月有 29 天`() {
        assertEquals(29, Reports.dailySeries(emptyList(), "2028-02").size)
        assertEquals(28, Reports.dailySeries(emptyList(), "2026-02").size)
    }

    @Test
    fun `每月序列恒为 12 个点`() {
        val s = Reports.monthlySeries(sample, "2026")
        assertEquals(12, s.size)
        assertEquals("2026-01", s[0].label)
        assertEquals("2026-12", s[11].label)
        assertEquals(3500L, s[11].expense)
        assertEquals(9999L, s[10].expense)
    }

    // ---------------- 分类 ----------------

    @Test
    fun `分类聚合按金额降序且只含指定方向`() {
        val r = Reports.byCategory(Reports.inMonth(sample, "2026-12"), BillType.EXPENSE)
        assertEquals(3, r.size)
        assertEquals("c_commute", r[0].categoryId)
        assertEquals(2000L, r[0].amount)
        assertEquals("c_meal", r[1].categoryId)
        assertEquals(1000L, r[1].amount)
        assertEquals("c_shop", r[2].categoryId)
        assertEquals(500L, r[2].amount)
        // 收入分类不应出现在支出聚合里
        assertTrue(r.none { it.categoryId == "i_allowance" })
    }

    @Test
    fun `分类聚合统计笔数`() {
        val bills = listOf(
            bill("2026-12-01", 100L, "c_meal"),
            bill("2026-12-02", 200L, "c_meal")
        )
        val r = Reports.byCategory(bills, BillType.EXPENSE)
        assertEquals(1, r.size)
        assertEquals(2, r[0].count)
        assertEquals(300L, r[0].amount)
    }

    @Test
    fun `收入分类聚合只算收入`() {
        val r = Reports.byCategory(Reports.inMonth(sample, "2026-12"), BillType.INCOME)
        assertEquals(1, r.size)
        assertEquals("i_allowance", r[0].categoryId)
    }

    // ---------------- 日历 ----------------

    @Test
    fun `日历恒为 42 格`() {
        assertEquals(42, Reports.monthGrid(sample, "2026-12").size)
        assertEquals(42, Reports.monthGrid(sample, "2026-02").size)
    }

    @Test
    fun `日历按周一为首列补齐前置空格`() {
        // 2026-12-01 是周二 → 前面补 1 格
        assertEquals(1, Dates.firstWeekdayOffset("2026-12"))
        val cells = Reports.monthGrid(sample, "2026-12")
        assertFalse(cells[0].inMonth)
        assertTrue(cells[1].inMonth)
        assertEquals(1, cells[1].day)
    }

    @Test
    fun `日历格带当日收支`() {
        val cells = Reports.monthGrid(sample, "2026-12")
        val first = cells.first { it.inMonth && it.day == 1 }
        assertEquals(1500L, first.totals.expense)
        val incomeDay = cells.first { it.inMonth && it.day == 20 }
        assertEquals(30000L, incomeDay.totals.income)
    }

    @Test
    fun `上下月补齐格的金额恒为零`() {
        val cells = Reports.monthGrid(sample, "2026-12")
        cells.filter { !it.inMonth }.forEach {
            assertEquals(0L, it.totals.income)
            assertEquals(0L, it.totals.expense)
        }
    }

    // ---------------- 筛选 ----------------

    @Test
    fun `空筛选等于不筛`() {
        val f = Reports.Filter()
        assertTrue(f.isEmpty)
        assertEquals(0, f.activeCount)
        assertEquals(sample.size, Reports.apply(sample, f).size)
    }

    @Test
    fun `按方向筛选`() {
        val f = Reports.Filter(types = setOf(BillType.INCOME))
        val r = Reports.apply(sample, f)
        assertEquals(1, r.size)
        assertEquals(BillType.INCOME, r[0].type)
    }

    @Test
    fun `按刚需弹性筛选`() {
        val f = Reports.Filter(needTypes = setOf(NeedType.FLEX))
        val r = Reports.apply(sample, f)
        assertEquals(1, r.size)
        assertEquals("c_shop", r[0].categoryId)
    }

    @Test
    fun `按分类筛选`() {
        val f = Reports.Filter(categoryIds = setOf("c_commute"))
        assertEquals(1, Reports.apply(sample, f).size)
    }

    @Test
    fun `多条件是交集不是并集`() {
        // 选了「收入」又选了「弹性」：收入默认 NEED，交集为空
        val f = Reports.Filter(
            types = setOf(BillType.INCOME),
            needTypes = setOf(NeedType.FLEX)
        )
        assertEquals(0, Reports.apply(sample, f).size)
        assertEquals(2, f.activeCount)
    }

    // ---------------- 日期工具 ----------------

    @Test
    fun `年月偏移跨年`() {
        assertEquals("2026-11", Dates.shiftYearMonth("2026-12", -1))
        assertEquals("2027-01", Dates.shiftYearMonth("2026-12", 1))
        assertEquals("2026-01", Dates.shiftYearMonth("2026-12", -11))
    }

    @Test
    fun `月份区间首尾正确`() {
        val (start, end) = Dates.monthRange("2026-12")
        assertEquals("2026-12-01", start)
        assertEquals("2026-12-31", end)
    }

    @Test
    fun `拼日期会把超出当月的天数夹住`() {
        assertEquals("2026-12-05", Dates.dayOf("2026-12", 5))
        assertEquals("2026-12-31", Dates.dayOf("2026-12", 99))
        assertEquals("2026-02-28", Dates.dayOf("2026-02", 30))
    }

    @Test
    fun `从日期取年月与年`() {
        assertEquals("2026-12", Dates.yearMonthOf("2026-12-06"))
        assertEquals("2026", Dates.yearOf("2026-12-06"))
    }

    private fun periodOf(start: String, end: String) = Period(
        id = "p", name = "账期", startDate = start, endDate = end, incomeCents = 0L
    )

    @Test
    fun `账期跨两个月展开成两张月历`() {
        // 用户现场：11-20 ~ 12-19 的账期，日历要能滚着看到 11 月和 12 月
        assertEquals(
            listOf("2026-11", "2026-12"),
            Reports.monthsOfPeriod(periodOf("2026-11-20", "2026-12-19"))
        )
    }

    @Test
    fun `账期在同一月只展开一张月历`() {
        assertEquals(
            listOf("2026-12"),
            Reports.monthsOfPeriod(periodOf("2026-12-01", "2026-12-31"))
        )
    }

    @Test
    fun `账期跨年逐月展开`() {
        assertEquals(
            listOf("2025-12", "2026-01", "2026-02"),
            Reports.monthsOfPeriod(periodOf("2025-12-15", "2026-02-14"))
        )
    }

    @Test
    fun `起止倒挂或空日期不抛异常`() {
        assertEquals(listOf("2026-12"), Reports.monthsOfPeriod(periodOf("2026-12-30", "2026-12-01")))
        // 坏数据走降级：返回空列表而不是抛异常（启动路径零容忍铁律）
        assertTrue(Reports.monthsOfPeriod(periodOf("", "2026-12-01")).isEmpty())
    }
}

class IncomeBillTest {

    private fun period() = Period(
        id = "p1",
        name = "测试账期",
        startDate = "2026-12-01",
        endDate = "2026-12-30",
        incomeCents = 200000L,
        floorDailyCents = 2500L
    )

    private fun expense(cents: Long, date: String = "2026-12-01") = Bill(
        id = "e-$cents-$date", periodId = "p1", date = date, amountCents = cents,
        categoryId = "c_meal", type = BillType.EXPENSE, needType = NeedType.NEED, pool = Pool.BASE
    )

    private fun income(cents: Long, date: String = "2026-12-01") = Bill(
        id = "i-$cents-$date", periodId = "p1", date = date, amountCents = cents,
        categoryId = "i_allowance", type = BillType.INCOME, needType = NeedType.NEED, pool = Pool.BASE
    )

    @Test
    fun `生活费收入与到账对账不重复计入余额`() {
        val snap = FloorBudget.snapshot(
            period(),
            listOf(income(50000L)),
            "2026-12-01",
            protectEnabled = true
        )
        assertEquals(200000L, snap.balanceCents)
        assertEquals(0L, snap.extraIncomeCents)
    }

    @Test
    fun `其他收入会计入余额`() {
        val withoutIncome = FloorBudget.snapshot(
            period(), listOf(expense(3000L)), "2026-12-01", protectEnabled = true
        )
        val withIncome = FloorBudget.snapshot(
            period(),
            listOf(expense(3000L), income(50000L).copy(categoryId = "i_parttime")),
            "2026-12-01",
            protectEnabled = true
        )
        assertEquals(withoutIncome.balanceCents + 50000L, withIncome.balanceCents)
        assertEquals(50000L, withIncome.extraIncomeCents)
    }

    @Test
    fun `收入默认分类标记为收入`() {
        assertTrue(com.xm.expense.domain.DefaultCategories.isIncome("i_allowance"))
        assertFalse(com.xm.expense.domain.DefaultCategories.isIncome("c_meal"))
    }
}

/**
 * v0.9.1：报表/日历的「账期口径」切换。
 * 账期很少对齐自然月，区间逐日序列必须按账期首尾画、缺失日补 0。
 */
class PeriodSeriesTest {

    private fun expense(cents: Long, date: String) = Bill(
        id = "ps-$cents-$date", periodId = "p1", date = date, amountCents = cents,
        categoryId = "c_meal", type = BillType.EXPENSE, needType = NeedType.NEED, pool = Pool.BASE
    )

    @Test
    fun `区间逐日序列按首尾补零`() {
        val bills = listOf(
            expense(500L, "2026-12-01"),
            expense(300L, "2026-12-03")
        )
        val pts = Reports.dailySeries(bills, "2026-11-30", "2026-12-04")
        assertEquals(5, pts.size)
        assertEquals("2026-11-30", pts.first().label)
        assertEquals(0L, pts.first().expense)
        assertEquals(500L, pts[1].expense)
        assertEquals(0L, pts[2].expense)
        assertEquals(300L, pts[3].expense)
        assertEquals(0L, pts.last().expense)
    }

    @Test
    fun `区间含账单日之外的收入也计入`() {
        val bills = listOf(
            expense(500L, "2026-12-01"),
            Bill(
                id = "ps-i1", periodId = "p1", date = "2026-12-02", amountCents = 100000L,
                categoryId = "i_allowance", type = BillType.INCOME,
                needType = NeedType.NEED, pool = Pool.BASE
            )
        )
        val pts = Reports.dailySeries(bills, "2026-12-01", "2026-12-03")
        assertEquals(100000L, pts[1].income)
        assertEquals(500L, pts[0].expense)
    }

    @Test
    fun `起止倒挂返回空列表不抛异常`() {
        val bills = listOf(expense(500L, "2026-12-01"))
        assertTrue(Reports.dailySeries(bills, "2026-12-04", "2026-12-01").isEmpty())
    }

    @Test
    fun `inPeriod按日期归属含首尾`() {
        val p = Period(
            id = "p1", name = "12月", startDate = "2026-12-01", endDate = "2026-12-30",
            incomeCents = 0L, fixedCents = 0L, baseCents = 0L, dailyCents = 0L, floorDailyCents = 0L
        )
        val inside = expense(100L, "2026-12-01")
        val outside = expense(200L, "2026-11-30")
        val scoped = Reports.inPeriod(listOf(inside, outside, expense(300L, "2026-12-30")), p)
        assertEquals(2, scoped.size)
        assertEquals(400L, Reports.totals(scoped).expense)
    }
}
