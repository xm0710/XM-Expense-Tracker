package com.xm.expense

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.xm.expense.data.DbHelper
import com.xm.expense.data.Repo
import com.xm.expense.data.Repository
import com.xm.expense.domain.Bill
import com.xm.expense.domain.NeedType
import com.xm.expense.ui.AppState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 批量修改：字段的「改 / 不改」边界。
 *
 * 最贵的一条：**没勾的字段必须原样保留**——批量操作最怕「我没想改它，它跟着变了」。
 * v0.10 起多池废弃：批量改不再提供「改池」，分类/标签/备注/计入口径照旧。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BulkEditTest {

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

    private fun add(
        cents: Long,
        categoryId: String = "c_shop",
        need: NeedType = NeedType.FLEX,
        note: String = "",
        tags: String = ""
    ): String {
        val err = state.addBill(
            amountCents = cents,
            categoryId = categoryId,
            needType = need,
            date = "2026-12-02",
            note = note,
            tags = tags
        )
        assertNull(err)
        return state.allBills.first { it.amountCents == cents }.id
    }

    @Test
    fun `只勾标签时其他字段一个都不许动`() {
        val id = add(2000L, categoryId = "c_shop", note = "原备注", tags = "旧标签")
        val err = state.bulkUpdate(listOf(id), AppState.BulkEdit(tags = "新标签"))
        assertNull(err)

        val b = state.allBills.first { it.id == id }
        assertEquals("新标签", b.tags)
        assertEquals("分类不该被动", "c_shop", b.categoryId)
        assertEquals("备注不该被动", "原备注", b.note)
        assertEquals("计入口径不该被动", false, b.excludedFromPeriod)
    }

    @Test
    fun `批量改分类只动被选中的`() {
        val a = add(2000L)
        val b = add(3000L)
        val c = add(4000L)
        val err = state.bulkUpdate(listOf(a, b), AppState.BulkEdit(categoryId = "c_fun"))
        assertNull(err)

        assertEquals("c_fun", state.allBills.first { it.id == a }.categoryId)
        assertEquals("c_fun", state.allBills.first { it.id == b }.categoryId)
        assertEquals("没选中的不许动", "c_shop", state.allBills.first { it.id == c }.categoryId)
    }

    @Test
    fun `批量计入口径与排除原因一起落库`() {
        val id = add(2000L)
        val err = state.bulkUpdate(
            listOf(id),
            AppState.BulkEdit(excludedFromPeriod = true, excludeReason = "已报销")
        )
        assertNull(err)
        val after = state.allBills.first { it.id == id }
        assertTrue(after.excludedFromPeriod)
        assertEquals("已报销", after.excludeReason)
    }

    @Test
    fun `标签可以被批量清空`() {
        val id = add(2000L, tags = "请客,囤货")
        val err = state.bulkUpdate(listOf(id), AppState.BulkEdit(tags = ""))
        assertNull(err)
        assertEquals("", state.allBills.first { it.id == id }.tags)
    }

    @Test
    fun `一条字段都没勾时拒绝执行`() {
        val id = add(2000L)
        val err = state.bulkUpdate(listOf(id), AppState.BulkEdit())
        assertEquals("没有选中任何要改的字段", err)
        assertEquals("被拒时不该写库", "c_shop", state.allBills.first { it.id == id }.categoryId)
    }

    @Test
    fun `空选中直接报错而不是静默成功`() {
        val err = state.bulkUpdate(emptyList(), AppState.BulkEdit(tags = "x"))
        assertEquals("先选中要改的账单", err)
    }

    @Test
    fun `不存在的 id 不会把整批卡住`() {
        val id = add(2000L)
        val err = state.bulkUpdate(listOf(id, "b-not-exist"), AppState.BulkEdit(tags = "选中"))
        assertNull("存在的那条要照改，不存在的忽略", err)
        assertEquals("选中", state.allBills.first { it.id == id }.tags)
    }

    @Test
    fun `收入账单也能批量改分类标签备注`() {
        assertNull(
            state.addBill(
                amountCents = 500000L,
                categoryId = "i_allowance",
                needType = NeedType.NEED,
                date = "2026-12-02",
                note = "生活费",
                type = com.xm.expense.domain.BillType.INCOME
            )
        )
        val income: Bill = state.allBills.first { it.categoryId == "i_allowance" }

        val err = state.bulkUpdate(listOf(income.id), AppState.BulkEdit(tags = "家里"))
        assertNull(err)
        assertEquals("家里", state.allBills.first { it.id == income.id }.tags)
    }
}
