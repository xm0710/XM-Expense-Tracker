package com.xm.expense

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.data.Repository
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Pool
import com.xm.expense.domain.Tags
import com.xm.expense.ui.AppState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 改账单 / 标签落库 —— 用真 SQLite 跑。
 *
 * 为什么不用纯函数测：这里的风险全在「写得进去、读得出来、重算得对」。
 * 用假的内存仓库测，等于自己写两遍同样的 bug。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BillEditTest {

    private lateinit var ctx: Context
    private lateinit var state: AppState

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        resetDb()
        state = AppState(ctx)
        val err = state.createPeriod(
            name = "12月账期",
            startDate = "2026-12-01",
            endDate = "2026-12-31",
            incomeCents = 200000,
            fixedCents = 0,
            baseCents = 150000,
            dailyCents = 50000
        )
        assertNull("账期应创建成功：$err", err)
    }

    @After
    fun tearDown() {
        resetDb()
    }

    private fun resetDb() {
        val f = Repo::class.java.getDeclaredField("instance")
        f.isAccessible = true
        (f.get(null) as? Repository)?.let { repo ->
            val h = Repository::class.java.getDeclaredField("helper")
            h.isAccessible = true
            (h.get(repo) as DbHelper)?.close()
        }
        f.set(null, null)
        ctx.deleteDatabase(DbHelper.DB_NAME)
    }

    /** 记一笔刚需午饭当样本。 */
    private fun addLunch(cents: Long = 1200L, tags: String = ""): String {
        val err = state.addBill(
            amountCents = cents,
            categoryId = "c_meal",
            needType = NeedType.NEED,
            date = "2026-12-07",
            note = "食堂",
            forceFromBase = false,
            tags = tags
        )
        assertNull(err)
        return state.bills.first { it.amountCents == cents }.id
    }

    // ---------------- 标签 ----------------

    @Test
    fun `标签写入后能原样读回，并已归一化`() {
        val id = addLunch(tags = "请客， 可报销 请客")
        val saved = state.allBills.first { it.id == id }
        assertEquals("请客,可报销", saved.tags)
        // 重新构造一次 AppState，确保是从库里读出来的，不是内存里那口气
        val fresh = AppState(ctx)
        assertEquals("请客,可报销", fresh.allBills.first { it.id == id }.tags)
    }

    @Test
    fun `常用标签按使用次数排序并去重`() {
        addLunch(cents = 1200L, tags = "请客")
        addLunch(cents = 1300L, tags = "请客,囤货")
        addLunch(cents = 1400L, tags = "请客,囤货,临时")
        val common = state.allTags()
        assertEquals("请客用了三次、囤货两次、临时一次", listOf("请客", "囤货", "临时"), common)
        assertEquals("不能把同一个标签列两次", common.size, common.distinct().size)
    }

    // ---------------- 改账单 ----------------

    @Test
    fun `改金额会立刻反映到账期合计与快照`() {
        val id = addLunch(cents = 1200L)
        assertEquals(1200L, state.snapshot!!.base.spent)

        val err = state.updateBill(
            id = id,
            amountCents = 2000L,
            categoryId = "c_meal",
            needType = NeedType.NEED,
            date = "2026-12-07",
            note = "食堂加了一份",
            tags = "加餐"
        )
        assertNull(err)
        assertEquals("改完金额，池子用量必须跟着变", 2000L, state.snapshot!!.base.spent)
        val saved = state.allBills.first { it.id == id }
        assertEquals(2000L, saved.amountCents)
        assertEquals("加餐", saved.tags)
        assertEquals("食堂加了一份", saved.note)
    }

    @Test
    fun `把刚需改成弹性会把钱从基础池挪到弹性池`() {
        val id = addLunch(cents = 3000L)
        assertEquals(3000L, state.snapshot!!.base.spent)
        assertEquals(0L, state.snapshot!!.daily.spent)

        val err = state.updateBill(
            id = id,
            amountCents = 3000L,
            categoryId = "c_dine",
            needType = NeedType.FLEX,
            date = "2026-12-07",
            note = "其实是聚餐",
            tags = ""
        )
        assertNull(err)
        val saved = state.allBills.first { it.id == id }
        assertEquals(Pool.DAILY, saved.pool)
        assertEquals(NeedType.FLEX, saved.needType)
        assertEquals("基础池要退回这笔", 0L, state.snapshot!!.base.spent)
        assertEquals(3000L, state.snapshot!!.daily.spent)
    }

    @Test
    fun `日期移出账期会被拒绝且不写库`() {
        val id = addLunch(cents = 1200L)
        val err = state.updateBill(
            id = id,
            amountCents = 1200L,
            categoryId = "c_meal",
            needType = NeedType.NEED,
            date = "2027-02-01",
            note = "",
            tags = ""
        )
        assertNotNull("跨账期改日期必须被挡住", err)
        assertEquals("2026-12-07", state.allBills.first { it.id == id }.date)
    }

    @Test
    fun `金额不合法会被拒绝`() {
        val id = addLunch(cents = 1200L)
        val err = state.updateBill(
            id = id,
            amountCents = 0L,
            categoryId = "c_meal",
            needType = NeedType.NEED,
            date = "2026-12-07",
            note = "",
            tags = ""
        )
        assertNotNull(err)
        assertEquals(1200L, state.allBills.first { it.id == id }.amountCents)
    }

    @Test
    fun `改小金额不会因为旧值被判成破防`() {
        // 先把弹性池花掉一大半，再改一笔弹性消费：重算时必须先把它自己摘掉
        state.addBill(40000, "c_shop", NeedType.FLEX, "2026-12-02", "", false)
        val id = addLunch(cents = 1200L)
        // 改成弹性且金额翻三倍，仍在弹性池剩余额度内
        val err = state.updateBill(id, 3000L, "c_shop", NeedType.FLEX, "2026-12-07", "", "")
        assertNull(err)
        val saved = state.allBills.first { it.id == id }
        assertFalse("额度够的时候不该被打上破防", saved.isBreach)
    }
}
