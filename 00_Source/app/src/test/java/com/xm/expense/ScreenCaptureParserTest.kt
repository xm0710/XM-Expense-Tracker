package com.xm.expense

import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.ScreenCaptureParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 无障碍屏幕解析：宁可漏捕，也绝不把列表页的某一笔当成刚发生的消费。
 *
 * 这一组的核心不是「能不能认出来」，而是「会不会认错」——
 * 支付结果页只该出一条，账单列表页一条都不该出。
 */
class ScreenCaptureParserTest {

    private val alipay = "com.eg.android.AlipayGphone"
    private val wechat = "com.tencent.mm"

    @Test
    fun `支付宝支付结果页能认出一笔`() {
        val nodes = listOf("肯德基", "¥12.50", "支付成功", "完成")
        val hit = ScreenCaptureParser.parse(alipay, nodes)
        assertTrue("结果页应当被捕获", hit != null)
        assertEquals(1250L, hit!!.amountCents)
        assertEquals(CaptureKind.EXPENSE, hit.kind)
        assertEquals("肯德基", hit.merchant)
    }

    @Test
    fun `微信支付结果页能认出一笔`() {
        val nodes = listOf("瑞幸咖啡", "12.50", "支付成功", "查看详情")
        val hit = ScreenCaptureParser.parse(wechat, nodes)
        assertEquals(1250L, hit?.amountCents)
        assertEquals("瑞幸咖啡", hit?.merchant)
    }

    @Test
    fun `收款成功算收入`() {
        val nodes = listOf("张三", "¥5.00", "收款成功")
        val hit = ScreenCaptureParser.parse(wechat, nodes)
        assertEquals(CaptureKind.INCOME, hit?.kind)
        assertEquals(500L, hit?.amountCents)
    }

    @Test
    fun `账单列表页一条都不该出`() {
        // 列表页的关键特征：每行都是「交易成功」，没有「支付成功」这种结果态文案。
        // 早先如果把「交易成功」也当特征，划一次列表就会冒出十来条待确认。
        val nodes = listOf(
            "交易成功", "¥12.50", "肯德基",
            "交易成功", "¥8.00", "便利店",
            "交易成功", "¥3.00", "奶茶",
            "交易成功", "¥20.00", "超市"
        )
        assertNull(ScreenCaptureParser.parse(alipay, nodes))
    }

    @Test
    fun `一屏金额太多时判定为列表页并放弃`() {
        // v0.28.2 上限由 3 抬到 5：支付宝结果页本身就有 3~4 个金额（实付/优惠/余额），
        // 上限 3 会把真实结果页当列表页丢掉，那正是「支付宝不识别」的一半原因。
        val nodes = listOf("支付成功", "¥1.00", "¥2.00", "¥3.00", "¥4.00", "¥5.00", "¥6.00")
        assertNull(
            "候选超过 ${ScreenCaptureParser.MAX_AMOUNT_CANDIDATES} 个就不可信，必须放弃",
            ScreenCaptureParser.parse(alipay, nodes)
        )
    }

    @Test
    fun `支付宝结果页有四个金额时仍要认出实付那一笔`() {
        // 真实结果页：大金额 + 优惠 + 余额 + 积分抵扣，四个数字同屏。
        // 上限从 3 抬到 5、并且跳过「优惠/余额/积分」旁边的数字，才认得对。
        val nodes = listOf(
            "付款成功", "12.00", "优惠 0.50", "余额 1,234.56", "积分抵扣 ¥1.00", "完成"
        )
        val hit = ScreenCaptureParser.parse(alipay, nodes)
        assertEquals("必须取实付 12.00，不是优惠也不是余额", 1200L, hit?.amountCents)
    }

    @Test
    fun `一屏三条完成文案按列表页处理`() {
        val nodes = listOf("支付成功", "¥12.00", "支付成功", "¥8.00", "支付成功", "¥3.00")
        assertNull("多条完成态 = 列表页，不能抓", ScreenCaptureParser.parse(alipay, nodes))
    }

    @Test
    fun `没有货币符号但带金额标签也要认`() {
        // 支付宝有些页面写成「付款金额 12.00」，既没 ¥ 也没「元」
        assertEquals(1200L, ScreenCaptureParser.amountOf("付款金额 12.00"))
        assertEquals(1250L, ScreenCaptureParser.amountOf("实付：12.50"))
        assertNull("裸小数没标签不可信（版本号、时间）", ScreenCaptureParser.amountOf("2.5.0"))
    }

    @Test
    fun `非白名单应用不解析`() {
        val nodes = listOf("肯德基", "¥12.50", "支付成功")
        assertNull(ScreenCaptureParser.parse("com.ss.android.ugc.aweme", nodes))
        assertNull(ScreenCaptureParser.parse("com.android.settings", nodes))
    }

    @Test
    fun `没有金额就不捕`() {
        val nodes = listOf("肯德基", "支付成功", "完成")
        assertNull(ScreenCaptureParser.parse(alipay, nodes))
    }

