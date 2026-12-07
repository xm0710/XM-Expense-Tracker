package com.xm.expense

import com.xm.expense.domain.Bill
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Money
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetTest {

    private fun period(
        base: Long = 30000L,
        flex: Long = 20000L,
        fixed: Long = 50000L,
        income: Long = 100000L,
        floor: Long = 2500L
    ) = Period(
        id = "p1", name = "测试账期",
        startDate = "2026-12-01", endDate = "2026-12-30",
        incomeCents = income, fixedCents = fixed, baseCents = base, dailyCents = flex,
        floorDailyCents = floor
    )

    private fun bill(
        amount: Long,
        pool: Pool = Pool.BASE,
        date: String = "2026-12-01",
        need: NeedType = NeedType.NEED,
        breach: Boolean = false
    ) = Bill(
        id = "b-$amount-$date-$pool", periodId = "p1", date = date,
        amountCents = amount, categoryId = "c_meal",
        needType = need, pool = pool, isBreach = breach
    )

    // ---------------- 拆分校验 ----------------

    @Test
    fun `三池合计不得超过到账`() {
        assertNull(Budget.validateSplit(100000, 50000, 30000, 20000, 0))
        assertNotNull(Budget.validateSplit(100000, 50000, 30000, 30000, 0))
    }

    @Test
    fun `基础池必须大于零`() {
        assertNotNull(Budget.validateSplit(100000, 50000, 0, 20000, 0))
    }

    @Test
    fun `负数与零到账被拒`() {
        assertNotNull(Budget.validateSplit(0, 0, 100, 0, 0))
        assertNotNull(Budget.validateSplit(100000, -1, 100, 0, 0))
    }

    @Test
    fun `未分配余额可以为正`() {
        val p = period()
        assertEquals(0L, p.unallocated)
        val p2 = p.copy(dailyCents = 10000L)
        assertEquals(10000L, p2.unallocated)
        assertTrue(p2.isValid())
    }

    // ---------------- 每日基准与累计应得 ----------------

    @Test
    fun `每日基准向下取整`() {
        // 300 元 / 30 天 = 10 元/天
        assertEquals(1000L, Budget.baseDaily(30000L, 30))
        // 100 元 / 3 天 = 33.33 → 33.33 元 = 3333 分
        assertEquals(3333L, Budget.baseDaily(10000L, 3))
    }

    @Test
    fun `累计应得按比例算最后一天正好等于基础池全额`() {
        // 用 baseDaily * elapsed 会丢余数，最后一天凑不满
        assertEquals(30000L, Budget.cumulativeAllowance(30000L, 30, 30))
        assertEquals(1000L, Budget.cumulativeAllowance(30000L, 30, 1))
        assertEquals(15000L, Budget.cumulativeAllowance(30000L, 30, 15))
    }

    @Test
    fun `累计应得不会超过基础池`() {
        assertEquals(30000L, Budget.cumulativeAllowance(30000L, 30, 99))
    }

    // ---------------- 滚动预算 ----------------

    @Test
    fun `当天没花完可以滚存`() {
        val p = period()
        // 12-05：已过 5 天，应得 5000（50 元），一分没花
        val snap = Budget.snapshot(p, emptyList(), "2026-12-05")
        assertEquals(5, snap.daysElapsed)
        assertEquals(5000L, snap.cumulativeAllowance)
        assertEquals(5000L, snap.todayAvailable)
    }

    @Test
    fun `花掉之前省下的额度不算超支`() {
        val p = period()
        // 前 4 天省了 4000，第 5 天花 8000：累计 8000 vs 应得 5000 → 透支 3000
        val bills = listOf(bill(8000L, date = "2026-12-05"))
        val snap = Budget.snapshot(p, bills, "2026-12-05")
        assertEquals(8000L, snap.cumulativeSpent)
        assertEquals(-3000L, snap.todayAvailable)
    }

    @Test
    fun `滚动预算不允许提前透支未来额度`() {
        val p = period()
        // 第 1 天就花掉 5000（50 元），应得只有 1000
        val snap = Budget.snapshot(p, listOf(bill(5000L, date = "2026-12-01")), "2026-12-01")
        assertEquals(-4000L, snap.todayAvailable)
    }

    @Test
    fun `弹性池消费不影响今日可用`() {
        val p = period()
        val bills = listOf(bill(5000L, pool = Pool.DAILY, need = NeedType.FLEX, date = "2026-12-01"))
        val snap = Budget.snapshot(p, bills, "2026-12-01")
        assertEquals(1000L, snap.todayAvailable)
        assertEquals(15000L, snap.daily.remaining)
    }

    @Test
    fun `未来日期的账单不提前占用额度`() {
        val p = period()
        val bills = listOf(bill(5000L, date = "2026-12-20"))
        val snap = Budget.snapshot(p, bills, "2026-12-01")
        assertEquals(0L, snap.cumulativeSpent)
        assertEquals(1000L, snap.todayAvailable)
    }

    @Test
    fun `账期未开始时各项归零`() {
        val p = period()
        val snap = Budget.snapshot(p, emptyList(), "2026-11-20")
        assertEquals(0, snap.daysElapsed)
        assertEquals(0L, snap.todayAvailable)
    }

    @Test
    fun `剩余日均随余额下降`() {
        val p = period()
        // v0.9 口径：剩余天数 = 总天数 − 已过天数（不含今天）。
        // 12-01 已过 1 天，剩 29 天，基础池 30000 → 30000/29 = 1034/天
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        assertEquals(1034L, snap.remainingDaily)
        assertEquals(29, snap.daysRemaining)
        // 期末前一天：已过 29 天，剩 1 天，剩余日均 = 余额 ÷ 1
        val end = Budget.snapshot(p.copy(baseCents = 30000L), emptyList(), "2026-12-29")
        assertEquals(1, end.daysRemaining)
    }

    // ---------------- 连续超支 ----------------

    @Test
    fun `单日超但累计没超不算连续超支`() {
        val p = period()
        // 12-05 单日花 2000，应得 5000，累计没超
        val snap = Budget.snapshot(p, listOf(bill(2000L, date = "2026-12-05")), "2026-12-05")
        assertEquals(0, Budget.consecutiveOverrunDays(p, listOf(bill(2000L, date = "2026-12-05")), "2026-12-05"))
        assertTrue(snap.todayAvailable > 0)
    }

    @Test
    fun `连续两天累计超支被识别`() {
        val p = period()
        val bills = listOf(
            bill(4000L, date = "2026-12-01"),  // 应得 1000 → 超
            bill(4000L, date = "2026-12-02")   // 应得 2000，累计 8000 → 超
        )
        assertEquals(2, Budget.consecutiveOverrunDays(p, bills, "2026-12-02"))
    }

    @Test
    fun `累计追平后连续计数归零`() {
        val p = period()
        // 第 1 天花 4000（应得 1000，超）；之后不再花。
        // 第 4 天应得 4000，累计 4000 正好追平 → 不再算超支，连续计数归零。
        val bills = listOf(bill(4000L, date = "2026-12-01"))
        assertEquals(3, Budget.consecutiveOverrunDays(p, bills, "2026-12-03"))
        assertEquals(0, Budget.consecutiveOverrunDays(p, bills, "2026-12-05"))
    }

    @Test
    fun `弹性池消费不计入基础池超支`() {
        val p = period()
        val bills = listOf(
            bill(9000L, pool = Pool.DAILY, need = NeedType.FLEX, date = "2026-12-01"),
            bill(9000L, pool = Pool.DAILY, need = NeedType.FLEX, date = "2026-12-02")
        )
        assertEquals(0, Budget.consecutiveOverrunDays(p, bills, "2026-12-02"))
    }

    // ---------------- 默认池 ----------------

    @Test
    fun `刚需默认走基础池弹性默认走弹性池`() {
        assertEquals(Pool.BASE, Budget.defaultPool(NeedType.NEED))
        assertEquals(Pool.DAILY, Budget.defaultPool(NeedType.FLEX))
    }

    @Test
    fun `固定池不参与日均`() {
        val p = period()
        val snap = Budget.snapshot(p, listOf(bill(20000L, pool = Pool.FIXED, date = "2026-12-01")), "2026-12-01")
        // 固定池扣款不影响基础池的今日可用
        assertEquals(1000L, snap.todayAvailable)
        assertEquals(30000L, snap.fixed.remaining)
        assertFalse(snap.fixed.isExhausted)
    }

    @Test
    fun `金额格式用于展示`() {
        assertEquals("¥300.00", Money.formatYuan(30000L))
    }
}
