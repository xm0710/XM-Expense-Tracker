package com.xm.expense

import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Budget
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.8 四池模型的专项测试。
 *
 * 拆池是本版风险最高的一刀：旧「弹性快乐池」一拆二，历史数据全落日常档，
 * 退款又用负数冲减。这些口径一旦错，用户看到的就是「钱凭空多/少了一截」，
 * 所以在纯计算层全部钉死。
 */
class PoolV8Test {

    private fun period(
        income: Long = 100000L,
        fixed: Long = 40000L,
        base: Long = 30000L,
        daily: Long = 20000L,
        pleasure: Long = 10000L
    ) = Period(
        id = "p1", name = "测试账期",
        startDate = "2026-12-01", endDate = "2026-12-30",
        incomeCents = income, fixedCents = fixed, baseCents = base,
        dailyCents = daily, pleasureCents = pleasure,
        floorDailyCents = 2500L
    )

    private fun bill(
        amount: Long,
        pool: Pool = Pool.DAILY,
        date: String = "2026-12-05",
        type: BillType = BillType.EXPENSE,
        imported: Boolean = false,
        excluded: Boolean = false
    ) = Bill(
        id = "b-$amount-$pool-$type-$date", periodId = "p1", date = date,
        amountCents = amount, categoryId = "c_snack",
        needType = if (pool == Pool.BASE) NeedType.NEED else NeedType.FLEX,
        pool = pool, type = type, imported = imported, excludedFromPeriod = excluded
    )

    // ---------------- 拆分校验 ----------------

    @Test
    fun `四池合计不得超过到账`() {
        // 40000+30000+20000+10000 = 100000，正好压线，通过
        assertNull(Budget.validateSplit(100000L, 40000L, 30000L, 20000L, 10000L))
        // 享乐池再多 1 分就超
        assertNotNull(Budget.validateSplit(100000L, 40000L, 30000L, 20000L, 10001L))
    }

    @Test
    fun `享乐池允许为空`() {
        // 拆池对老用户是保守默认：不设享乐池也能正常建账期
        assertNull(Budget.validateSplit(100000L, 40000L, 30000L, 30000L, 0L))
    }

    @Test
    fun `池子金额不能为负`() {
        assertNotNull(Budget.validateSplit(100000L, 40000L, 30000L, -1L, 0L))
        assertNotNull(Budget.validateSplit(100000L, 40000L, 30000L, 0L, -1L))
    }

    // ---------------- 退款冲减 ----------------

    @Test
    fun `退款按负数冲减原池`() {
        val p = period()
        val snap = Budget.snapshot(
            p,
            listOf(
                bill(5000L, Pool.DAILY),
                bill(2000L, Pool.DAILY, type = BillType.REFUND)
            ),
            "2026-12-10"
        )
        // 5000 花 + 2000 退 = 净花 3000
        assertEquals(3000L, snap.daily.spent)
        assertEquals(17000L, snap.daily.remaining)
    }

    @Test
    fun `退款退到哪个池由账单自己的池决定`() {
        // 匹配原单的退款，写入时 pool 已归到原消费的池子；
        // 没匹配上的归享乐池。引擎只认账单上的池，不做二次猜测。
        val p = period()
        val snap = Budget.snapshot(
            p,
            listOf(
                bill(6000L, Pool.DAILY),
                bill(3000L, Pool.DAILY, type = BillType.REFUND),
                bill(2000L, Pool.PLEASURE, type = BillType.REFUND)
            ),
            "2026-12-10"
        )
        assertEquals(3000L, snap.daily.spent)
        // 享乐池一分没花过，退款把 spent 推成负数——这是「退多了」的如实信号
        assertEquals(-2000L, snap.pleasure.spent)
        assertEquals(12000L, snap.pleasure.remaining)
    }

    @Test
    fun `退款不会跑到基础池去`() {
        val p = period()
        val snap = Budget.snapshot(
            p,
            listOf(
                bill(4000L, Pool.BASE),
                bill(5000L, Pool.DAILY),
                bill(3000L, Pool.DAILY, type = BillType.REFUND)
            ),
            "2026-12-10"
        )
        // 基础池消费原样保留：退款属于弹性的回血，不该稀释日均红线
        assertEquals(4000L, snap.base.spent)
        assertEquals(2000L, snap.daily.spent)
    }