    @Test
    fun `金额节点判定不认光秃秃的整数`() {
        // "12" 可能是订单号片段、期数、时间，不能当金额
        assertEquals(1250L, ScreenCaptureParser.amountOf("¥12.50"))
        assertEquals(1250L, ScreenCaptureParser.amountOf("12.50元"))
        assertEquals(1250L, ScreenCaptureParser.amountOf("12.50"))
        assertEquals(123456L, ScreenCaptureParser.amountOf("1,234.56"))
        assertEquals(1200L, ScreenCaptureParser.amountOf("12元"))
        assertNull("裸整数不可信", ScreenCaptureParser.amountOf("12"))
        assertNull(ScreenCaptureParser.amountOf("完成"))
        assertNull(ScreenCaptureParser.amountOf(""))
    }

    @Test
    fun `金额超出上限时不捕`() {
        val nodes = listOf("某商户", "¥999999.00", "支付成功")
        assertNull(ScreenCaptureParser.parse(alipay, nodes))
    }

    @Test
    fun `取离支付成功最近的那个金额`() {
        // 结果页上偶尔还会显示优惠金额、原价；离「支付成功」最近的是实付
        val nodes = listOf("原价 ¥20.00", "实付 ¥15.00", "支付成功")
        val hit = ScreenCaptureParser.parse(alipay, nodes)
        assertEquals("应取实付金额", 1500L, hit?.amountCents)
    }

    // ---------------- v0.28：账单详情页 / 碰一碰 / 单号 ----------------

    @Test
    fun `微信交易详情页能读出金额单号与真实日期`() {
        // 节点顺序照用户截图（古茗 -5.90，2026 年 12 月 10 日 12:17:03）
        val nodes = listOf(
            "古茗", "-5.90", "当前状态", "支付成功",
            "支付时间", "2026年12月10日 12:17:03",
            "商品", "一期肇庆广应店",
            "商户全称", "古茗科技集团",
            "交易单号", "4500000424202612101358810112"
        )
        val hit = ScreenCaptureParser.parse(wechat, nodes)
        assertEquals(590L, hit?.amountCents)
        assertEquals(CaptureKind.EXPENSE, hit?.kind)
        assertEquals("古茗科技集团", hit?.merchant)
        assertEquals("4500000424202612101358810112", hit?.orderNo)
        assertEquals("2026-12-10", hit?.date)
    }

    @Test
    fun `支付宝账单详情页没有结果页特征也能捕到`() {
        // 用户截图：古茗 -12.00，支付时间 2026-12-09 19:25:44，收款方全称 古茗科技集团有限公司
        // 页面上只有「交易成功」这种状态词，没有「支付成功」结果页文案。
        val nodes = listOf(
            "账单详情", "-12.00", "交易成功",
            "支付时间", "2026-12-09 19:25:44",
            "付款方式", "账户余额",
            "收款方全称", "古茗科技集团有限公司",
            "订单号", "2026120922001412345678901234"
        )
        val hit = ScreenCaptureParser.parse(alipay, nodes)
        assertEquals(1200L, hit?.amountCents)
        assertEquals("古茗科技集团有限公司", hit?.merchant)
        assertEquals("2026120922001412345678901234", hit?.orderNo)
        assertEquals("2026-12-09", hit?.date)
        assertTrue("来自详情页，要按补录处理", hit!!.fromDetail)
    }

    @Test
    fun `碰一碰页面只有碰一下成功也要能捕`() {
        val nodes = listOf(
            "碰一下成功", "¥3.50", "瑞幸咖啡",
            "交易单号", "2026121022001456789012345678"
        )
        val hit = ScreenCaptureParser.parse(alipay, nodes)
        assertEquals(350L, hit?.amountCents)
        assertEquals("2026121022001456789012345678", hit?.orderNo)
    }

    @Test
    fun `详情页没读到单号就不捕`() {
        // 没有单号 = 拿不到幂等键，捕进来只会制造重复，宁可漏
        val nodes = listOf("账单详情", "-12.00", "交易成功", "2026-12-09 19:25:44")
        assertNull(ScreenCaptureParser.parse(alipay, nodes))
    }

    @Test
    fun `账单列表页即便有状态词也不能捕`() {
        val nodes = listOf(
            "交易成功", "-12.00", "古茗",
            "交易成功", "-8.00", "便利店"
        )
        assertNull(ScreenCaptureParser.parse(alipay, nodes))
    }

    @Test
    fun `单号标签与值黏在一个节点里也认`() {
        val nodes = listOf("古茗", "-5.90", "支付成功", "交易单号：4500000424202612101358810112")
        assertEquals("4500000424202612101358810112", ScreenCaptureParser.parse(wechat, nodes)?.orderNo)
    }

    @Test
    fun `日期两种写法都归一成 yyyy-MM-dd`() {
        assertEquals("2026-12-10", ScreenCaptureParser.pickDate(listOf("支付时间", "2026年12月10日 12:17:03")))
        assertEquals("2026-12-09", ScreenCaptureParser.pickDate(listOf("2026-12-09 19:25:44")))
        assertEquals("", ScreenCaptureParser.pickDate(listOf("支付成功")))
    }}
