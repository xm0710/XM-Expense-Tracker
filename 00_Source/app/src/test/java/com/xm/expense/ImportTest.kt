package com.xm.expense

import com.xm.expense.data.BillImporter
import com.xm.expense.domain.BillType
import com.xm.expense.domain.NeedType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

class ImportTest {

    // ---------------- CSV ----------------

    @Test
    fun `csv 微信账单格式能解析`() {
        val csv = """
            微信支付账单明细,,,,,,,
            微信昵称：测试,,,,,,,
            ----------------------微信支付账单明细列表--------------------
            交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,备注
            2026-12-06 18:12:40,商户消费,某餐厅,午餐,支出,¥15.50,零钱,支付成功,123,,
            2026-12-05 09:00:00,转账,妈妈,生活费,收入,"¥1,900.00",零钱,已存入,124,,
            2026-12-04 12:00:00,商户消费,奶茶店,咖啡奶茶,支出,16.9,零钱,支付成功,125,,
        """.trimIndent()
        val r = BillImporter.parse("wechat.csv", csv.toByteArray())
        assertEquals(3, r.rows.size)
        assertEquals(BillType.EXPENSE, r.rows[0].type)
        assertEquals(1550L, r.rows[0].amountCents)
        assertEquals("2026-12-06", r.rows[0].date)
        assertEquals(BillType.INCOME, r.rows[1].type)
        assertEquals(190000L, r.rows[1].amountCents)
        // v0.9 饮品四分：「咖啡奶茶」命中咖啡规则（细则优先），
        // 不能被「餐饮」抢成刚需，也不再挤进加餐
        assertEquals("c_coffee", r.rows[2].categoryId)
        assertEquals(NeedType.FLEX, r.rows[2].needType)
    }

    @Test
    fun `csv 金额为 0 的行被跳过`() {
        val csv = """
            交易时间,收/支,金额(元),商品
            2026-12-06 10:00:00,支出,0,其他
            2026-12-06 11:00:00,支出,12.34,午餐
        """.trimIndent()
        val r = BillImporter.parse("a.csv", csv.toByteArray())
        assertEquals(1, r.rows.size)
        assertEquals(1, r.skipped)
    }

    @Test
    fun `csv 认不出表头时报人话`() {
        try {
            BillImporter.parse("x.csv", "hello,world\n1,2\n".toByteArray())
            fail("应当抛异常")
        } catch (e: BillImporter.ImportException) {
            assertTrue(e.message!!.contains("表头"))
        }
    }

    // ---------------- 支付宝（GBK） ----------------

    /** 支付宝真实导出的形状：前面几行说明 + 12 列表头 + GBK 编码。 */
    private val alipayGbk: ByteArray by lazy {
        """
            支付宝交易记录明细查询
            账号:[test@example.com]
            起始日期:[2026-11-30 00:00:00]    终止日期:[2026-12-06 23:59:59]
            ---------------------------------交易记录明细列表------------------------------------
            交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注
            2026-11-30 08:12:34,餐饮美食,肯德基,,肯德基早餐,支出,12.00,余额宝,交易成功,20261130001,,,
            2026-12-01 12:30:00,餐饮美食,某食堂,,午餐,支出,15.50,余额宝,交易成功,20261201001,,,
            2026-12-02 20:00:00,日用百货,某超市,,洗发水,支出,19.00,花呗,交易关闭,20261202001,,,
            2026-12-03 10:00:00,转账红包,妈妈,,生活费,收入,1500.00,余额,交易成功,20261203001,,,
            2026-12-04 09:00:00,其他,,,不计收支,不计收支,373.85,,交易成功,20261204001,,,
        """.trimIndent().toByteArray(charset("GBK"))
    }

    @Test
    fun `支付宝 GBK 编码账单能识别`() {
        val r = BillImporter.parse("alipay.csv", alipayGbk)
        // 5 笔数据里：1 笔交易关闭 + 1 笔不计收支被跳过，留 3 笔
        assertEquals("应解析出 3 笔有效账单", 3, r.rows.size)
        assertEquals("关闭与不计收支共跳过 2 笔", 2, r.skipped)
        assertEquals("支出 12.00 + 15.50", 2750L, r.expenseCents)
        assertEquals("收入 1500.00", 150000L, r.incomeCents)

        assertEquals("2026-11-30", r.rows[0].date)
        assertEquals("08:12:34", r.rows[0].time)
        assertEquals(BillType.EXPENSE, r.rows[0].type)
        assertEquals("c_meal", r.rows[0].categoryId)
        assertEquals(BillType.INCOME, r.rows[2].type)
        assertEquals("i_allowance", r.rows[2].categoryId)
    }

