package com.xm.expense

import com.xm.expense.domain.Account
import com.xm.expense.domain.AccountKind
import com.xm.expense.domain.Bill
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Ledger
import com.xm.expense.domain.PeriodNaming
import com.xm.expense.domain.Repayment
import com.xm.expense.domain.SettleStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 账期自动命名 + 账户欠款。
 *
 * 这两块都是「算错了不会崩、但用户会立刻发现不对」的地方：
 *  · 命名错了，用户认不出哪个账期，直接失去方向感；
 *  · 欠款错了，用户会以为 App 在乱扣钱。
 * 所以全部用真实边界值钉死。
 */
class PeriodNamingTest {

    @Test
    fun `跨月按天数多的月份命名`() {
        // 11-30 到 12-31：11 月只有 1 天，12 月 31 天
        assertEquals("12月账期", PeriodNaming.suggest("2026-11-30", "2026-12-31"))
    }

    @Test
    fun `整月内命名取该月`() {
        assertEquals("12月账期", PeriodNaming.suggest("2026-12-15", "2026-12-31"))
        assertEquals("11月账期", PeriodNaming.suggest("2026-11-25", "2026-11-30"))
    }

    @Test
    fun `单日账期取当天月份`() {
        assertEquals("12月账期", PeriodNaming.suggest("2026-12-06", "2026-12-06"))
    }

    @Test
    fun `平局取结束日所在月份`() {
        // 11-30 与 12-01 各 1 天 → 取结束月 12
        assertEquals("12月账期", PeriodNaming.suggest("2026-11-30", "2026-12-01"))
        // 反向：12-01 与 11-30 不可能出现，验证结束月 = 起始月的情况
        assertEquals("11月账期", PeriodNaming.suggest("2026-11-30", "2026-11-30"))
    }

    @Test
    fun `跨三个月按多数且能处理平局`() {
        // 11 月 10 天、12 月 31 天、1 月 5 天 → 12 月
        assertEquals("12月账期", PeriodNaming.suggest("2026-11-21", "2027-01-05"))
    }

    @Test
    fun `非法日期返回空串而不是崩`() {
        assertEquals("", PeriodNaming.suggest("2026-1-5", "2026-12-31"))
        assertEquals("", PeriodNaming.suggest("2026-02-30", "2026-03-01"))
        assertEquals("", PeriodNaming.suggest("2026-12-31", "2026-11-30"))
        assertEquals("", PeriodNaming.suggest("", ""))
    }

    @Test
    fun `识别自动名不误伤用户自定义名`() {
        assertTrue(PeriodNaming.looksAuto("12月账期"))
        assertTrue(PeriodNaming.looksAuto("2026-11-30 账期"))
        assertTrue(PeriodNaming.looksAuto(""))
        assertFalse(PeriodNaming.looksAuto("十二月吃饭"))
        assertFalse(PeriodNaming.looksAuto("12月账期（含房租）"))
    }
}

class LedgerTest {

    private val huabei = Account("a_huabei", "花呗", AccountKind.LIABILITY)

    private fun bill(
        id: String,
        date: String,
        cents: Long,
        account: String = "a_huabei",
        pending: Boolean = true,
        excluded: Boolean = false
    ) = Bill(
        id = id,
        periodId = "p1",
        date = date,
        amountCents = cents,
        categoryId = "c_shop",
        type = BillType.EXPENSE,
        accountId = account,
        settleStatus = if (pending) SettleStatus.PENDING else SettleStatus.SETTLED,
        excludedFromPeriod = excluded
    )

    @Test
    fun `只统计该账户未结算的支出`() {
        val bills = listOf(
            bill("b1", "2026-12-01", 14900),
            bill("b2", "2026-12-03", 1000),
            bill("b3", "2026-12-04", 2000, pending = false),
            bill("b4", "2026-12-05", 500, account = "a_bank")
        )
        assertEquals(15900L, Ledger.pendingOf(bills, "a_huabei"))
        assertEquals(0L, Ledger.pendingOf(bills, ""))
    }

    @Test
    fun `不计本账期的消费仍然算欠款`() {
        // 报销的是账，欠的钱照样要还——这是最容易算漏的一笔
        val bills = listOf(
            bill("b1", "2026-12-01", 10000),
            bill("b2", "2026-12-02", 5000, excluded = true)
        )
        assertEquals(15000L, Ledger.pendingOf(bills, "a_huabei"))
    }

    @Test
    fun `欠款等于期初加未结算减已还`() {
        val bills = listOf(bill("b1", "2026-12-01", 16583))
        val repayments = listOf(
            Repayment(id = "rp1", periodId = "p1", accountId = "a_huabei", date = "2026-12-20", amountCents = 5000)
        )
        assertEquals(11583L, Ledger.debtOf(huabei, bills, repayments))
    }

    @Test
    fun `多还时欠款为负而不是被抹成零`() {
        val bills = emptyList<Bill>()
        val repayments = listOf(
            Repayment(id = "rp1", periodId = "p1", accountId = "a_huabei", date = "2026-12-20", amountCents = 3000)
        )
        assertEquals(-3000L, Ledger.debtOf(huabei, bills, repayments))
    }

    @Test
    fun `还款只结算还款日之前的未结算消费`() {
        val bills = listOf(
            bill("b1", "2026-12-01", 14900),
            bill("b2", "2026-12-25", 5000) // 晚于还款日
        )
        val settled = Ledger.willSettleOn(bills, "a_huabei", "2026-12-20")
        assertEquals(1, settled.size)
        assertEquals("b1", settled.first().id)
    }

    @Test
    fun `差额文案分三种情况`() {
        assertTrue(Ledger.diffHint(16583, 16583).contains("一致"))
        assertTrue(Ledger.diffHint(16583, 16000).contains("多还"))
        assertTrue(Ledger.diffHint(16000, 16583).contains("少还"))
    }
}
