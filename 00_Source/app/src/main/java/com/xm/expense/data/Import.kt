package com.xm.expense.data

import com.xm.expense.domain.BillType
import com.xm.expense.domain.Dates
import com.xm.expense.domain.NeedType
import com.xm.expense.domain.Pool
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.zip.Inflater

/**
 * 账单导入：把别处（钱迹 / 微信 / 支付宝）导出的账单搬进本应用。
 *
 * 为什么需要它：本应用没有云同步、没有换机迁移，导出是唯一的数据出口；
 * 但用户的历史账在别的 App 里，没有导入就只能从今天开始记，账本是断的。
 *
 * 支持的容器（自动识别，不用用户选格式）：
 *  - **加密 zip**（微信/支付宝导出账单最常见的形态，ZipCrypto 传统加密）
 *  - 普通 zip（里面装着 xlsx 或 csv）
 *  - **xlsx**（钱迹导出格式，表头：账单日期 / 记账分类 / 分类子类 / 收支类型 / 备注 / 金额）
 *  - **csv**（微信支付、支付宝账单明细）
 *
 * 设计约束：
 *  - 解析层是纯函数，不碰 Android API，单元测试可以直接跑；
 *  - 任何格式问题都抛 [ImportException] 并带**人话**原因，不吐堆栈；
 *  - 导入的账单默认不参与三池预算（见 [com.xm.expense.domain.Bill.imported]）。
 */
object BillImporter {

    class ImportException(message: String) : Exception(message)

    /** 解析出来的一行，已归一化到本应用的口径。 */
    data class Row(
        val date: String,
        val time: String,
        val amountCents: Long,
        val type: BillType,
        val categoryId: String,
        val needType: NeedType,
        val note: String,
        /** 原始分类文字，导入预览里显示，方便用户核对映射对不对。 */
        val rawCategory: String,
        val rawSubCategory: String,
        /**
         * 分类置信度（v0.9）：HIGH=关键词精确命中；MEDIUM=仅靠平台原生分类兜底；
         * LOW=谁也没认出来，落了「其他」。LOW 的一律打「待核对」标记，
         * 不直接定稿——猜错的账比没记的账更麻烦。
         */
        val confidence: Confidence = Confidence.HIGH,
        /**
         * 静态映射判定的池（v0.9.1）：电费/水费/燃气/话费/电信充值这类
         * 每月固定要扣的钱直接落固定必扣池，不再挤基础生存池。
         * 其余行是 null，入库时按 needType 推导（NEED→基础、FLEX→日常）。
         */
        val pool: Pool? = null,
        /** 用户在预览里手动改过分类（学习闭环的信号源）。 */
        val manuallySet: Boolean = false
    )

    enum class Confidence { HIGH, MEDIUM, LOW }

    data class Result(
        val rows: List<Row>,
        val source: String,
        val skipped: Int,
        val warnings: List<String>
    ) {
        val expenseCents: Long get() = rows.filter { it.type == BillType.EXPENSE }.sumOf { it.amountCents }
        val incomeCents: Long get() = rows.filter { it.type == BillType.INCOME }.sumOf { it.amountCents }
    }

    /** 单次导入的上限：再多也只是一次性搬历史，没必要让手机吃几万个对象。 */
    const val MAX_ROWS = 20000

    // ======================= 入口 =======================

    fun parse(
        fileName: String,
        bytes: ByteArray,
        password: String = "",
        /** true = 保留金额为 0 的流水（默认丢弃，保持 v0.6 及以前的行为）。 */
        keepZeroAmount: Boolean = false
    ): Result {
        if (bytes.isEmpty()) throw ImportException("文件是空的")

        val (kind, payload) = unwrap(fileName, bytes, password)
        val table = when (kind) {
            "xlsx" -> Xlsx.readSheet(payload)
            "csv" -> Csv.parse(decodeText(payload))
            else -> throw ImportException("认不出这个文件格式：$kind")
        }
        return fromTable(table, kind, keepZeroAmount)
    }

