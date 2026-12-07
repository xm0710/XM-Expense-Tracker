package com.xm.expense

import com.xm.expense.util.Markdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内置 Markdown 渲染。
 *
 * 这里守的是**安全边界**，不是排版好看：公告正文是可以被替换成任意文本的，
 * 一旦渲染器把 `<script>` 或 `javascript:` 当正常内容放过，就等于给自己开了个注入口。
 * 所以每条安全规则都要有一条能被注入的真用例，而不是只测「正常文本能解析」。
 */
class MarkdownTest {

    // ---------------------------------------------------------- 安全边界

    @Test
    fun `剥离 script 标签连同内容`() {
        val out = Markdown.parse("前<script>alert('x')</script>后")
        val text = plain(out)
        assertFalse("script 内容必须消失", text.contains("alert"))
        assertFalse(text.contains("<script"))
        assertTrue(text.contains("前"))
        assertTrue(text.contains("后"))
    }

    @Test
    fun `代码块里的 HTML 原样保留`() {
        // 代码块是用户贴的示例代码，里头有 `<div>` 很正常；输出是纯文本，不会被执行
        val out = Markdown.parse("```\n<div>a</div>\n```")
        val code = out.filterIsInstance<Markdown.MdBlock.Code>().single()
        assertEquals("<div>a</div>", code.body)
    }

    @Test
    fun `剥离内联事件属性`() {
        val out = Markdown.parse("点我 onclick=\"evil()\" 结束")
        val text = plain(out)
        // 没有尖括号时，裸的 onclick= 也要被清掉
        assertFalse(text.contains("onclick"))
        assertTrue(text.contains("点我"))
    }

    @Test
    fun `javascript 伪协议不进链接`() {
        val out = Markdown.parse("[点我](javascript:alert(1))")
        val spans = spansOf(out)
        assertTrue("不能有链接注解", spans.none { it.link != null })
        val text = plain(out)
        assertTrue(text.contains("点我"))
    }

    @Test
    fun `http 链接降级为纯文本`() {
        val out = Markdown.parse("[点我](http://example.com)")
        assertTrue(spansOf(out).none { it.link != null })
    }

    @Test
    fun `data 协议不进链接`() {
        val out = Markdown.parse("[x](data:text/html;base64,PHNjcmlwdD4=)")
        assertTrue(spansOf(out).none { it.link != null })
    }

    @Test
    fun `https 链接保留`() {
        val out = Markdown.parse("看[官网](https://example.com/a?b=1)")
        val link = spansOf(out).firstOrNull { it.link != null }
        assertTrue("https 应该被保留", link != null)
        assertEquals("https://example.com/a?b=1", link?.link)
    }

    @Test
    fun `图片语法不解析成远程加载`() {
        val out = Markdown.parse("![图](https://evil.example/x.png)")
        val spans = spansOf(out)
        assertTrue(spans.none { it.link != null })
        // 原样保留为文本，让用户知道这里本来有张图
        assertTrue(plain(out).contains("!["))
    }

    @Test
    fun `正文里的尖括号不会被误当标签`() {
        val out = Markdown.parse("当 a < b 时成立")
        assertTrue(plain(out).contains("a < b"))
    }

    @Test
    fun `isAllowedLink 只认 https 且要求主机名`() {
        assertTrue(Markdown.isAllowedLink("https://github.com/xm0710"))
        assertFalse(Markdown.isAllowedLink("https://"))      // 无主机
        assertFalse(Markdown.isAllowedLink("https:///path")) // 空主机
        assertFalse(Markdown.isAllowedLink("http://ok.com")) // 非加密
        assertFalse(Markdown.isAllowedLink("ftp://ok.com"))
        assertFalse(Markdown.isAllowedLink("https://a b.com"))
        assertFalse(Markdown.isAllowedLink(""))
    }

    // ---------------------------------------------------------- 块级语法

    @Test
    fun `一二三级标题`() {
        val out = Markdown.parse("# 一级\n## 二级\n### 三级")
        val headings = out.filterIsInstance<Markdown.MdBlock.Heading>()
        assertEquals(3, headings.size)
        assertEquals(1, headings[0].level)
        assertEquals(3, headings[2].level)
        assertEquals("三级", headings[2].spans.joinToString("") { it.text })
    }

