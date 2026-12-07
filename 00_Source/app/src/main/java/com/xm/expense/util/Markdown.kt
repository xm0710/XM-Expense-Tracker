package com.xm.expense.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 内置 Markdown：本地渲染公告、帮助、长文。
 *
 * 为什么自己写而不是拉一个库：
 *  1. App 承诺纯离线、零联网，渲染器是攻击面——自己写的解析器只处理白名单语法，
 *     不存在「某个库解析出 `<img src=...>` 偷偷发请求」这种可能；
 *  2. 需要的语法就那十来种，库的体积比实现大得多；
 *  3. 想用 `AnnotatedString`（而不是 WebView）渲染，市面的库大多输出 HTML/Spannable。
 *
 * 安全边界（文档 3.3 硬要求）：
 *  - **剥离 HTML 标签**，`<script>` / `<style>` 连内容一起丢弃；
 *  - **不解析内联事件**（`onclick=` 之类根本进不来，因为标签整段被删）；
 *  - **链接只认 `https://`**，`javascript:` / `http:` / `data:` 一律降级成纯文本；
 *  - 不加载任何远程图片（`![]()` 语法不解，原文按纯文本显示）。
 *
 * 分两层：`parse()` 是纯数据（可在纯 JVM 单测里断言），`toAnnotated()` 才碰 Compose。
 */
object Markdown {

    /** 行内样式片段。 */
    data class MdSpan(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val code: Boolean = false,
        /** 非空表示这是一段链接，值一定是 https 开头的合法地址。 */
        val link: String? = null
    )

    /** 块级元素。 */
    sealed interface MdBlock {
        data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock
        data class Paragraph(val spans: List<MdSpan>) : MdBlock
        /** 列表项：`depth` 从 0 开始，`number` 仅有序列表有意义。 */
        data class ListItem(
            val ordered: Boolean,
            val number: Int,
            val depth: Int,
            val spans: List<MdSpan>
        ) : MdBlock

        data class Quote(val spans: List<MdSpan>) : MdBlock
        data class Code(val lang: String, val body: String) : MdBlock
        data object Rule : MdBlock
    }

    /** 单篇解析上限：防止一份异常大的 md 把主线程拖死。 */
    private const val MAX_INPUT_CHARS = 200_000

    /** 单行解析上限，超长行（压缩过的 md）直接按纯文本处理。 */
    private const val MAX_INLINE_DEPTH = 6

    // ---------------------------------------------------------------- 解析

    fun parse(raw: String): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        val paragraph = mutableListOf<String>()
        val quote = mutableListOf<String>()

