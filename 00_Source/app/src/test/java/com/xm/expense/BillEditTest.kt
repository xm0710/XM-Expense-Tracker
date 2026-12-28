package com.xm.expense

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.BillImporter
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.data.Repository
import com.xm.expense.domain.BillType
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Tags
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
 * 改账单 / 标签落库 —— 用真 SQLite 跑。
 *
 * 为什么不用纯函数测：这里的风险全在「写得进去、读得出来、余额重算得对」。
 * 用假的内存仓库测，等于自己写两遍同样的 bug。
 *
 * v0.10 起多池废弃：改账单只影响余额（所有支出从同一个余额扣），
 * 不再有池归属与破防重算。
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
            incomeCents = 200000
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
    private fun addLunch(cents: Long = 1200L, tags: String = "", note: String = "食堂"): String {
        val err = state.addBill(
            amountCents = cents,
            categoryId = "c_meal",
            needType = NeedType.NEED,
            date = "2026-12-07",
            note = note,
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
    fun `改金额会立刻反映到余额`() {
        val id = addLunch(cents = 1200L)
        assertEquals(200000L - 1200L, state.snapshot!!.balanceCents)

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
        assertEquals("改完金额，余额必须跟着变", 200000L - 2000L, state.snapshot!!.balanceCents)
        val saved = state.allBills.first { it.id == id }
        assertEquals(2000L, saved.amountCents)
        assertEquals("加餐", saved.tags)
        assertEquals("食堂加了一份", saved.note)
    }

    @Test
    fun `改分类不再改池（多池废弃），只影响流水`() {
        val id = addLunch(cents = 3000L)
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
        assertEquals(NeedType.FLEX, saved.needType)
        assertEquals("余额不变：池已废弃，所有支出从同一个余额扣", 200000L - 3000L, state.snapshot!!.balanceCents)
    }

    @Test
    fun `编辑时切成收入会真正改类型，并清空支出账户与退款关联`() {
        val id = addLunch(cents = 1200L)

        val err = state.updateBill(
            id = id,
            amountCents = 1200L,
            categoryId = "i_other",
            needType = NeedType.NEED,
            date = "2026-12-07",
            note = "报销到账",
            tags = "",
            accountId = "",
            type = BillType.INCOME,
            refundOfBillId = ""
        )

        assertNull(err)
        val saved = state.allBills.first { it.id == id }
        assertEquals(BillType.INCOME, saved.type)
        assertEquals(NeedType.NEED, saved.needType)
        assertEquals("", saved.accountId)
        assertEquals("", saved.refundOfBillId)
    }

    @Test
    fun `编辑时切成退款会保存原账单关联`() {
        val originalId = addLunch(cents = 1200L, note = "原消费")
        val refundId = addLunch(cents = 1200L, note = "退款")

        val err = state.updateBill(
            id = refundId,
            amountCents = 1200L,
            categoryId = "c_other",
            needType = NeedType.FLEX,
            date = "2026-12-07",
            note = "退款",
            tags = "",
            accountId = "",
            type = BillType.REFUND,
            refundOfBillId = originalId
        )

        assertNull(err)
        val saved = state.allBills.first { it.id == refundId }
        assertEquals(BillType.REFUND, saved.type)
        assertEquals(NeedType.FLEX, saved.needType)
        assertEquals(originalId, saved.refundOfBillId)
        assertEquals("", saved.accountId)
    }

    @Test
    fun `保存导入账单后自动移除系统待核对标签`() {
        val id = addLunch(cents = 1200L, tags = Tags.REVIEW)

        val err = state.updateBill(
            id = id,
            amountCents = 1200L,
            categoryId = "c_dine",
            needType = NeedType.FLEX,
            date = "2026-12-07",
            note = "已人工确认分类",
            // UI 初始标签里仍带着系统标签；即使用户没手动点掉，保存也代表已核对。
            tags = "${Tags.REVIEW},聚餐"
        )

        assertNull(err)
        val saved = state.allBills.first { it.id == id }
        assertEquals("聚餐", saved.tags)
        assertTrue(state.billsToVerify().none { it.id == id })
    }

    @Test
    fun `导入预览中已手动定分类的低置信账单不再打待核对标签`() {
        val row = BillImporter.Row(
            date = "2026-12-07",
            time = "",
            amountCents = 1800L,
            type = BillType.EXPENSE,
            categoryId = "c_dine",
            needType = NeedType.FLEX,
            note = "手动确认的神秘商户",
            rawCategory = "餐饮",
            rawSubCategory = "",
            confidence = BillImporter.Confidence.LOW,
            manuallySet = true
        )

        val err = state.importBills(listOf(row), countInBudget = false)

        assertNull(err)
        val saved = state.allBills.first { it.note == "手动确认的神秘商户" }
        assertEquals("", saved.tags)
        assertTrue(state.billsToVerify().none { it.id == saved.id })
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
    fun `删除账单余额回补`() {
        val id = addLunch(cents = 1200L)
        assertEquals(200000L - 1200L, state.snapshot!!.balanceCents)
        state.deleteBill(id)
        assertEquals("删掉后余额要回补", 200000L, state.snapshot!!.balanceCents)
    }
}