    @Test
    fun `分割线三种写法都认`() {
        listOf("---", "***", "___").forEach {
            val out = Markdown.parse("上\n$it\n下")
            assertTrue("$it 应该是分割线", out.any { b -> b is Markdown.MdBlock.Rule })
        }
    }

    @Test
    fun `无序列表与有序列表`() {
        val out = Markdown.parse("- 甲\n- 乙\n1. 一\n2. 二")
        val items = out.filterIsInstance<Markdown.MdBlock.ListItem>()
        assertEquals(4, items.size)
        assertFalse(items[0].ordered)
        assertTrue(items[2].ordered)
        assertEquals(1, items[2].number)
        assertEquals(2, items[3].number)
    }

    @Test
    fun `嵌套列表按缩进算层级`() {
        val out = Markdown.parse("- 顶层\n  - 二层\n    - 三层")
        val items = out.filterIsInstance<Markdown.MdBlock.ListItem>()
        assertEquals(listOf(0, 1, 2), items.map { it.depth })
    }

    @Test
    fun `引用行合并成一段`() {
        val out = Markdown.parse("> 第一行\n> 第二行")
        val quote = out.filterIsInstance<Markdown.MdBlock.Quote>().single()
        val text = quote.spans.joinToString("") { it.text }
        assertTrue(text.contains("第一行"))
        assertTrue(text.contains("第二行"))
    }

    @Test
    fun `连续普通行合并成段落`() {
        val out = Markdown.parse("第一行\n第二行")
        val paras = out.filterIsInstance<Markdown.MdBlock.Paragraph>()
        assertEquals(1, paras.size)
        assertEquals("第一行 第二行", paras[0].spans.joinToString("") { it.text })
    }

    @Test
    fun `空行分段`() {
        val out = Markdown.parse("段一\n\n段二")
        assertEquals(2, out.filterIsInstance<Markdown.MdBlock.Paragraph>().size)
    }

    // ---------------------------------------------------------- 行内语法

    @Test
    fun `粗体与斜体`() {
        val out = Markdown.parse("**很粗** 和 *很斜*")
        val spans = spansOf(out)
        assertTrue(spans.any { it.bold && it.text == "很粗" })
        assertTrue(spans.any { it.italic && it.text == "很斜" })
    }

    @Test
    fun `行内代码不解析内部标记`() {
        val out = Markdown.parse("用 `**不是粗体**` 包起来")
        val code = spansOf(out).firstOrNull { it.code }
        assertEquals("**不是粗体**", code?.text)
        assertFalse(code?.bold ?: true)
    }

    @Test
    fun `未闭合的标记按字面保留且不丢字符`() {
        val out = Markdown.parse("这里有 ** 没闭合")
        val text = plain(out)
        assertEquals("这里有 ** 没闭合", text.trim())
    }

    @Test
    fun `代码块多行内容完整保留`() {
        val src = "```kotlin\nval a = 1\nval b = 2\n```"
        val code = Markdown.parse(src).filterIsInstance<Markdown.MdBlock.Code>().single()
        assertEquals("kotlin", code.lang)
        assertEquals("val a = 1\nval b = 2", code.body)
    }

    @Test
    fun `文件以未闭合代码块结束时内容不丢`() {
        val out = Markdown.parse("```\n没收尾")
        val code = out.filterIsInstance<Markdown.MdBlock.Code>().single()
        assertEquals("没收尾", code.body)
    }

    @Test
    fun `超长输入被截断而不是卡死`() {
        val huge = "字".repeat(300_000)
        val out = Markdown.parse(huge)
        assertTrue(out.isNotEmpty())
        // 截断到上限，渲染出的长度不该翻倍
        assertTrue(plain(out).length <= 200_000)
    }

    // ---------------------------------------------------------------- 工具

    private fun plain(blocks: List<Markdown.MdBlock>): String = spansOf(blocks).joinToString("") { it.text }

    private fun spansOf(blocks: List<Markdown.MdBlock>): List<Markdown.MdSpan> =
        blocks.flatMap { b ->
            when (b) {
                is Markdown.MdBlock.Heading -> b.spans
                is Markdown.MdBlock.Paragraph -> b.spans
                is Markdown.MdBlock.ListItem -> b.spans
                is Markdown.MdBlock.Quote -> b.spans
                is Markdown.MdBlock.Code -> listOf(Markdown.MdSpan(b.body, code = true))
                Markdown.MdBlock.Rule -> emptyList()
            }
        }
}
