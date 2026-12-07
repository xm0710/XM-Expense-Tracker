package com.xm.expense

import com.xm.expense.domain.ConfirmCode
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批量修改的「手抄随机数」门槛。
 *
 * 这一层是纯比字符串，所以测的就是两件事：码是不是稳定 6 位、
 * 比对会不会被空格/空串蒙过去。
 */
class ConfirmCodeTest {

    @Test
    fun `生成的码永远是六位数字`() {
        val r = Random(20261207)
        repeat(500) {
            val code = ConfirmCode.generate(r)
            assertEquals(6, code.length)
            assertTrue("必须是纯数字：$code", code.all { it in '0'..'9' })
            assertTrue("不能有前导零：$code", code[0] != '0')
        }
    }

    @Test
    fun `每次生成的码不一样`() {
        // 同一个码连着出现会让人以为界面卡住了；这里只验「不是常量」
        val codes = (1..20).map { ConfirmCode.generate(Random(it)) }.toSet()
        assertTrue("20 次都相同说明生成器坏了", codes.size > 1)
    }

    @Test
    fun `完全一致才通过`() {
        assertTrue(ConfirmCode.matches("428913", "428913"))
    }

    @Test
    fun `空输入一律不通过`() {
        assertFalse(ConfirmCode.matches("", "428913"))
        assertFalse(ConfirmCode.matches("   ", "428913"))
        // 期望值不该为空，但真为空时也不能放行
        assertFalse(ConfirmCode.matches("428913", ""))
    }

    @Test
    fun `少一位或多一位都不通过`() {
        assertFalse(ConfirmCode.matches("42891", "428913"))
        assertFalse(ConfirmCode.matches("4289133", "428913"))
    }

    @Test
    fun `多余空格不算错`() {
        // 有些输入法会在数字间插空格，用户照着抄不该被判错
        assertTrue(ConfirmCode.matches(" 428 913 ", "428913"))
    }

    @Test
    fun `数字对不上就是不通过`() {
        assertFalse(ConfirmCode.matches("428912", "428913"))
        assertFalse(ConfirmCode.matches("123456", "428913"))
    }

    @Test
    fun `格式检查只用于禁用按钮，不放宽安全判定`() {
        assertTrue(ConfirmCode.isWellFormed("428913"))
        assertFalse(ConfirmCode.isWellFormed("42891"))
        assertFalse(ConfirmCode.isWellFormed("abcdef"))
        // 格式对但值不对，仍然不通过
        assertTrue(ConfirmCode.isWellFormed("111111"))
        assertFalse(ConfirmCode.matches("111111", "428913"))
    }
}
