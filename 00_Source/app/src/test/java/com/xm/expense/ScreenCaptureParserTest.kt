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
        val nodes = listOf("支付成功", "¥1.00", "¥2.00", "¥3.00", "¥4.00")
        assertNull(
            "候选超过 ${ScreenCaptureParser.MAX_AMOUNT_CANDIDATES} 个就不可信，必须放弃",
            ScreenCaptureParser.parse(alipay, nodes)
        )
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
}