        var inCode = false
        var codeLang = ""
        val codeBody = StringBuilder()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks += MdBlock.Paragraph(parseInline(paragraph.joinToString(" ")))
                paragraph.clear()
            }
        }

        fun flushQuote() {
            if (quote.isNotEmpty()) {
                blocks += MdBlock.Quote(parseInline(quote.joinToString(" ")))
                quote.clear()
            }
        }

        fun flushAll() {
            flushParagraph()
            flushQuote()
        }

        for (rawLine in raw.take(MAX_INPUT_CHARS).split('\n')) {
            // 代码围栏：内部原样保留，不解析标记、也不做 HTML 清洗
            //（用户贴的示例代码里出现 `<div>` 是正常的，删掉才是错的；
            //  这里输出的是纯文本 AnnotatedString，任何标签都不会被执行）
            if (rawLine.trimStart().startsWith("```")) {
                if (inCode) {
                    blocks += MdBlock.Code(codeLang, codeBody.toString().trimEnd('\n'))
                    codeBody.setLength(0)
                    codeLang = ""
                    inCode = false
                } else {
                    flushAll()
                    codeLang = rawLine.trim().removePrefix("```").trim()
                    inCode = true
                }
                continue
            }
            if (inCode) {
                codeBody.append(rawLine).append('\n')
                continue
            }

            // 正文才清洗：剥离 HTML 标签与内联事件
            val line = sanitize(rawLine)

            if (line.isBlank()) {
                flushAll()
                continue
            }

            // 分割线：三个及以上同样的符号，允许中间夹空格
            if (RULE.matches(line.trim())) {
                flushAll()
                blocks += MdBlock.Rule
                continue
            }

            val heading = HEADING.find(line)
            if (heading != null) {
                flushAll()
                val level = heading.groupValues[1].length.coerceIn(1, 6)
                val text = heading.groupValues[2].trim()
                blocks += MdBlock.Heading(level, parseInline(text))
                continue
            }

            val bullet = BULLET.find(line)
            if (bullet != null) {
                flushAll()
                val indent = bullet.groupValues[1].replace("\t", "  ").length
                val marker = bullet.groupValues[2]
                val ordered = marker.first().isDigit()
                val number = if (ordered) marker.dropLast(1).toIntOrNull() ?: 1 else 0
                val text = line.substring(bullet.range.last + 1)
                blocks += MdBlock.ListItem(
                    ordered = ordered,
                    number = number,
                    depth = (indent / 2).coerceIn(0, 4),
                    spans = parseInline(text)
                )
                continue
            }

            if (line.trimStart().startsWith(">")) {
                flushParagraph()
                quote += line.trimStart().removePrefix(">").trim()
                continue
            }

            flushQuote()
            paragraph += line.trim()
        }

        // 文件在代码块里结束时，别把内容丢掉
        if (inCode && codeBody.isNotEmpty()) {
            blocks += MdBlock.Code(codeLang, codeBody.toString().trimEnd('\n'))
        }
        flushAll()
        return blocks
    }

    /**
     * 剥离 HTML 与脚本。**按行调用**（代码围栏内的行不经过这里）。
     *
     * 只删「看起来像标签」的片段（`<` 后紧跟字母、`/`、`!`、`?`），
     * 这样正文里的 `a < b` 不会被误伤。
     *
     * 跨行 `<script>` 的孤行开标签同样会被下面的标签正则删掉；残留的脚本文本
     * 只会被当成普通文字显示，因为渲染目标是 `AnnotatedString`，从不执行任何 HTML。
     */
    fun sanitize(text: String): String {
        var s = text
        s = Regex("""<script\b[^>]*>[\s\S]*?</script\s*>""", RegexOption.IGNORE_CASE).replace(s, "")
        s = Regex("""<style\b[^>]*>[\s\S]*?</style\s*>""", RegexOption.IGNORE_CASE).replace(s, "")
        s = Regex("""<[a-zA-Z/!?][^>]*>""").replace(s, "")
        // 标签被删后可能留下裸的事件属性残渣（如标签被截断的情况），一并清掉
        s = Regex("""\bon[a-z]+\s*=\s*("[^"]*"|'[^']*'|\S+)""", RegexOption.IGNORE_CASE).replace(s, "")
        return s
    }

    /** 链接白名单：只有 https 会被渲染成可点文本，其余原样当纯文本。 */
    fun isAllowedLink(url: String): Boolean {
        val u = url.trim()
        if (!u.startsWith("https://", ignoreCase = true)) return false
        if (u.any { it.isWhitespace() }) return false
        // 空主机名（https:///x）不算合法
        val host = u.substringAfter("://", "")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        return host.isNotBlank() && host.length <= 253
    }

    /**
     * 行内解析。
     *
     * 递归切分：命中标记就把「标记前的普通文本」「标记内的内容（带样式再解析）」「标记后」三段拼起来。
     * 这样天然支持 `**粗体里的 `代码`**` 这类嵌套，且不会因为漏了闭合标记而死循环。
     */
    fun parseInline(src: String, depth: Int = 0): List<MdSpan> {
        if (src.isEmpty()) return emptyList()
        if (depth >= MAX_INLINE_DEPTH) return listOf(MdSpan(src))

        val out = mutableListOf<MdSpan>()
        var i = 0
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                out += MdSpan(plain.toString())
                plain.clear()
            }
        }

        while (i < src.length) {
            val c = src[i]

            // 行内代码：内容不解析，原样保留
            if (c == '`') {
                val close = src.indexOf('`', i + 1)
                if (close > i + 1) {
                    flushPlain()
                    out += MdSpan(src.substring(i + 1, close), code = true)
                    i = close + 1
                    continue
                }
            }

            // 图片语法 ![](url)：不加载远程图片，整段按纯文本保留
            if (c == '!' && i + 1 < src.length && src[i + 1] == '[') {
                val closeBracket = src.indexOf(']', i + 2)
                if (closeBracket > 0 && closeBracket + 1 < src.length && src[closeBracket + 1] == '(') {
                    val closeParen = src.indexOf(')', closeBracket + 2)
                    if (closeParen > 0) {
                        plain.append(src.substring(i, closeParen + 1))
                        i = closeParen + 1
                        continue
                    }
                }
            }

            // 链接 [text](url)
            if (c == '[') {
                val closeBracket = src.indexOf(']', i + 1)
                if (closeBracket > i && closeBracket + 1 < src.length && src[closeBracket + 1] == '(') {
                    val closeParen = src.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket) {
                        val label = src.substring(i + 1, closeBracket)
                        val url = src.substring(closeBracket + 2, closeParen).trim()
                        flushPlain()
                        if (isAllowedLink(url)) {
                            out += MdSpan(label, link = url)
                        } else {
                            // 非法协议不进链接：显示「文字（url）」，让用户看见它是什么而不是藏起来
                            out += MdSpan(label)
                            if (url.isNotEmpty()) out += MdSpan("($url)")
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }

            // 粗体 **x** / 斜体 *x*
            if (c == '*') {
                val isBold = i + 1 < src.length && src[i + 1] == '*'
                val markerLen = if (isBold) 2 else 1
                val closeIdx = if (isBold) src.indexOf("**", i + 2) else src.indexOf('*', i + 1)
                if (closeIdx > i + markerLen) {
                    val inner = src.substring(i + markerLen, closeIdx)
                    flushPlain()
                    val children = parseInline(inner, depth + 1)
                    if (children.isEmpty()) {
                        out += MdSpan(inner, bold = isBold, italic = !isBold)
                    } else {
                        children.forEach {
                            out += it.copy(
                                bold = it.bold || isBold,
                                italic = it.italic || !isBold
                            )
                        }
                    }
                    i = closeIdx + markerLen
                    continue
                }
            }

            plain.append(c)
            i++
        }
        flushPlain()
        return out
    }

    // ------------------------------------------------------------ 渲染

    /**
     * 渲染成 `AnnotatedString`。
     *
     * 只接管「样式」，不接管颜色与字号：颜色由调用方按主题给，字号走 `TextStyle`，
     * 这样系统字号缩放和深色模式都不会出现「黑底黑字」。
     */
    fun toAnnotated(blocks: List<MdBlock>, linkColor: Color? = null): AnnotatedString =
        buildAnnotatedString {
            blocks.forEachIndexed { index, block ->
                when (block) {
                    is MdBlock.Heading -> {
                        if (index > 0) append('\n')
                        val sizeSp = when (block.level) {
                            1 -> 26f
                            2 -> 22f
                            3 -> 19f
                            else -> 17f
                        }
                        pushStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Bold,
                                fontSize = sizeSp.sp
                            )
                        )
                        appendSpans(block.spans, linkColor)
                        pop()
                        append('\n')
                    }

                    is MdBlock.Paragraph -> {
                        appendSpans(block.spans, linkColor)
                        append('\n')
                    }

                    is MdBlock.ListItem -> {
                        if (index == 0 || blocks.getOrNull(index - 1) !is MdBlock.ListItem) append('\n')
                        // 缩进用全角空格：不依赖字体里有没有 em space，中文排版也不会塌
                        repeat(block.depth) { append("　") }
                        append(if (block.ordered) "${block.number}. " else "· ")
                        appendSpans(block.spans, linkColor)
                        append('\n')
                    }

                    is MdBlock.Quote -> {
                        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                        append("│ ")
                        appendSpans(block.spans, linkColor)
                        pop()
                        append('\n')
                    }

                    is MdBlock.Code -> {
                        append('\n')
                        pushStyle(SpanStyle(fontFamily = FontFamily.Monospace))
                        append(block.body)
                        pop()
                        append('\n')
                    }

                    MdBlock.Rule -> {
                        append("\n────────\n")
                    }
                }
            }
        }

    private fun AnnotatedString.Builder.appendSpans(spans: List<MdSpan>, linkColor: Color?) {
        spans.forEach { s ->
            val hasStyle = s.bold || s.italic || s.code || (s.link != null && linkColor != null)
            if (hasStyle) {
                pushStyle(
                    SpanStyle(
                        fontWeight = if (s.bold) FontWeight.Bold else null,
                        fontStyle = if (s.italic) FontStyle.Italic else null,
                        fontFamily = if (s.code) FontFamily.Monospace else null,
                        color = if (s.link != null && linkColor != null) linkColor else Color.Unspecified
                    )
                )
            }
            val start = length
            append(s.text)
            if (hasStyle) pop()
            if (s.link != null) {
                addStringAnnotation(tag = LINK_TAG, annotation = s.link, start = start, end = length)
            }
        }
    }

    /** 链接注解的 tag：UI 层用 `getStringAnnotations(LINK_TAG, ...)` 取地址。 */
    const val LINK_TAG = "md-link"

    private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
    private val BULLET = Regex("""^(\s*)([-*+]|\d+[.)])\s+""")
    private val RULE = Regex("""^([-*_])(\s*\1){2,}$""")
}