    /**
     * 文本解码：UTF-8 与 GBK 自动判别。
     *
     * ⚠️ 支付宝导出的 CSV 是 **GBK**，微信导出的是 UTF-8。
     * 早先这里写死 `String(bytes, UTF_8)`，支付宝文件的表头一进内存就是乱码，
     * `scoreHeader` 一个字都认不出来 → 报「没找到表头」。
     * 文件没错，是解码错了。
     *
     * 判别方法：先按 UTF-8 **严格**解码（非法字节直接报错，不做替换）。
     * GBK 的双字节高位落在 0x81–0xFE，几乎不可能构成合法 UTF-8 序列，
     * 所以「严格 UTF-8 能过」基本等价于「这确实是 UTF-8」。
     */
    fun decodeText(bytes: ByteArray): String {
        // 带 BOM 的 UTF-8 直接确定，别让 BOM 跑进第一个表头单元格
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }

        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (strictUtf8 != null) return strictUtf8

        // 退到 GB18030（GBK 的超集，覆盖支付宝导出里的生僻字）
        runCatching { return String(bytes, java.nio.charset.Charset.forName("GB18030")) }
        return String(bytes, Charsets.ISO_8859_1)
    }

    // ======================= 容器拆解 =======================

    /** 返回 (类型, 内容字节)。 */
    private fun unwrap(fileName: String, bytes: ByteArray, password: String): Pair<String, ByteArray> {
        val lower = fileName.lowercase()
        val isZip = bytes.size > 4 &&
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

        if (!isZip) {
            if (lower.endsWith(".csv") || looksLikeText(bytes)) return "csv" to bytes
            throw ImportException("这不是账单文件（既不是压缩包也不是表格）")
        }

        val entries = Zip.readEntries(bytes, password)

        // 本身就是 xlsx：里面会有 xl/workbook.xml
        if (entries.keys.any { it == "xl/workbook.xml" }) {
            return "xlsx" to bytes
        }

        // 普通压缩包：找里面的表格
        val xlsx = entries.entries.firstOrNull { it.key.lowercase().endsWith(".xlsx") }
        if (xlsx != null) return "xlsx" to xlsx.value
        val csv = entries.entries.firstOrNull { it.key.lowercase().endsWith(".csv") }
        if (csv != null) return "csv" to csv.value

        throw ImportException("压缩包里没有找到 xlsx 或 csv 账单文件")
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 512)
        var bad = 0
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b < 9 || (b in 14..31)) bad++
        }
        return bad < n / 10
    }

    // ======================= 表格 → 账单 =======================

    private fun fromTable(
        table: List<List<String>>,
        kind: String,
        keepZeroAmount: Boolean = false
    ): Result {
        if (table.isEmpty()) throw ImportException("表格里没有内容")

        val headerIdx = table.indexOfFirst { row -> scoreHeader(row) >= 2 }
        if (headerIdx < 0) {
            // 失败时把读到的内容摊给用户看：不然「没找到表头」等于让人自己猜
            val preview = table.take(4).mapIndexed { i, r ->
                "第 ${i + 1} 行： " + r.joinToString(" | ").take(160)
            }.joinToString("\n")
            throw ImportException(
                "没找到表头（应该含「日期」「金额」「收/支」等列）。\n读取到的前几行是：\n$preview"
            )
        }
        val header = table[headerIdx]
        val cols = Columns(header)

        val rows = mutableListOf<Row>()
        var skipped = 0
        val warnings = mutableListOf<String>()

        for (i in (headerIdx + 1) until table.size) {
            if (rows.size >= MAX_ROWS) {
                warnings += "超过 $MAX_ROWS 行，只导入前 $MAX_ROWS 行"
                break
            }
            val raw = table[i]
            if (raw.all { it.isBlank() }) continue

            // 交易状态先过一遍：支付宝里「交易关闭」「交易失败」的行钱根本没花出去，
            // 金额却不是 0。放进账本会让支出合计凭空变大，也会占掉三池额度。
            val statusText = cols.status?.let { raw.getOrEmpty(it) }.orEmpty()
            if (statusText.contains("关闭") || statusText.contains("失败")) {
                skipped++
                if (warnings.size < 5) warnings += "第 ${i + 1} 行交易未成立（$statusText），已跳过"
                continue
            }

            val dateText = cols.date?.let { raw.getOrEmpty(it) }.orEmpty()
            val amountText = cols.amount?.let { raw.getOrEmpty(it) }.orEmpty()
            val dirText = cols.direction?.let { raw.getOrEmpty(it) }.orEmpty()

            val date = normalizeDate(dateText)
            if (date == null) {
                skipped++
                if (warnings.size < 5) warnings += "第 ${i + 1} 行日期认不出：$dateText"
                continue
            }

            val cents = parseAmountCents(amountText)
            if (cents == null || cents < 0L) {
                skipped++
                continue
            }
            if (cents == 0L && !keepZeroAmount) {
                // 金额 0 的行（钱迹里大量存在）默认没有记账意义，直接跳过；
                // 想拿它对账的用户可以在导入弹窗里打开「保留 0 元流水」
                skipped++
                continue
            }

            val type = when {
                dirText.contains("收入") || dirText == "收" -> BillType.INCOME
                dirText.contains("支出") || dirText == "支" -> BillType.EXPENSE
                dirText.contains("不计") -> { skipped++; continue }
                else -> BillType.EXPENSE
            }

            val cat = cols.category?.let { raw.getOrEmpty(it) }.orEmpty()
            val sub = cols.subCategory?.let { raw.getOrEmpty(it) }.orEmpty()
            val note = cols.note?.let { raw.getOrEmpty(it) }.orEmpty()

            // 备注也参与分类判断：微信/支付宝的分类列往往只有「商户消费」，
            // 真正能认出「咖啡奶茶」「午餐」的信息在商品说明里。
            val mapped = CategoryMapper.map(type, cat, sub, note)

            rows += Row(
                date = date,
                time = normalizeTime(dateText),
                amountCents = cents,
                type = type,
                categoryId = mapped.categoryId,
                needType = mapped.needType,
                note = note,
                rawCategory = cat,
                rawSubCategory = sub,
                confidence = mapped.confidence,
                pool = mapped.pool
            )
        }

        if (rows.isEmpty()) {
            throw ImportException("没有解析出任何有效账单（跳过了 $skipped 行）。请确认文件内容是账单明细。")
        }

        return Result(
            rows = rows,
            source = if (kind == "xlsx") "Excel 表格" else "CSV 文本",
            skipped = skipped,
            warnings = warnings
        )
    }

    private fun scoreHeader(row: List<String>): Int {
        var score = 0
        for (cell in row) {
            val s = cell.trim()
            if (s.contains("日期") || s.contains("时间") || s.equals("date", true)) score++
            if (s.contains("金额") || s.equals("amount", true)) score++
            if (s.contains("收支") || s.contains("收/支")) score++
            if (s.contains("分类") || s.contains("类型")) score++
        }
        return score
    }

    private class Columns(header: List<String>) {
        val date: Int?
        val amount: Int?
        val direction: Int?
        val category: Int?
        val subCategory: Int?
        val note: Int?
        val status: Int?

        init {
            // ⚠️ 按「关键字优先级」找列，不是按「单元格顺序」。
            // 微信表里「交易对方」也含「交易」类字样，按单元格顺序会抢走「商品」列，
            // 结果分类只能看到「商户消费」，认不出这笔买的是咖啡还是午饭。
            fun find(vararg keys: String): Int? {
                for (k in keys) {
                    val i = header.indexOfFirst { it.contains(k, ignoreCase = true) }
                    if (i >= 0) return i
                }
                return null
            }

            date = find("账单日期", "交易时间", "交易日期", "日期", "时间", "date")
            subCategory = find("分类子类", "子类")
            category = find("记账分类", "交易分类", "分类", "类型")
            direction = find("收支类型", "收/支", "收支", "方向")
            amount = find("金额(元)", "金额（元）", "金额", "amount")
            // 「交易状态」要排在「状态」前面：微信那列叫「当前状态」，
            // 先匹配「状态」也能命中，但先试更长更精确的写法更稳。
            status = find("交易状态", "当前状态", "状态")
            note = find("商品说明", "商品", "备注", "商户", "交易对方", "说明", "note")
        }
    }

    private fun List<String>.getOrEmpty(i: Int): String = getOrNull(i)?.trim().orEmpty()

    // ======================= 字段归一化 =======================

    /** 各种日期写法 → yyyy-MM-dd；认不出返回 null。 */
    fun normalizeDate(text: String): String? {
        val s = text.trim()
        if (s.isEmpty()) return null

        // Excel 日期序列号（1899-12-30 基准）
        val serial = s.toDoubleOrNull()
        if (serial != null && serial > 20000 && serial < 80000) {
            val days = serial.toLong()
            val base = java.time.LocalDate.of(1899, 12, 30)
            return Dates.format(base.plusDays(days))
        }

        val m = Regex("""(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})""").find(s)
            ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = m.groupValues[2].toIntOrNull() ?: return null
        val d = m.groupValues[3].toIntOrNull() ?: return null
        val date = runCatching { java.time.LocalDate.of(y, mo, d) }.getOrNull() ?: return null
        return Dates.format(date)
    }

    private fun normalizeTime(text: String): String {
        val m = Regex("""(\d{1,2}):(\d{2})(?::(\d{2}))?""").find(text) ?: return ""
        val h = m.groupValues[1].padStart(2, '0')
        val mi = m.groupValues[2]
        val se = m.groupValues[3]
        return if (se.isBlank()) "$h:$mi" else "$h:$mi:$se"
    }

    /** 金额文本 → 整数分。用 BigDecimal 而不是 double：0.1+0.2 的教训。 */
    fun parseAmountCents(text: String): Long? {
        val cleaned = text
            .replace("¥", "")
            .replace("￥", "")
            .replace(",", "")
            .replace("元", "")
            .replace(" ", "")
            .trim()
        if (cleaned.isEmpty()) return null
        val bd = runCatching { BigDecimal(cleaned) }.getOrNull() ?: return null
        return runCatching {
            bd.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        }.getOrNull()
    }

    // ======================= 分类映射 =======================

    /**
     * 外部账单分类 → 本应用分类 + 刚需/弹性。
     *
     * 映射原则：**认不出来的统一落到「其他 · 弹性」**。
     * 反过来（落到刚需）会让一笔不认识的消费悄悄吃掉吃饭的钱，
     * 这是这套三池模型里最不能犯的错。
     */
    object CategoryMapper {

        private data class Rule(val keys: List<String>, val categoryId: String, val need: NeedType, val pool: Pool? = null)

        private val EXPENSE_RULES = listOf(
            // v0.9 饮品四分，排在最前：细则先命中，避免被「餐饮」抢成三餐、
            // 被「水电」抢成日用。水是刚需（喝的水），家里交的水费仍归日用。
            Rule(listOf("库迪", "luckin", "瑞幸", "美式", "拿铁", "铂金", "金杯", "金奖", "咖啡", "espresso"), "c_coffee", NeedType.FLEX),
            Rule(listOf("奶茶", "果茶", "糖水", "蛋糕", "奶冻", "芝士蛋糕", "甜品"), "c_milktea", NeedType.FLEX),
            Rule(listOf("汽水", "可乐", "雪碧", "果汁", "瓶装饮料", "饮料"), "c_drink", NeedType.FLEX),
            Rule(listOf("直饮水", "饮用水", "桶装水", "饮水充值"), "c_water", NeedType.NEED),
            // 「储值」必须排在「会员」前面：遇见小面 会员储值 80 是吃饭钱，
            // 被娱乐规则抢先就是 80 元凭空变成娱乐支出。储值后到店不再产生支付记录，
            // 此刻不记账这笔钱在账里永远悬空——所以当场按最终用途归三餐（文档 8.5）。
            Rule(listOf("储值"), "c_meal", NeedType.NEED),
            Rule(listOf("零食", "糕点", "加餐", "零食有鸣"), "c_snack", NeedType.FLEX),
            Rule(listOf("聚餐", "火锅", "烧烤", "外卖", "夜宵"), "c_dine", NeedType.FLEX),
            Rule(listOf("餐饮", "早中晚餐", "早餐", "午餐", "晚餐", "吃饭", "食堂", "伙食"), "c_meal", NeedType.NEED),
            Rule(listOf("交通", "通勤", "公交", "地铁", "打车", "单车"), "c_commute", NeedType.NEED),
            Rule(listOf("通讯", "流量", "宽带"), "c_phone", NeedType.NEED),
            Rule(listOf("学习", "教材", "书", "课程", "考试", "教育"), "c_study", NeedType.NEED),
            // v0.9.1 口径：电费/水费/燃气/话费/电信充值是每月固定要扣的钱，
            // 落固定必扣池，不占基础生存池的日均（「水电」合并缴纳也算在这里）。
            // 必须排在日用规则前面，先命中先得。
            Rule(listOf("电费", "水费", "燃气", "话费", "电信", "充值缴费", "水电"), "c_daily", NeedType.NEED, Pool.FIXED),
            Rule(listOf("住房", "房租", "物业", "维修", "清洁", "日用", "生活用品"), "c_daily", NeedType.NEED),
            Rule(listOf("服饰", "衣服", "鞋", "穿搭"), "c_cloth", NeedType.FLEX),
            Rule(listOf("娱乐", "游戏", "电影", "会员", "演出"), "c_fun", NeedType.FLEX),
            Rule(listOf("消费", "购物", "网购", "淘宝", "京东", "拼多多", "超市"), "c_shop", NeedType.FLEX)
        )

        private val INCOME_RULES = listOf(
            Rule(listOf("生活费", "零花钱"), "i_allowance", NeedType.NEED),
            Rule(listOf("兼职", "工资", "实习"), "i_parttime", NeedType.NEED),
            Rule(listOf("奖学金", "助学金", "补助"), "i_scholarship", NeedType.NEED),
            Rule(listOf("退款", "退货"), "i_refund", NeedType.NEED),
            Rule(listOf("礼金", "红包", "转账"), "i_gift", NeedType.NEED)
        )

        /**
         * 分类映射结果（v0.9.1 起）。
         *
         * [pool] 是静态映射判定的池；null 表示「没有特别指定」，
         * 入库时按 needType 推导（NEED→基础生存、FLEX→日常弹性）。
         * 保留 component1..componentN 的数据类形态，测试里可以继续解构。
         */
        data class Mapped(
            val categoryId: String,
            val needType: NeedType,
            val confidence: Confidence,
            val pool: Pool? = null
        )

        fun map(
            type: BillType,
            category: String,
            sub: String = "",
            note: String = ""
        ): Mapped {
            val hay = "$category $sub $note"
            val rules = if (type == BillType.INCOME) INCOME_RULES else EXPENSE_RULES
            // 先按「分类+子类+备注」整体匹配，再退化到只看分类：
            // 「餐饮/咖啡奶茶」必须命中加餐，而不是被「餐饮」抢先判成刚需。
            rules.firstOrNull { r -> r.keys.any { hay.contains(it) } }?.let {
                return Mapped(it.categoryId, it.need, Confidence.HIGH, it.pool)
            }
            rules.firstOrNull { r -> r.keys.any { category.contains(it) } }?.let {
                // 只靠平台原生分类兜底：能对上大类，但商品级信息没用上，算中等
                return Mapped(it.categoryId, it.need, Confidence.MEDIUM, it.pool)
            }
            return if (type == BillType.INCOME) Mapped("i_other", NeedType.NEED, Confidence.LOW)
            else Mapped("c_other", NeedType.FLEX, Confidence.LOW)
        }
    }

    // ======================= CSV =======================

    object Csv {
        /** 极简 CSV：支持引号包裹、字段内逗号/换行、UTF-8 BOM、Tab 分隔。 */
        fun parse(text: String): List<List<String>> {
            val s = text.removePrefix("\uFEFF")
            val delim = detectDelimiter(s)
            val rows = mutableListOf<List<String>>()
            var cur = mutableListOf<String>()
            val field = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    inQuotes && c == '"' && i + 1 < s.length && s[i + 1] == '"' -> {
                        field.append('"'); i++
                    }
                    c == '"' -> inQuotes = !inQuotes
                    !inQuotes && c == delim -> { cur += field.toString(); field.setLength(0) }
                    !inQuotes && (c == '\n' || c == '\r') -> {
                        if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                        cur += field.toString(); field.setLength(0)
                        rows += cur; cur = mutableListOf()
                    }
                    else -> field.append(c)
                }
                i++
            }
            if (field.isNotEmpty() || cur.isNotEmpty()) {
                cur += field.toString()
                rows += cur
            }
            return rows
        }

        /**
         * 判别分隔符：Tab 还是逗号。
         *
         * 支付宝、微信导出都是逗号 CSV，但部分银行流水与旧版导出工具用 Tab。
         * 只看前 20 个非空行，谁出现得多用谁——数据行里引号内的逗号会被算进去，
         * 但表头行不带引号，整体上 Tab 表与逗号表很容易分开。
         */
        private fun detectDelimiter(text: String): Char {
            var tabs = 0
            var commas = 0
            var lines = 0
            for (line in text.lineSequence()) {
                if (line.isBlank()) continue
                tabs += line.count { it == '\t' }
                commas += line.count { it == ',' }
                if (++lines >= 20) break
            }
            return if (tabs > commas) '\t' else ','
        }
    }

    // ======================= XLSX =======================

    object Xlsx {

        /**
         * 只读第一张表，返回「行 → 单元格文本」。
         *
         * 故意不引入 Apache POI：为了读一次账单背一个几十 MB 的依赖不划算。
         * xlsx 本质是 zip + xml，这里用 JDK 自带的解析器就够了。
         */
        fun readSheet(xlsxBytes: ByteArray): List<List<String>> {
            val entries = Zip.readEntries(xlsxBytes, "")

            val shared = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()

            val sheetBytes = entries["xl/worksheets/sheet1.xml"]
                ?: entries.entries.firstOrNull { it.key.startsWith("xl/worksheets/") && it.key.endsWith(".xml") }?.value
                ?: throw ImportException("表格里没有找到工作表")

            return parseSheet(sheetBytes, shared)
        }

        private fun parseSharedStrings(bytes: ByteArray): List<String> {
            val root = Xml.parse(bytes)
            val out = mutableListOf<String>()
            val siNodes = root.getElementsByTagName("si")
            for (i in 0 until siNodes.length) {
                val si = siNodes.item(i)
                out += collectText(si)
            }
            return out
        }

        private fun parseSheet(bytes: ByteArray, shared: List<String>): List<List<String>> {
            val root = Xml.parse(bytes)
            val rowNodes = root.getElementsByTagName("row")
            val out = mutableListOf<List<String>>()

            for (r in 0 until rowNodes.length) {
                val rowNode = rowNodes.item(r)
                val cells = mutableMapOf<Int, String>()
                var nextCol = 0
                var maxCol = -1

                val children = rowNode.childNodes
                for (k in 0 until children.length) {
                    val cell = children.item(k)
                    if (cell.nodeName != "c") continue

                    val ref = cell.attributes?.getNamedItem("r")?.nodeValue
                    val col = ref?.let { colOf(it) } ?: nextCol
                    nextCol = col + 1
                    if (col > maxCol) maxCol = col

                    val t = cell.attributes?.getNamedItem("t")?.nodeValue.orEmpty()
                    cells[col] = when (t) {
                        "inlineStr" -> collectText(cell)
                        "s" -> {
                            val v = firstChildText(cell, "v").toIntOrNull()
                            if (v != null && v in shared.indices) shared[v] else ""
                        }
                        else -> firstChildText(cell, "v")
                    }
                }
                if (maxCol < 0) {
                    out.add(emptyList())
                } else {
                    out.add((0..maxCol).map { cells[it] ?: "" })
                }
            }
            return out
        }

        /** "AB12" → 列下标（A=0）。 */
        private fun colOf(ref: String): Int {
            var col = 0
            for (ch in ref) {
                if (!ch.isLetter()) break
                col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
            }
            return (col - 1).coerceAtLeast(0)
        }

        private fun collectText(node: org.w3c.dom.Node): String {
            val sb = StringBuilder()
            val ts = (node as? org.w3c.dom.Element)?.getElementsByTagName("t")
                ?: return node.textContent.orEmpty()
            for (i in 0 until ts.length) sb.append(ts.item(i).textContent.orEmpty())
            return sb.toString()
        }

        private fun firstChildText(cell: org.w3c.dom.Node, tag: String): String {
            val el = cell as? org.w3c.dom.Element ?: return ""
            val list = el.getElementsByTagName(tag)
            return if (list.length > 0) list.item(0).textContent.orEmpty() else ""
        }
    }

    // ======================= XML =======================

    private object Xml {
        fun parse(bytes: ByteArray): org.w3c.dom.Element {
            val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                // 账单文件是外部来的，关掉外部实体，别给 XXE 留门
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { isExpandEntityReferences = false }
            }
            val builder = factory.newDocumentBuilder()
            builder.setErrorHandler(null)
            return runCatching {
                builder.parse(ByteArrayInputStream(bytes)).documentElement
            }.getOrElse { throw ImportException("表格内容损坏，无法解析") }
        }
    }

    // ======================= ZIP（含 ZipCrypto 解密） =======================

    /**
     * 读 zip 的全部条目。
     *
     * 微信/支付宝导出的账单压缩包几乎都带密码（ZipCrypto 传统加密），
     * 系统自带的 `java.util.zip` 解不了，所以这里自己实现解密。
     * AES 加密（method 99）不在支持范围，会明确报错而不是给出一堆乱码。
     */
    object Zip {

        fun readEntries(bytes: ByteArray, password: String): Map<String, ByteArray> {
            val eocd = findEocd(bytes)
                ?: throw ImportException("压缩包已损坏（找不到目录区）")

            val count = u16(bytes, eocd + 10)
            var p = u32(bytes, eocd + 16)

            val out = mutableMapOf<String, ByteArray>()
            for (i in 0 until count) {
                if (p + 46 > bytes.size || u32(bytes, p) != 0x02014b50) break

                val flags = u16(bytes, p + 8)
                val method = u16(bytes, p + 10)
                val crc = u32(bytes, p + 16)
                val csize = u32(bytes, p + 20)
                val usize = u32(bytes, p + 24)
                val nameLen = u16(bytes, p + 28)
                val extraLen = u16(bytes, p + 30)
                val commentLen = u16(bytes, p + 32)
                val localOff = u32(bytes, p + 42)

                val name = String(bytes, p + 46, nameLen, Charsets.UTF_8)
                p += 46 + nameLen + extraLen + commentLen

                if (name.endsWith("/")) continue

                if (localOff + 30 > bytes.size || u32(bytes, localOff) != 0x04034b50) continue
                val lNameLen = u16(bytes, localOff + 26)
                val lExtraLen = u16(bytes, localOff + 28)
                val dataStart = localOff + 30 + lNameLen + lExtraLen
                if (dataStart + csize > bytes.size) continue

                var raw = bytes.copyOfRange(dataStart, dataStart + csize)

                if (flags and 0x1 != 0) {
                    if (password.isEmpty()) {
                        throw ImportException("这个压缩包有密码。请在导入时填写密码（微信/支付宝导出的一般是身份证或手机号后 6 位）。")
                    }
                    if (method == 99) {
                        throw ImportException("暂不支持 AES 加密的压缩包，请在电脑上解压后导入里面的 xlsx / csv。")
                    }
                    val modTime = u16(bytes, localOff + 10)
                    val check = if (flags and 0x8 != 0) (modTime ushr 8) and 0xFF else (crc ushr 24) and 0xFF
                    raw = ZipCrypto.decrypt(raw, password, check)
                }

                val content = when (method) {
                    0 -> raw
                    8 -> inflate(raw, usize)
                    else -> throw ImportException("压缩包里用了不支持的压缩算法（$method）")
                }
                out[name] = content
            }

            if (out.isEmpty()) throw ImportException("压缩包里没有可读的文件")
            return out
        }

        private fun findEocd(bytes: ByteArray): Int {
            val min = maxOf(0, bytes.size - 66 * 1024)
            var i = bytes.size - 22
            while (i >= min) {
                if (u32(bytes, i) == 0x06054b50) return i
                i--
            }
            return -1
        }

        private fun inflate(data: ByteArray, expected: Int): ByteArray {
            // ⚠️ nowrap = true：zip 里的 deflate 是「裸」流，没有 zlib 头。
            // 用默认的 Inflater() 会报 incorrect header check。
            val inflater = Inflater(true)
            inflater.setInput(data)
            val out = ByteArrayOutputStream(maxOf(expected, 1024))
            val buf = ByteArray(8192)
            try {
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n == 0) break
                    out.write(buf, 0, n)
                }
            } catch (e: Exception) {
                throw ImportException("解压失败：压缩包内容已损坏或密码不对")
            } finally {
                inflater.end()
            }
            return out.toByteArray()
        }

        private fun u16(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

        private fun u32(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or
                ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or
                ((b[off + 3].toInt() and 0xFF) shl 24)
    }

    /** ZipCrypto 传统加密的解密实现（PKWARE APPNOTE 6.1）。 */
    object ZipCrypto {

        private val CRC_TABLE = IntArray(256) { n ->
            var c = n
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
            c
        }

        private fun crc32(crc: Int, b: Int): Int =
            (crc ushr 8) xor CRC_TABLE[(crc xor b) and 0xFF]

        /**
         * @param data 加密后的数据（前 12 字节是加密头）
         * @param check 加密头最后一个字节应该等于的值，用来验证密码对不对
         */
        fun decrypt(data: ByteArray, password: String, check: Int): ByteArray {
            if (data.size < 12) throw ImportException("压缩包内容不完整")

            var k0 = 0x12345678
            var k1 = 0x23456789.toInt()
            var k2 = 0x34567890

            fun update(b: Int) {
                k0 = crc32(k0, b)
                k1 = (k1 + (k0 and 0xFF)) and 0xFFFFFFFF.toInt()
                k1 = (k1 * 134775813 + 1) and 0xFFFFFFFF.toInt()
                k2 = crc32(k2, (k1 ushr 24) and 0xFF)
            }

            for (ch in password.toByteArray(Charsets.UTF_8)) update(ch.toInt() and 0xFF)

            val out = ByteArray(data.size - 12)
            var lastHeaderByte = 0
            for (i in data.indices) {
                // ⚠️ t 最大 0xFFFF，t*(t^1) 会超过 Int 上限，必须用 Long。
                // 用 Int 的话溢出回绕，解出来的全是乱码（表现为「解压失败」）。
                val t = ((k2 or 2) and 0xFFFF).toLong()
                val key = ((t * (t xor 1L)) ushr 8 and 0xFF).toInt()
                val plain = (data[i].toInt() and 0xFF) xor key
                update(plain)
                if (i < 12) {
                    if (i == 11) lastHeaderByte = plain
                } else {
                    out[i - 12] = plain.toByte()
                }
            }

            if (lastHeaderByte != check) {
                throw ImportException("密码不对，解不开这个压缩包")
            }
            return out
        }
    }
}