    @Test
    fun `GBK 文本解码后表头是可读中文`() {
        // 这一条直接钉死「按 UTF-8 解 GBK 会变乱码」这个错
        val text = BillImporter.decodeText(alipayGbk)
        assertTrue("GBK 解码失败，表头是：$text", text.contains("交易时间"))
        assertTrue(text.contains("交易分类"))
        assertTrue(text.contains("商品说明"))
    }

    @Test
    fun `UTF-8 账单解码不受影响`() {
        val utf8 = "交易时间,收/支,金额(元)\n2026-12-06 10:00:00,支出,8.80\n".toByteArray()
        assertTrue(BillImporter.decodeText(utf8).contains("交易时间"))
        val r = BillImporter.parse("u.csv", utf8)
        assertEquals(1, r.rows.size)
    }

    @Test
    fun `带 BOM 的 UTF-8 不会把 BOM 混进第一个表头`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val body = "交易时间,收/支,金额(元)\n2026-12-06 10:00:00,支出,8.80\n".toByteArray()
        val r = BillImporter.parse("bom.csv", bom + body)
        assertEquals(1, r.rows.size)
    }

    @Test
    fun `交易关闭的行不计入支出`() {
        val csv = """
            交易时间,交易分类,商品说明,收/支,金额,交易状态
            2026-12-02 20:00:00,日用百货,洗发水,支出,19.00,交易关闭
            2026-12-03 20:00:00,日用百货,毛巾,支出,9.00,交易成功
        """.trimIndent()
        val r = BillImporter.parse("a.csv", csv.toByteArray())
        assertEquals("关闭的 19.00 必须剔除", 1, r.rows.size)
        assertEquals(900L, r.expenseCents)
    }

    @Test
    fun `Tab 分隔的流水也能识别`() {
        val tsv = "交易时间\t收/支\t金额(元)\t商品\n2026-12-06 10:00:00\t支出\t8.80\t地铁\n"
        val r = BillImporter.parse("bank.csv", tsv.toByteArray())
        assertEquals(1, r.rows.size)
        assertEquals(880L, r.rows[0].amountCents)
    }

    // ---------------- 字段归一化 ----------------

    @Test
    fun `日期多种写法都能归一化`() {
        assertEquals("2026-12-06", BillImporter.normalizeDate("2026-12-06 18:12:40"))
        assertEquals("2026-12-06", BillImporter.normalizeDate("2026/12/6"))
        assertEquals("2026-12-06", BillImporter.normalizeDate("2026.12.06"))
        assertEquals("2026-12-06", BillImporter.normalizeDate("2026年12月6日"))
        assertNull(BillImporter.normalizeDate("昨天"))
        assertNull(BillImporter.normalizeDate(""))
    }

    @Test
    fun `金额解析容忍货币符号与千分位`() {
        assertEquals(1550L, BillImporter.parseAmountCents("¥15.50"))
        assertEquals(190000L, BillImporter.parseAmountCents("1,900.00"))
        assertEquals(483L, BillImporter.parseAmountCents("4.83"))
        assertEquals(200L, BillImporter.parseAmountCents("2"))
        assertNull(BillImporter.parseAmountCents("abc"))
    }

    @Test
    fun `分类映射认不出的落到其他弹性`() {
        val (id, need) = BillImporter.CategoryMapper.map(BillType.EXPENSE, "某种没见过的分类", "")
        assertEquals("c_other", id)
        assertEquals(NeedType.FLEX, need)
    }

    @Test
    fun `分类映射饮品四分与兜底`() {
        val (id, need) = BillImporter.CategoryMapper.map(BillType.EXPENSE, "餐饮", "咖啡奶茶")
        assertEquals("c_coffee", id)
        assertEquals(NeedType.FLEX, need)
        // 直饮水归「水」·刚需，不再混进日用
        val (wid, wneed) = BillImporter.CategoryMapper.map(BillType.EXPENSE, "商户消费", "直饮水充值")
        assertEquals("c_water", wid)
        assertEquals(NeedType.NEED, wneed)
        // 家里交的水费仍是日用
        val (did, _) = BillImporter.CategoryMapper.map(BillType.EXPENSE, "充值缴费", "水费")
        assertEquals("c_daily", did)
    }

    @Test
    fun `分类映射餐饮正餐判为刚需`() {
        val (id, need) = BillImporter.CategoryMapper.map(BillType.EXPENSE, "餐饮", "早中晚餐")
        assertEquals("c_meal", id)
        assertEquals(NeedType.NEED, need)
    }

    // ---------------- XLSX ----------------

    @Test
    fun `xlsx 钱迹格式能解析`() {
        val xlsx = XlsxBuilder.build(
            listOf(
                listOf("账单日期", "记账分类", "分类子类", "收支类型", "备注", "金额"),
                listOf("2026-12-06 14:39:06", "住房", "维修清洁", "支出", "住房", "2"),
                listOf("2026-12-05 00:57:03", "消费", "", "支出", "消费", "149"),
                listOf("2026-12-01 00:04:42", "生活费", "", "收入", "", "1900"),
                listOf("2026-12-06 18:12:40", "其他", "", "支出", "其他", "0")
            )
        )
        val r = BillImporter.parse("bill.xlsx", xlsx)
        assertEquals(3, r.rows.size)
        assertEquals(1, r.skipped)
        assertEquals(14900L + 200L, r.expenseCents)
        assertEquals(190000L, r.incomeCents)
        assertEquals("c_daily", r.rows[0].categoryId)
        assertEquals("c_shop", r.rows[1].categoryId)
        assertEquals("i_allowance", r.rows[2].categoryId)
    }

    @Test
    fun `xlsx 缺列时按引用定位不串列`() {
        // B 列留空：不能把 C 列的值错当成 B 列
        val xlsx = XlsxBuilder.build(
            listOf(
                listOf("账单日期", "记账分类", "分类子类", "收支类型", "备注", "金额"),
                listOf("2026-12-06 10:00:00", "", "维修清洁", "支出", "", "8")
            )
        )
        val r = BillImporter.parse("bill.xlsx", xlsx)
        assertEquals(1, r.rows.size)
        assertEquals(800L, r.rows[0].amountCents)
    }

    // ---------------- 加密 zip ----------------

    @Test
    fun `加密压缩包不填密码给出明确提示`() {
        val inner = XlsxBuilder.build(
            listOf(
                listOf("账单日期", "记账分类", "分类子类", "收支类型", "备注", "金额"),
                listOf("2026-12-06 10:00:00", "餐饮", "早中晚餐", "支出", "", "12")
            )
        )
        val zip = ZipCryptoWriter.build(mapOf("bill.xlsx" to inner), "078856")
        try {
            BillImporter.parse("bill.zip", zip, "")
            fail("应当抛异常")
        } catch (e: BillImporter.ImportException) {
            assertTrue(e.message!!.contains("密码"))
        }
    }

    @Test
    fun `加密压缩包密码正确时能解开并解析`() {
        val inner = XlsxBuilder.build(
            listOf(
                listOf("账单日期", "记账分类", "分类子类", "收支类型", "备注", "金额"),
                listOf("2026-12-06 10:00:00", "餐饮", "早中晚餐", "支出", "", "12"),
                listOf("2026-12-05 10:00:00", "消费", "", "支出", "", "30")
            )
        )
        val zip = ZipCryptoWriter.build(mapOf("bill.xlsx" to inner), "078856")
        val entries = BillImporter.Zip.readEntries(zip, "078856")
        println("DEBUG entries=" + entries.keys.toList())
        val r = BillImporter.parse("bill.zip", zip, "078856")
        assertEquals(2, r.rows.size)
        assertEquals(4200L, r.expenseCents)
    }

    @Test
    fun `加密压缩包密码错误时报密码不对`() {
        val inner = XlsxBuilder.build(
            listOf(
                listOf("账单日期", "记账分类", "分类子类", "收支类型", "备注", "金额"),
                listOf("2026-12-06 10:00:00", "餐饮", "", "支出", "", "12")
            )
        )
        val zip = ZipCryptoWriter.build(mapOf("bill.xlsx" to inner), "078856")
        try {
            BillImporter.parse("bill.zip", zip, "999999")
            fail("应当抛异常")
        } catch (e: BillImporter.ImportException) {
            assertNotNull(e.message)
        }
    }

    // ---------------- 测试用构造器 ----------------

    /** 手工拼一个最小 xlsx（inlineStr 单元格，无 sharedStrings）。 */
    object XlsxBuilder {
        fun build(rows: List<List<String>>): ByteArray {
            val sheet = buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?>""")
                append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
                rows.forEachIndexed { r, row ->
                    append("""<row r="${r + 1}">""")
                    row.forEachIndexed { c, v ->
                        append("""<c r="${colName(c)}${r + 1}" t="inlineStr"><is><t>""")
                        append(escape(v))
                        append("""</t></is></c>""")
                    }
                    append("</row>")
                }
                append("</sheetData></worksheet>")
            }
            val workbook = """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets><sheet name="账单导出" sheetId="1"/></sheets></workbook>"""
            return PlainZipWriter.build(
                mapOf(
                    "xl/workbook.xml" to workbook.toByteArray(),
                    "xl/worksheets/sheet1.xml" to sheet.toByteArray()
                )
            )
        }

        private fun colName(i: Int): String {
            var n = i
            val sb = StringBuilder()
            while (true) {
                sb.insert(0, ('A' + n % 26))
                n = n / 26 - 1
                if (n < 0) break
            }
            return sb.toString()
        }

        private fun escape(s: String) = s
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }

    /** 不加密的普通 zip（deflate）。 */
    object PlainZipWriter {
        fun build(entries: Map<String, ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            val central = ByteArrayOutputStream()
            val offsets = mutableListOf<Pair<String, Int>>()

            for ((name, data) in entries) {
                offsets += name to out.size()
                val comp = deflate(data)
                val crc = CRC32().apply { update(data) }.value.toInt()
                val nb = name.toByteArray(Charsets.UTF_8)
                // 本地文件头：sig4 ver2 flags2 method2 time2 date2 crc4 csize4 usize4 nlen2 elen2
                out.write(le(0x04034b50)); out.write(le16(20)); out.write(le16(0))
                out.write(le16(8)); out.write(le16(0)); out.write(le16(0))
                out.write(le(crc)); out.write(le(comp.size)); out.write(le(data.size))
                out.write(le16(nb.size)); out.write(le16(0))
                out.write(nb); out.write(comp)
            }
            val cdStart = out.size()
            for ((name, off) in offsets) {
                val data = entries.getValue(name)
                val comp = deflate(data)
                val crc = CRC32().apply { update(data) }.value.toInt()
                val nb = name.toByteArray(Charsets.UTF_8)
                central.write(le(0x02014b50)); central.write(le16(20)); central.write(le16(20))
                central.write(le16(0)); central.write(le16(8)); central.write(le16(0)); central.write(le16(0))
                central.write(le(crc)); central.write(le(comp.size)); central.write(le(data.size))
                central.write(le16(nb.size)); central.write(le16(0)); central.write(le16(0))
                central.write(le16(0)); central.write(le16(0)); central.write(le(0))
                central.write(le(off))
                central.write(nb)
            }
            val cd = central.toByteArray()
            out.write(cd)
            // EOCD：sig4 disk2 cddisk2 n1 n2 cdsize4 cdoff4 comment2
            out.write(le(0x06054b50)); out.write(le16(0)); out.write(le16(0))
            out.write(le16(entries.size)); out.write(le16(entries.size))
            out.write(le(cd.size)); out.write(le(cdStart)); out.write(le16(0))
            return out.toByteArray()
        }

        fun deflate(data: ByteArray): ByteArray {
            val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            d.setInput(data); d.finish()
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!d.finished()) {
                val n = d.deflate(buf)
                if (n == 0) break
                bos.write(buf, 0, n)
            }
            d.end()
            return bos.toByteArray()
        }

        fun le(v: Int): ByteArray = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte()
        )

        fun le16(v: Int): ByteArray = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte()
        )
    }

    /** 生成 ZipCrypto 加密的 zip，用来验证解密实现。 */
    object ZipCryptoWriter {
        private val CRC_TABLE = IntArray(256) { n ->
            var c = n
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
            c
        }

        private fun crc32(crc: Int, b: Int): Int =
            (crc ushr 8) xor CRC_TABLE[(crc xor b) and 0xFF]

        fun build(entries: Map<String, ByteArray>, password: String): ByteArray {
            val out = ByteArrayOutputStream()
            val central = ByteArrayOutputStream()
            val offsets = mutableListOf<Pair<String, Int>>()

            for ((name, data) in entries) {
                offsets += name to out.size()
                val comp = PlainZipWriter.deflate(data)
                val crc = CRC32().apply { update(data) }.value.toInt()
                val encrypted = encrypt(comp, password, (crc ushr 24) and 0xFF)
                val nb = name.toByteArray(Charsets.UTF_8)

                // flags = 0x1（加密），不置 data descriptor 位，校验字节用 CRC 高位
                out.write(PlainZipWriter.le(0x04034b50)); out.write(PlainZipWriter.le16(20))
                out.write(PlainZipWriter.le16(0x1)); out.write(PlainZipWriter.le16(8))
                out.write(PlainZipWriter.le16(0)); out.write(PlainZipWriter.le16(0))
                out.write(PlainZipWriter.le(crc))
                out.write(PlainZipWriter.le(encrypted.size)); out.write(PlainZipWriter.le(data.size))
                out.write(PlainZipWriter.le16(nb.size)); out.write(PlainZipWriter.le16(0))
                out.write(nb); out.write(encrypted)
            }

            val cdStart = out.size()
            for ((name, off) in offsets) {
                val data = entries.getValue(name)
                val comp = PlainZipWriter.deflate(data)
                val crc = CRC32().apply { update(data) }.value.toInt()
                val encrypted = encrypt(comp, password, (crc ushr 24) and 0xFF)
                val nb = name.toByteArray(Charsets.UTF_8)
                central.write(PlainZipWriter.le(0x02014b50))
                central.write(PlainZipWriter.le16(20)); central.write(PlainZipWriter.le16(20))
                central.write(PlainZipWriter.le16(0x1)); central.write(PlainZipWriter.le16(8))
                central.write(PlainZipWriter.le16(0)); central.write(PlainZipWriter.le16(0))
                central.write(PlainZipWriter.le(crc))
                central.write(PlainZipWriter.le(encrypted.size)); central.write(PlainZipWriter.le(data.size))
                central.write(PlainZipWriter.le16(nb.size)); central.write(PlainZipWriter.le16(0))
                central.write(PlainZipWriter.le16(0))
                central.write(PlainZipWriter.le16(0)); central.write(PlainZipWriter.le16(0))
                central.write(PlainZipWriter.le(0))
                central.write(PlainZipWriter.le(off))
                central.write(nb)
            }
            val cd = central.toByteArray()
            out.write(cd)
            out.write(PlainZipWriter.le(0x06054b50)); out.write(PlainZipWriter.le16(0))
            out.write(PlainZipWriter.le16(0)); out.write(PlainZipWriter.le16(entries.size))
            out.write(PlainZipWriter.le16(entries.size)); out.write(PlainZipWriter.le(cd.size))
            out.write(PlainZipWriter.le(cdStart)); out.write(PlainZipWriter.le16(0))
            return out.toByteArray()
        }

        private fun encrypt(data: ByteArray, password: String, check: Int): ByteArray {
            var k0 = 0x12345678
            var k1 = 0x23456789
            var k2 = 0x34567890

            fun update(b: Int) {
                k0 = crc32(k0, b)
                k1 = (k1 + (k0 and 0xFF)) and 0xFFFFFFFF.toInt()
                k1 = (k1 * 134775813 + 1) and 0xFFFFFFFF.toInt()
                k2 = crc32(k2, (k1 ushr 24) and 0xFF)
            }
            for (ch in password.toByteArray(Charsets.UTF_8)) update(ch.toInt() and 0xFF)

            val header = ByteArray(12) { (it + 1).toByte() }
            header[11] = check.toByte()
            val plain = header + data
            val out = ByteArray(plain.size)
            for (i in plain.indices) {
                val t = ((k2 or 2) and 0xFFFF).toLong()
                val key = ((t * (t xor 1L)) ushr 8 and 0xFF).toInt()
                val p = plain[i].toInt() and 0xFF
                out[i] = (p xor key).toByte()
                update(p)
            }
            return out
        }
    }
}
