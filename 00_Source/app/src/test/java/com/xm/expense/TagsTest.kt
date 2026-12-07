package com.xm.expense

import com.xm.expense.domain.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 标签归一化。
 *
 * 这些断言看着琐碎，其实守的是一个具体体验：用户手打「请客, 可报销」、
 * 或者点芯片把「请客」塞进来，屏幕上不能出现三种写法的同一个标签。
 * 归一化一旦漏掉某种分隔符，搜索结果就会莫名其妙少一半。
 */
class TagsTest {

    @Test
    fun `空格逗号顿号井号都能当分隔符`() {
        assertEquals(
            "请客,可报销",
            Tags.normalize("请客, 可报销")
        )
        assertEquals(
            "请客,可报销,囤货",
            Tags.normalize("  请客，可报销、#囤货  ")
        )
        assertEquals(
            "请客,可报销,囤货",
            Tags.normalize("请客,可报销、#囤货")
        )
    }

    @Test
    fun `重复标签只留一个，顺序按第一次出现`() {
        assertEquals(listOf("囤货", "请客"), Tags.list("囤货 请客 囤货  请客"))
        assertEquals(listOf("请客", "囤货"), Tags.list("请客,囤货,请客"))
    }

    @Test
    fun `空输入得到空串，而不是一个空格`() {
        assertEquals("", Tags.normalize(""))
        assertEquals("", Tags.normalize("   ,  、 # "))
        assertTrue(Tags.list("   ").isEmpty())
    }

    @Test
    fun `最多六个标签`() {
        val raw = "a b c d e f g h i"
        assertEquals(6, Tags.list(raw).size)
        assertEquals("a,b,c,d,e,f", Tags.normalize(raw))
    }

    @Test
    fun `单个标签最长十二字`() {
        val long = "一二三四五六七八九十十一十二"
        val one = Tags.list(long).first()
        assertEquals(12, one.length)
    }

    @Test
    fun `展示形态带井号并用空格分开`() {
        assertEquals("#请客 #可报销", Tags.display("请客,可报销"))
        assertEquals("", Tags.display(""))
    }

    @Test
    fun `点一下芯片是切换，不是只会加`() {
        val once = Tags.toggle("", "请客")
        assertEquals("请客", once)
        assertEquals("", Tags.toggle(once, "请客"))
        // 在已有标签上追加，不会把别的标签挤掉
        assertEquals("请客,囤货", Tags.toggle("请客", "囤货"))
    }

    @Test
    fun `芯片点满六个之后不再新增`() {
        val six = "a,b,c,d,e,f"
        assertEquals("a,b,c,d,e,f", Tags.toggle(six, "g"))
        // 但已有的仍然可以取消
        assertEquals("b,c,d,e,f", Tags.toggle(six, "a"))
    }
}