    @Test
    fun `退款金额超过消费时池子为负但要如实显示`() {
        val p = period()
        val snap = Budget.snapshot(
            p,
            listOf(
                bill(1000L, Pool.DAILY),
                bill(3000L, Pool.DAILY, type = BillType.REFUND)
            ),
            "2026-12-10"
        )
        assertTrue(snap.daily.spent < 0L)
        assertTrue(snap.daily.isOverRefunded)
    }

    @Test
    fun `退款不计入基础池超支连续天数`() {
        val p = period(base = 3000L)
        // 每天花 150，30 天总额 4500 > 3000，正常是天天超支
        val expenses = (1..10).map { bill(150L, Pool.BASE, date = "2026-12-%02d".format(it)) }
        val snap = Budget.snapshot(p, expenses, "2026-12-10")
        assertEquals(10, Budget.consecutiveOverrunDays(p, expenses, "2026-12-10"))
        // 中途退一笔 450（够抵 3 天），连续计数应被打断归零
        val withRefund = expenses + bill(450L, Pool.BASE, date = "2026-12-05", type = BillType.REFUND)
        Budget.snapshot(p, withRefund, "2026-12-10")
        val streak = Budget.consecutiveOverrunDays(p, withRefund, "2026-12-10")
        // 累计口径下算清：日应得 100，日花 150。
        // 12-05 退款 450 后累计 = 150*5-450 = 300 < 应得 500，计数归零；
        // 之后 12-06~09 逐日追平（900 = 应得 900 不算超），12-10 累计 1050 > 1000，
        // 所以到 12-10 结尾的连续超支是 1 天。
        assertEquals(1, streak)
        snap // 快照本身不该抛异常
    }

    // ---------------- 不计入本账期 ----------------

    @Test
    fun `不计入本账期的账单不占任何池`() {
        val p = period()
        val snap = Budget.snapshot(
            p,
            listOf(
                bill(5000L, Pool.DAILY),
                bill(9000L, Pool.DAILY, excluded = true)
            ),
            "2026-12-10"
        )
        assertEquals(5000L, snap.daily.spent)
    }

    @Test
    fun `导入账单与不计入账单都不参与预算`() {
        val p = period()
        val snap = Budget.snapshot(
            p,
            listOf(
                bill(3000L, Pool.DAILY, imported = true),
                bill(4000L, Pool.DAILY, excluded = true),
                bill(2000L, Pool.DAILY)
            ),
            "2026-12-10"
        )
        assertEquals(2000L, snap.daily.spent)
    }

    // ---------------- 享乐池提示（方案 B：只提示不拦） ----------------

    @Test
    fun `日常池还有余额时提示先花前面的`() {
        val p = period()
        val snap = Budget.snapshot(p, listOf(bill(5000L, Pool.DAILY)), "2026-12-10")
        val hint = Budget.pleasureHint(snap)
        assertNotNull(hint)
        assertTrue(hint!!.contains("日常额度还没花完"))
        assertTrue(hint.contains("150.00"))
    }

    @Test
    fun `日常与基础都花光后不再提示`() {
        val p = period(base = 1000L, daily = 1000L)
        val snap = Budget.snapshot(
            p,
            listOf(
                bill(1000L, Pool.BASE),
                bill(1000L, Pool.DAILY)
            ),
            "2026-12-10"
        )
        assertNull(Budget.pleasureHint(snap))
    }

    @Test
    fun `没设享乐池就不提示`() {
        val p = period(pleasure = 0L)
        val snap = Budget.snapshot(p, emptyList(), "2026-12-10")
        assertNull(Budget.pleasureHint(snap))
    }

    // ---------------- 池顺序与展示口径 ----------------

    @Test
    fun `池顺序就是消耗顺序`() {
        assertEquals(
            listOf(Pool.BASE, Pool.DAILY, Pool.PLEASURE, Pool.FIXED),
            Budget.ORDER
        )
    }

    @Test
    fun `旧池名不许再出现在新数据里`() {
        // 引擎按池名聚合，出现 FLEX 就是拆池没拆干净——直接跑一遍快照确认
        val p = period()
        val snap = Budget.snapshot(p, listOf(bill(1000L, Pool.DAILY)), "2026-12-10")
        assertEquals(4, snap.pools.size)
        assertTrue(snap.pools.containsKey(Pool.DAILY))
        assertTrue(snap.pools.containsKey(Pool.PLEASURE))
    }
}
