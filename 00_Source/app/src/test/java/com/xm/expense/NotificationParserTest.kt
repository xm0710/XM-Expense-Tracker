package com.xm.expense

import com.xm.expense.domain.CaptureKind
import com.xm.expense.domain.NotificationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 通知解析器：漏捕可以忍，错记不能忍。 */
class NotificationParserTest {

    private val wechat = "com.tencent.mm"
    private val alipay = "com.eg.android.Alipay"

    @Test
    fun `微信付款成功 - 支出`() {
        val r = NotificationParser.parse(wechat, "微信支付", "你已成功付款给 瑞幸咖啡 ¥12.50")
        assertEquals(CaptureKind.EXPENSE, r?.kind)
        assertEquals(1250L, r?.amountCents)
        assertEquals("瑞幸咖啡", r?.merchant)
        assertEquals("微信支付", r?.source)
    }

    @Test
    fun `支付宝付款成功 - 支出`() {
        val r = NotificationParser.parse(alipay, "支付宝", "付款成功 25.00元 收款方 食堂")
        assertEquals(CaptureKind.EXPENSE, r?.kind)
        assertEquals(2500L, r?.amountCents)
        assertEquals("食堂", r?.merchant)
    }

    @Test
    fun `收款到账 - 收入`() {
        val r = NotificationParser.parse(wechat, "微信支付", "收款到账 100.00元")
        assertEquals(CaptureKind.INCOME, r?.kind)
        assertEquals(10000L, r?.amountCents)
    }

    @Test
    fun `退款优先于收支判定`() {
        val r = NotificationParser.parse(alipay, "支付宝", "退款成功 12.50元")
        assertEquals(CaptureKind.REFUND, r?.kind)
        assertEquals(1250L, r?.amountCents)
    }

    @Test
    fun `非白名单包名一律不解析`() {
        assertNull(NotificationParser.parse("com.ss.android.ugc.aweme", "抖音", "支付成功 ¥12.50"))
        assertNull(NotificationParser.parse("com.android.mms", "短信", "消费 12.50元"))
    }

    @Test
    fun `没有金额就不捕`() {
        assertNull(NotificationParser.parse(wechat, "微信支付", "支付成功"))
    }

    @Test
    fun `方向不明就不捕`() {
        // 只有金额，认不出是收还是支
        assertNull(NotificationParser.parse(wechat, "微信支付", "¥12.50"))
    }

    @Test
    fun `金额过大视为误判`() {
        assertNull(NotificationParser.parse(wechat, "微信支付", "支付成功 ¥999999.00"))
    }

    @Test
    fun `千分位金额`() {
        val r = NotificationParser.parse(wechat, "微信支付", "支付成功 ¥1,234.50")
        assertEquals(123450L, r?.amountCents)
    }

    @Test
    fun `金额前缀写法`() {
        val r = NotificationParser.parse(wechat, "微信支付", "消费金额：45.6")
        assertEquals(4560L, r?.amountCents)
    }

    @Test
    fun `在商户消费 - 提取商户`() {
        val r = NotificationParser.parse(wechat, "微信支付", "在星巴克消费 32.00元")
        assertEquals("星巴克", r?.merchant)
        assertEquals(3200L, r?.amountCents)
    }

    @Test
    fun `标题只留前 40 字且不存正文`() {
        val longTitle = "微信支付凭证".repeat(20)
        val r = NotificationParser.parse(wechat, longTitle, "支付成功 ¥1.00")
        assertEquals(40, r?.title?.length)
    }

    @Test
    fun `同一笔消费的指纹稳定`() {
        val a = NotificationParser.fingerprint(wechat, 1250L, CaptureKind.EXPENSE, "瑞幸咖啡")
        val b = NotificationParser.fingerprint(wechat, 1250L, CaptureKind.EXPENSE, " 瑞幸咖啡 ")
        assertEquals(a, b)
        val c = NotificationParser.fingerprint(wechat, 1251L, CaptureKind.EXPENSE, "瑞幸咖啡")
        assertEquals(false, a == c)
    }

    @Test
    fun `白名单只有支付类应用`() {
        val packages = NotificationParser.WHITELIST.map { it.packageName }
        assertEquals(
            listOf(
                "com.tencent.mm",
                "com.eg.android.Alipay",
                "com.eg.android.AlipayGphone",
                "com.unionpay"
            ),
            packages
        )
    }

    // ---------------- 补强：整数金额 / 红包 / 提现 ----------------

    @Test
    fun `支付宝整数金额的通知能捕到`() {
        // 「你有一笔 12 元的支出」：没有小圆点、没有 ¥ 符号。
        // 早先金额正则要求必须带 .xx，这类通知一笔都捕不到。
        val r = NotificationParser.parse(alipay, "支付宝", "你有一笔12元的支出")
        assertEquals(CaptureKind.EXPENSE, r?.kind)
        assertEquals(1200L, r?.amountCents)
    }

    @Test
    fun `收到红包算收入`() {
        // 措辞是「你领取了 XX 的红包」，中间隔着人名，「收到红包」连写匹配不上
        val r = NotificationParser.parse(wechat, "微信支付", "你领取了小明的红包 ¥5.00")
        assertEquals(CaptureKind.INCOME, r?.kind)
        assertEquals(500L, r?.amountCents)
    }

    @Test
    fun `自己发的红包被领走不重复入账`() {
        // 发红包那一刻已经记过一笔支出，被领走再记一次就是重复
        assertNull(NotificationParser.parse(wechat, "微信支付", "小明领取了你的红包 ¥20.00"))
    }

    @Test
    fun `提现与余额宝内部划转不算收支`() {
        // 把钱从支付宝挪到银行卡，既不是消费也不是收入；
        // 「提现到账」里有个「到账」，不先排除就会被判成收入
        assertNull(NotificationParser.parse(alipay, "支付宝", "提现到账 100.00元"))
        assertNull(NotificationParser.parse(alipay, "支付宝", "转入余额宝 50.00元"))
    }

    @Test
    fun `还款通知不算消费`() {
        // 还信用卡是还过去的账，不是新的消费，记进来会让本期支出虚高
        assertNull(NotificationParser.parse(alipay, "支付宝", "还信用卡成功 ¥500.00"))
    }
}
