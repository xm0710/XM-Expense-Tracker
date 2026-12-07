package com.xm.expense

import com.xm.expense.domain.Alerts
import com.xm.expense.domain.Bill
import com.xm.expense.domain.Budget
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertsTest {

    private fun period(
        base: Long = 30000L,
        flex: Long = 20000L,
        floor: Long = 2500L
    ) = Period(
        id = "p1", name = "测试账期",
        startDate = "2026-12-01", endDate = "2026-12-30",
        incomeCents = 100000L, fixedCents = 50000L,
        baseCents = base, dailyCents = flex, floorDailyCents = floor
    )

    private fun bill(
        amount: Long,
        pool: Pool = Pool.BASE,
        date: String = "2026-12-01",
        need: NeedType = NeedType.NEED
    ) = Bill(
        id = "b-$amount-$date-$pool", periodId = "p1", date = date,
        amountCents = amount, categoryId = "c_shop", needType = need, pool = pool
    )

    // ---------------- 黄色预警 ----------------

    @Test
    fun `弹性池消耗到七成触发黄色预警`() {
        val p = period()
        // 弹性池 20000，花 14000 = 70%
        val snap = Budget.snapshot(p, listOf(bill(14000L, Pool.DAILY, need = NeedType.FLEX)), "2026-12-01")
        val a = Alerts.yellow(snap)
        assertNotNull(a)
        assertEquals(Alerts.Level.YELLOW, a!!.level)
    }

    @Test
    fun `弹性池消耗不足七成不报警`() {
        val p = period()
        val snap = Budget.snapshot(p, listOf(bill(13000L, Pool.DAILY, need = NeedType.FLEX)), "2026-12-01")
        assertNull(Alerts.yellow(snap))
    }

    @Test
    fun `弹性池花光后措辞升级`() {
        val p = period()
        val snap = Budget.snapshot(p, listOf(bill(20000L, Pool.DAILY, need = NeedType.FLEX)), "2026-12-01")
        val a = Alerts.yellow(snap)!!
        assertTrue(a.title.contains("已用完"))
    }

    @Test
    fun `弹性池为零不报警`() {
        val p = period(flex = 0L)
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        assertNull(Alerts.yellow(snap))
    }

    // ---------------- 橙色预警 ----------------

    @Test
    fun `连续两天累计超支触发橙色预警`() {
        val p = period()
        val bills = listOf(bill(4000L, date = "2026-12-01"), bill(4000L, date = "2026-12-02"))
        val snap = Budget.snapshot(p, bills, "2026-12-02")
        val a = Alerts.orange(snap, 2)
        assertNotNull(a)
        assertEquals(Alerts.Level.ORANGE, a!!.level)
    }

    @Test
    fun `只超一天不触发橙色`() {
        val p = period()
        val snap = Budget.snapshot(p, listOf(bill(4000L, date = "2026-12-01")), "2026-12-01")
        assertNull(Alerts.orange(snap, 1))
    }

    // ---------------- 红色拦截 ----------------

    @Test
    fun `三条件同时成立才红色拦截`() {
        val p = period(base = 3000L, flex = 1000L, floor = 2500L)
        // 基础池只剩 3000，剩余 30 天 → 剩余日均 100 < 保底 2500
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        assertTrue(snap.remainingDaily < p.floorDailyCents)
        val a = Alerts.redIntercept(snap, 5000L, NeedType.FLEX)
        assertNotNull(a)
        assertEquals(Alerts.Level.RED, a!!.level)
    }

    @Test
    fun `弹性池够扣就不拦截`() {
        val p = period(base = 3000L, flex = 10000L, floor = 2500L)
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        assertNull(Alerts.redIntercept(snap, 5000L, NeedType.FLEX))
    }

    @Test
    fun `基础池日均还在保底线以上就不拦截`() {
        val p = period(base = 30000L, flex = 1000L, floor = 2500L)
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        // 剩余日均 1000 低于保底 2500 —— 但这里构造的是够的版本
        val p2 = period(base = 90000L, flex = 1000L, floor = 2500L)
        val snap2 = Budget.snapshot(p2, emptyList(), "2026-12-01")
        assertNull(Alerts.redIntercept(snap2, 5000L, NeedType.FLEX))
        // 保留 snap 以免未使用告警
        assertNotNull(snap)
    }

    @Test
    fun `刚需支出永不红色拦截`() {
        val p = period(base = 3000L, flex = 0L, floor = 2500L)
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        assertNull(Alerts.redIntercept(snap, 5000L, NeedType.NEED))
    }

    @Test
    fun `金额为零不拦截`() {
        val p = period(base = 3000L, flex = 1000L, floor = 2500L)
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        assertNull(Alerts.redIntercept(snap, 0L, NeedType.FLEX))
    }

    // ---------------- 综合评估 ----------------

    @Test
    fun `评估取最高级别`() {
        val p = period(base = 3000L, flex = 1000L, floor = 2500L)
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        val a = Alerts.evaluate(snap, overrunDays = 3, pendingAmountCents = 5000L, pendingNeedType = NeedType.FLEX)
        assertNotNull(a)
        assertEquals(Alerts.Level.RED, a!!.level)
    }

    @Test
    fun `没有待提交支出时只看黄橙`() {
        val p = period(base = 30000L, flex = 20000L, floor = 2500L)
        val snap = Budget.snapshot(p, listOf(bill(14000L, Pool.DAILY, need = NeedType.FLEX)), "2026-12-01")
        val a = Alerts.evaluate(snap, overrunDays = 0)
        assertNotNull(a)
        assertEquals(Alerts.Level.YELLOW, a!!.level)
    }

    // ---------------- 破防判定 ----------------

    @Test
    fun `弹性消费从基础池扣算破防`() {
        val p = period()
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        val b = bill(5000L, Pool.BASE, need = NeedType.FLEX)
        assertTrue(Alerts.isBreach(b, snap, flexRemainingBefore = 20000L))
        assertTrue(Alerts.breachReason(b, 20000L).contains("基础生存池"))
    }

    @Test
    fun `弹性池余额不足仍消费算破防`() {
        val p = period()
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        val b = bill(5000L, Pool.DAILY, need = NeedType.FLEX)
        assertTrue(Alerts.isBreach(b, snap, flexRemainingBefore = 1000L))
    }

    @Test
    fun `弹性池够扣不算破防`() {
        val p = period()
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        val b = bill(5000L, Pool.DAILY, need = NeedType.FLEX)
        assertFalse(Alerts.isBreach(b, snap, flexRemainingBefore = 20000L))
    }

    @Test
    fun `刚需消费永远不算破防`() {
        val p = period()
        val snap = Budget.snapshot(p, emptyList(), "2026-12-01")
        val b = bill(5000L, Pool.BASE, need = NeedType.NEED)
        assertFalse(Alerts.isBreach(b, snap, flexRemainingBefore = 0L))
    }
}
