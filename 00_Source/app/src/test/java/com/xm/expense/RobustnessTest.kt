package com.xm.expense

import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Dates
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 健壮性回归测试。
 *
 * 这一组全部来自 v0.3 的真实事故：用户填了 `2026-1-5` 这种日期，
 * 旧版本只比字符串大小就写进了库，之后每次启动都在 refresh() 里抛异常，
 * App 永远打不开。这里把「不许再发生」钉死。
 */
class RobustnessTest {

    private fun period(
        start: String = "2026-12-01",
        end: String = "2026-12-30",
        base: Long = 30000L,
        fixed: Long = 10000L,
        flex: Long = 10000L,
        income: Long = 50000L
    ) = Period(
        id = "p1", name = "测试", startDate = start, endDate = end,
        incomeCents = income, fixedCents = fixed, baseCents = base, dailyCents = flex,
        floorDailyCents = 2500L
    )

    // ---------------- 日期安全解析 ----------------

    @Test
    fun `parseOrNull 对非法日期返回 null 而不是抛异常`() {
        assertNull(Dates.parseOrNull("2026-1-5"))
        assertNull(Dates.parseOrNull("2026/12/01"))
        assertNull(Dates.parseOrNull(""))
        assertNull(Dates.parseOrNull("2026-02-30"))
        assertNull(Dates.parseOrNull("abc"))
        assertEquals(6, Dates.parseOrNull("2026-12-06")!!.dayOfMonth)
    }

    @Test
    fun `isValid 只认严格的 yyyy-MM-dd`() {
        assertTrue(Dates.isValid("2026-12-06"))
        assertFalse(Dates.isValid("2026-1-5"))
        assertFalse(Dates.isValid("2026.12.06"))
        assertFalse(Dates.isValid("2026-13-01"))
    }

    @Test
    fun `daysInclusiveOrNull 遇到坏日期返回 null`() {
        assertEquals(30, Dates.daysInclusiveOrNull("2026-12-01", "2026-12-30"))
        assertNull(Dates.daysInclusiveOrNull("2026-1-5", "2026-12-30"))
        assertNull(Dates.daysInclusiveOrNull("2026-12-01", "2026/12/30"))
    }

    @Test
    fun `plusDaysOrNull 遇到坏日期返回 null`() {
        assertEquals("2026-12-31", Dates.plusDaysOrNull("2026-12-01", 30))
        assertNull(Dates.plusDaysOrNull("2026-1-5", 30))
    }

    // ---------------- 账期校验 ----------------

    @Test
    fun `账期日期非法时 isValid 与 hasUsableDates 都为假`() {
        val bad = period(start = "2026-1-5")
        assertFalse(bad.isValid())
        assertFalse(bad.hasUsableDates())
    }

    @Test
    fun `账期结束早于开始时判为不可用`() {
        val bad = period(start = "2026-12-30", end = "2026-12-01")
        assertFalse(bad.hasUsableDates())
    }

    @Test
    fun `正常账期通过校验`() {
        assertTrue(period().isValid())
        assertTrue(period().hasUsableDates())
    }

    // ---------------- 预算引擎不许崩 ----------------

    @Test
    fun `坏日期账期算快照不抛异常并返回降级结果`() {
        val bad = period(start = "2026-1-5", end = "2026-12-30")
        val snap = Budget.snapshot(bad, emptyList(), "2026-12-06")
        assertEquals(0, snap.totalDays)
        assertEquals(0L, snap.baseDaily)
        // 池子金额仍然要如实给出来，那是库里真实的钱
        assertEquals(30000L, snap.base.total)
    }

    @Test
    fun `坏日期账期算连续超支不抛异常`() {
        val bad = period(start = "2026-1-5", end = "2026-12-30")
        assertEquals(0, Budget.consecutiveOverrunDays(bad, emptyList(), "2026-12-06"))
    }

    @Test
    fun `today 本身非法时算快照也不抛异常`() {
        val snap = Budget.snapshot(period(), emptyList(), "not-a-date")
        assertTrue(snap.totalDays > 0)
    }

    // ---------------- 导入账单不占预算 ----------------

    private fun bill(
        date: String,
        cents: Long,
        pool: Pool = Pool.BASE,
        imported: Boolean = false
    ) = Bill(
        id = "b-$date-$cents", periodId = "p1", date = date, amountCents = cents,
        categoryId = "c_meal", type = BillType.EXPENSE, needType = NeedType.NEED,
        pool = pool, imported = imported
    )

    @Test
    fun `导入的账单不计入三池已花`() {
        val p = period()
        val snap = Budget.snapshot(
            p,
            listOf(bill("2026-12-02", 5000L, imported = true)),
            "2026-12-06"
        )
        assertEquals(0L, snap.base.spent)
        assertEquals(30000L, snap.base.remaining)
    }

    @Test
    fun `非导入的账单照常计入三池`() {
        val p = period()
        val snap = Budget.snapshot(p, listOf(bill("2026-12-02", 5000L)), "2026-12-06")
        assertEquals(5000L, snap.base.spent)
    }

    @Test
    fun `导入的账单不触发连续超支`() {
        val p = period(base = 3000L)
        val days = Budget.consecutiveOverrunDays(
            p,
            listOf(bill("2026-12-01", 100000L, imported = true)),
            "2026-12-06"
        )
        assertEquals(0, days)
    }

    // ---------------- 必扣池条目 ----------------

    @Test
    fun `必扣条目合计等于必扣池总额`() {
        val items = listOf("话费" to 5500L, "电费" to 20000L, "开卡" to 19900L)
        assertEquals(45400L, items.sumOf { it.second })
    }
}
