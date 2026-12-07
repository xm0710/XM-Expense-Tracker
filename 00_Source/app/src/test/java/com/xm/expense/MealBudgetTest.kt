package com.xm.expense

import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.MealBudget
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Period
import com.xm.expense.domain.Pool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 吃饭双档位：只做统计对照，绝不参与拦截。
 *
 * 这组测试盯三件事：
 *  1. 分档边界（低于最低 / 区间内 / 超过吃好）用「折算到今天」比，不是拿整期总额比；
 *  2. 过滤口径必须与三池一致（导入的、不计本账期的、未来的都不算）；
 *  3. 没设吃好档 = 完全退化成旧行为，不能凭空报「吃超了」。
 */
class MealBudgetTest {

    private fun period(
        lowest: Long = 2500L,
        target: Long = 4000L,
        start: String = "2026-12-01",
        end: String = "2026-12-10"
    ) = Period(
        id = "p1", name = "测试账期",
        startDate = start, endDate = end,
        incomeCents = 100000L, fixedCents = 0L, baseCents = 50000L, dailyCents = 20000L,
        floorDailyCents = lowest,
        mealTargetDailyCents = target
    )

    private fun meal(
        amount: Long,
        date: String,
        categoryId: String = "c_meal",
        imported: Boolean = false,
        excluded: Boolean = false,
        type: BillType = BillType.EXPENSE
    ) = Bill(
        id = "b-$amount-$date-$categoryId",
        periodId = "p1", date = date, amountCents = amount,
        categoryId = categoryId, needType = NeedType.NEED,
        pool = Pool.BASE, type = type,
        imported = imported, excludedFromPeriod = excluded
    )

    @Test
    fun `没设吃好档时只报最低档，不判超`() {
        val p = period(target = 0L)
        val bills = listOf(meal(20000L, "2026-12-05"))
        val s = MealBudget.status(p, bills, "2026-12-05")
        assertEquals(MealBudget.Band.DISABLED, s.band)
        assertFalse("未启用双档位就不该说吃超", s.summary.contains("超"))
        assertEquals(20000L, s.spent)
    }

    @Test
    fun `已经花了比最低档还少算吃得太省`() {
        // 最低 25/天，5 天该花 125；实际只花 60 → 低于最低档
        val p = period()
        val bills = listOf(meal(3000L, "2026-12-01"), meal(3000L, "2026-12-02"))
        val s = MealBudget.status(p, bills, "2026-12-05")
        assertEquals(MealBudget.Band.BELOW_LOWEST, s.band)
        assertEquals(6000L, s.spent)
        assertTrue(s.summary.contains("省"))
    }

    @Test
    fun `落在最低档与吃好档之间才算正常`() {
        // 5 天：最低 125，吃好 200；花 150 正好在区间内
        val p = period()
        val bills = listOf(meal(15000L, "2026-12-03"))
        val s = MealBudget.status(p, bills, "2026-12-05")
        assertEquals(MealBudget.Band.WITHIN, s.band)
        assertEquals(5000L, s.targetLeft) // 200 - 150
    }

    @Test
    fun `超过吃好档要报具体超了多少`() {
        // 5 天吃好 200；花 230 → 超 30
        val p = period()
        val bills = listOf(meal(23000L, "2026-12-04"))
        val s = MealBudget.status(p, bills, "2026-12-05")
        assertEquals(MealBudget.Band.ABOVE_TARGET, s.band)
        assertTrue("要能说清超了多少", s.summary.contains("30"))
    }

    @Test
    fun `边界值落在档位线上不判超`() {
        // 正好等于吃好档 = 200，属于区间内，不是超出
        val p = period()
        val bills = listOf(meal(20000L, "2026-12-02"))
        val s = MealBudget.status(p, bills, "2026-12-05")
        assertEquals(MealBudget.Band.WITHIN, s.band)
        assertEquals(0L, s.targetLeft)
    }

    @Test
    fun `只算三餐，聚餐加餐不算吃饭`() {
        val p = period()
        val bills = listOf(
            meal(10000L, "2026-12-02", categoryId = "c_meal"),
            meal(50000L, "2026-12-02", categoryId = "c_dine"),
            meal(30000L, "2026-12-02", categoryId = "c_snack")
        )
        val s = MealBudget.status(p, bills, "2026-12-03")
        assertEquals("一顿聚餐不该把吃饭价拉到离谱", 10000L, s.spent)
    }

    @Test
    fun `导入账单与不计本账期的都不算`() {
        val p = period()
        val bills = listOf(
            meal(10000L, "2026-12-02"),
            meal(90000L, "2026-12-02", imported = true),
            meal(80000L, "2026-12-02", excluded = true)
        )
        val s = MealBudget.status(p, bills, "2026-12-03")
        assertEquals(10000L, s.spent)
    }

    @Test
    fun `未来日期和账期外的账单不算`() {
        val p = period()
        val bills = listOf(
            meal(10000L, "2026-12-02"),
            meal(99999L, "2026-12-08"),   // 今天 12-03，未来的不提前算
            meal(77777L, "2026-11-30"),   // 账期外
            meal(88888L, "2026-12-20")    // 账期外（结束日 12-10）
        )
        val s = MealBudget.status(p, bills, "2026-12-03")
        assertEquals(10000L, s.spent)
    }

    @Test
    fun `收入不算吃饭支出`() {
        val p = period()
        val bills = listOf(meal(10000L, "2026-12-02", type = BillType.INCOME))
        val s = MealBudget.status(p, bills, "2026-12-03")
        assertEquals(0L, s.spent)
    }

    @Test
    fun `日期坏掉时降级不抛异常`() {
        val p = period(start = "2026-12-xx", end = "2026-12-10")
        val s = MealBudget.status(p, listOf(meal(10000L, "2026-12-02")), "2026-12-03")
        assertEquals(0, s.plan.totalDays)
        assertEquals(0L, s.dailyAverage)
    }

    @Test
    fun `账期还没开始时今天可用按零天算`() {
        val p = period(start = "2026-12-20", end = "2026-12-30")
        val s = MealBudget.status(p, emptyList(), "2026-12-01")
        assertEquals(0, s.plan.daysElapsed)
        assertEquals(0L, s.dailyAverage)
        assertFalse("还没开始就不该判超", s.band == MealBudget.Band.ABOVE_TARGET)
    }

    @Test
    fun `吃好档低于最低档要拦住`() {
        // 吃好比吃饱还便宜，一定是填错了
        assertEquals(
            "填反了要报错",
            "吃好档不能低于最低档，否则「吃好」比「吃饱」还便宜",
            MealBudget.validate(3000L, 2000L)
        )
        assertNull(MealBudget.validate(2500L, 4000L))
        assertNull("不设吃好档是合法的", MealBudget.validate(2500L, 0L))
    }

    @Test
    fun `两档总额与浮空间算得对`() {
        val p = period(lowest = 2500L, target = 4000L, start = "2026-12-01", end = "2026-12-10")
        val plan = MealBudget.planOf(p, "2026-12-04")
        assertEquals(10, plan.totalDays)
        assertEquals(4, plan.daysElapsed)
        assertEquals(25000L, plan.lowestTotal)
        assertEquals(40000L, plan.targetTotal)
        assertEquals(15000L, plan.headroomTotal)
        assertEquals(10000L, plan.lowestElapsed)
        assertEquals(16000L, plan.targetElapsed)
    }
}
