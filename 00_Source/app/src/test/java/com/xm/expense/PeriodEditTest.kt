package com.xm.expense

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.BillImporter
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.domain.BillType
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Pool
import com.xm.expense.ui.AppState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v0.9 的 Robolectric 真运行时验证：账期编辑留痕、错期标记、学习闭环、
 * 低置信度待核对、v9 分类种子。
 *
 * 这些都依赖真的 SQLite 与 Repo 单例，纯 JVM 测不了。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PeriodEditTest {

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

    private fun newState(): AppState {
        val s = AppState(ctx)
        s.createPeriod(
            name = "12月账期", startDate = "2026-12-01", endDate = "2026-12-30",
            incomeCents = 100000, fixedCents = 20000, baseCents = 30000, dailyCents = 20000
        )
        return s
    }

    // ---------------- 配置编辑与留痕 ----------------

    @Test
    fun `改配置后逐字段留痕且没改的不写`() {
        val state = newState()
        val p = state.period!!
        val err = state.updatePeriodConfig(
            periodId = p.id,
            name = p.name,
            startDate = p.startDate,
            endDate = p.endDate,
            incomeCents = 120000,       // 改了
            fixedCents = p.fixedCents,  // 没改
            baseCents = p.baseCents,    // 没改
            dailyCents = 25000,         // 改了
            pleasureCents = p.pleasureCents,
            floorDailyCents = p.floorDailyCents,
            mealTargetDailyCents = p.mealTargetDailyCents,
            warnFlexRatio = p.warnFlexRatio,
            orangeStreakDays = p.orangeStreakDays
        )
        assertNull(err)
        val log = state.periodConfigLog(p.id)
        // 账期名也会记一条（值相同会被跳过），所以只有 到账总额 + 日常弹性池 两条
        assertEquals(2, log.size)
        val fields = log.map { it.field }
        assertTrue(fields.contains("到账总额"))
        assertTrue(fields.contains("日常弹性池"))
        assertTrue(!fields.contains("基础生存池"))
        // 留痕内容是改前 → 改后（金额带千分位与货币符，给人看的）
        val incomeEntry = log.first { it.field == "到账总额" }
        assertEquals("¥1,000.00", incomeEntry.oldValue)
        assertEquals("¥1,200.00", incomeEntry.newValue)
        // 配置真的改了
        assertEquals(120000L, state.period!!.incomeCents)
        assertEquals(25000L, state.period!!.dailyCents)
    }

    @Test
    fun `非法输入被拒绝且不留痕`() {
        val state = newState()
        val p = state.period!!
        val err = state.updatePeriodConfig(
            periodId = p.id, name = p.name,
            startDate = "2026-2-1",     // 非 STRICT 格式
            endDate = p.endDate,
            incomeCents = p.incomeCents, fixedCents = p.fixedCents,
            baseCents = p.baseCents, dailyCents = p.dailyCents,
            pleasureCents = p.pleasureCents,
            floorDailyCents = p.floorDailyCents,
            mealTargetDailyCents = p.mealTargetDailyCents,
            warnFlexRatio = p.warnFlexRatio, orangeStreakDays = p.orangeStreakDays
        )
        assertNotNull(err)
        assertTrue(state.periodConfigLog(p.id).isEmpty())
    }

    @Test
    fun `四池超到账被拒绝`() {
        val state = newState()
        val p = state.period!!
        assertNotNull(
            state.updatePeriodConfig(
                periodId = p.id, name = p.name,
                startDate = p.startDate, endDate = p.endDate,
                incomeCents = 100000, fixedCents = 20000, baseCents = 30000,
                dailyCents = 60000, pleasureCents = 20000,
                floorDailyCents = p.floorDailyCents,
                mealTargetDailyCents = p.mealTargetDailyCents,
                warnFlexRatio = p.warnFlexRatio, orangeStreakDays = p.orangeStreakDays
            )
        )
    }

    @Test
    fun `日期改小后范围外的账单标错期，改回后取消`() {
        val state = newState()
        state.addBill(
            amountCents = 5000, categoryId = "c_meal", needType = NeedType.NEED,
            date = "2026-12-25", note = "聚餐", forceFromBase = false
        )
        val p = state.period!!
        assertNull(
            state.updatePeriodConfig(
                periodId = p.id, name = p.name,
                startDate = p.startDate, endDate = "2026-12-20",  // 12-25 掉出去了
                incomeCents = p.incomeCents, fixedCents = p.fixedCents,
                baseCents = p.baseCents, dailyCents = p.dailyCents,
                pleasureCents = p.pleasureCents,
                floorDailyCents = p.floorDailyCents,
                mealTargetDailyCents = p.mealTargetDailyCents,
                warnFlexRatio = p.warnFlexRatio, orangeStreakDays = p.orangeStreakDays
            )
        )
        assertTrue(state.bills.first().periodMismatch)
        // 改回来：错期标记取消，账单不丢
        assertNull(
            state.updatePeriodConfig(
                periodId = p.id, name = p.name,
                startDate = p.startDate, endDate = "2026-12-30",
                incomeCents = p.incomeCents, fixedCents = p.fixedCents,
                baseCents = p.baseCents, dailyCents = p.dailyCents,
                pleasureCents = p.pleasureCents,
                floorDailyCents = p.floorDailyCents,
                mealTargetDailyCents = p.mealTargetDailyCents,
                warnFlexRatio = p.warnFlexRatio, orangeStreakDays = p.orangeStreakDays
            )
        )
        assertTrue(!state.bills.first().periodMismatch)
        assertEquals(1, state.bills.size)
    }

    // ---------------- 学习闭环 ----------------

    @Test
    fun `教过的商户下次自动预选`() {
        val state = newState()
        state.learnRule("遇见小面", "c_meal")
        assertEquals("c_meal", state.suggestCategory("遇见小面 又来了一次"))
        // 没教过的返回 null，不瞎猜
        assertNull(state.suggestCategory("完全陌生的商户"))
    }

    @Test
    fun `导入时学习规则覆盖静态映射`() {
        val state = newState()
        state.learnRule("遇见小面", "c_meal")
        val row = BillImporter.Row(
            date = "2026-12-10", time = "2026-12-10 12:00:00",
            amountCents = 8000, type = BillType.EXPENSE,
            categoryId = "c_other", needType = NeedType.FLEX,
            note = "遇见小面 · 会员储值",
            rawCategory = "餐饮美食", rawSubCategory = "会员储值",
            confidence = BillImporter.Confidence.LOW
        )
        assertNull(state.importBills(listOf(row), countInBudget = false))
        val b = state.bills.first()
        // 学习规则命中：分类被纠正，且不再进待核对队列
        assertEquals("c_meal", b.categoryId)
        assertEquals(0, state.billsToVerify().size)
    }

    @Test
    fun `低置信度账单进待核对队列`() {
        val state = newState()
        val low = BillImporter.Row(
            date = "2026-12-10", time = "2026-12-10 12:00:00",
            amountCents = 1200, type = BillType.EXPENSE,
            categoryId = "c_other", needType = NeedType.FLEX,
            note = "神秘商户 · 奇怪的东西",
            rawCategory = "其他", rawSubCategory = "",
            confidence = BillImporter.Confidence.LOW
        )
        val high = low.copy(
            note = "麦当劳 · 巨无霸", categoryId = "c_meal", needType = NeedType.NEED,
            confidence = BillImporter.Confidence.HIGH
        )
        assertNull(state.importBills(listOf(low, high), countInBudget = false))
        // 只有低置信度那笔进队列
        assertEquals(1, state.billsToVerify().size)
        assertEquals("神秘商户 · 奇怪的东西", state.billsToVerify().first().note)
        assertTrue(state.billsToVerify().first().tags.contains("待核对"))
    }

    @Test
    fun `导入电信充值落固定必扣池`() {
        // v0.9.1 拍板：电费/水费/燃气/话费/电信充值是每月固定要扣的钱，
        // 静态映射给的 Pool.FIXED 要一路带到入库，不能被 NEED→基础 的推导盖掉。
        val state = newState()
        val row = BillImporter.Row(
            date = "2026-12-10", time = "2026-12-10 12:00:00",
            amountCents = 2595, type = BillType.EXPENSE,
            categoryId = "c_daily", needType = NeedType.NEED,
            note = "中国电信 · 话费充值", rawCategory = "充值缴费", rawSubCategory = "电信",
            confidence = BillImporter.Confidence.HIGH,
            pool = Pool.FIXED
        )
        assertNull(state.importBills(listOf(row), countInBudget = false))
        assertEquals(Pool.FIXED, state.bills.first().pool)
    }

    // ---------------- v9 分类种子 ----------------

    @Test
    fun `全新安装含饮品四分类`() {
        val state = AppState(ctx)
        val ids = state.categories.map { it.id }
        listOf("c_coffee", "c_milktea", "c_drink", "c_water").forEach {
            assertTrue("缺分类 $it", ids.contains(it))
        }
    }
}
