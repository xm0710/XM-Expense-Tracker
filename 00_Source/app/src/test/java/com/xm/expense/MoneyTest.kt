package com.xm.expense

import com.xm.expense.domain.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {

    @Test
    fun `整数与一位小数都能解析`() {
        assertEquals(1200L, Money.parseYuan("12"))
        assertEquals(1250L, Money.parseYuan("12.5"))
        assertEquals(1250L, Money.parseYuan("12.50"))
        assertEquals(0L, Money.parseYuan("0"))
    }

    @Test
    fun `超过两位小数一律拒绝`() {
        // 静默截断会让用户以为记对了，实际少记钱
        assertNull(Money.parseYuan("12.345"))
        assertNull(Money.parseYuan("12.999"))
    }

    @Test
    fun `非法输入不解析`() {
        assertNull(Money.parseYuan(""))
        assertNull(Money.parseYuan("abc"))
        assertNull(Money.parseYuan("-5"))
        assertNull(Money.parseYuan("1.2.3"))
        assertNull(Money.parseYuan("12."))
        assertNull(Money.parseYuan(".5"))
    }

    @Test
    fun `前后空格不影响解析`() {
        assertEquals(1200L, Money.parseYuan("  12  "))
    }

    @Test
    fun `分转元保留两位小数`() {
        assertEquals("12.50", Money.toPlain(1250))
        assertEquals("0.05", Money.toPlain(5))
        assertEquals("100.00", Money.toPlain(10000))
        assertEquals("-3.20", Money.toPlain(-320))
    }

    @Test
    fun `千分位格式`() {
        assertEquals("1,234.50", Money.format(123450))
        assertEquals("999.99", Money.format(99999))
        assertEquals("1,000,000.00", Money.format(100000000))
    }

    @Test
    fun `浮点累加不产生误差`() {
        // 0.1 + 0.2 用 double 是 0.30000000000000004；整数分没有这个问题
        val a = Money.parseYuan("0.1")!!
        val b = Money.parseYuan("0.2")!!
        assertEquals(30L, a + b)
        assertEquals("0.30", Money.toPlain(a + b))
    }

    @Test
    fun `带符号展示`() {
        assertEquals("¥1,234.50", Money.formatYuan(123450))
        assertEquals("-¥3.20", Money.formatYuan(-320))
    }
}
