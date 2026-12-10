package com.xm.expense.domain

/**
 * 支付通知解析器（纯函数，可单测）。
 *
 * 只认三个来源：微信支付、支付宝、云闪付。其它应用的通知一律丢弃——
 * 通知使用权能看到全机所有通知，越权读取是没有正当性的，能少读就少读。
 *
 * 解析不出「方向 + 金额」的通知直接返回 null，宁可漏捕也不错记：
 * 错记一笔会污染三池余额，而漏记一笔用户自己补记的成本很低。
 */
object NotificationParser {

    data class Source(val packageName: String, val label: String)

    /** 白名单：只有这些包名的通知才会被解析。 */
    val WHITELIST: List<Source> = listOf(
        Source("com.tencent.mm", "微信支付"),
        Source("com.eg.android.Alipay", "支付宝"),
        Source("com.eg.android.AlipayGphone", "支付宝"),
        Source("com.unionpay", "云闪付")
    )

    data class Parsed(
        val source: String,
        val packageName: String,
        val amountCents: Long,
        val merchant: String,
        val kind: CaptureKind,
        val title: String
    )

    /** 单笔上限：10 万元。超过基本是把订单号、余额之类的数字当成了金额。 */
    const val MAX_AMOUNT_CENTS = 10_000_000L

    private val AMOUNT_PATTERNS = listOf(
        // ¥12.50 / ￥1,234.50
        Regex("""[¥￥]\s*(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""),
        // 12元 / 12.50元 / 1,234.50 元
        // 整数金额必须认：支付宝的极简通知就是「你有一笔 12 元的支出」，不带小数也不带 ¥，
        // 早先这里要求必须有小圆点，这种通知一笔都捕不到。
        Regex("""(?<![\d.,])(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*元"""),
        // 金额 12.50 / 付款：12.50
        Regex("""(?:金额|付款|收款|消费|支出|扣款)\s*[:：]?\s*(?:[¥￥]\s*)?(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""")
    )

    private val MERCHANT_PATTERNS = listOf(
        Regex("""(?:商户|商家|收款方|收款人|付款给|收款账户)\s*[:：]?\s*([^\s，,。；;、]{2,24})"""),
        Regex("""在\s*([^\s，,。；;、]{2,24})\s*(?:消费|付款|支付|刷卡)""")
    )

    private val REFUND_WORDS = listOf("退款", "已退款", "退回", "退货")
    private val INCOME_WORDS = listOf("收款", "入账", "收入", "收到转账", "收到红包", "到账", "转入")
    private val EXPENSE_WORDS = listOf(
        "支付成功", "付款成功", "已付款", "消费", "支出", "扣款", "支付了",
        "转账给", "付款给", "已支付", "交易成功"
    )

    /**
     * 不是收支、不该进账本的动作。
     *
     * 提现是把钱从支付宝挪到银行卡，余额宝转入转出是在自己两个口袋之间搬钱。
     * 记成收入会让「本账期收入」凭空变多，三池直接失衡。
     */
    private val NOT_A_TRANSACTION = listOf(
        "提现", "转到余额宝", "转入余额宝", "余额宝转出", "还信用卡", "自动转入"
    )

    /** 发出去的红包被对方领走——是支出，但那笔钱在发红包时已经记过，不重复入账。 */
    private val RED_PACKET_CLAIMED = listOf("领取了你的", "你发的红包已被领完")

    /**
     * @param title 通知标题（Notification.EXTRA_TITLE）
     * @param text 通知正文（EXTRA_TEXT / EXTRA_BIG_TEXT / tickerText 合并）
     * @return 解析结果；来源不在白名单、方向不明、金额取不到或不合理时返回 null
     */
    fun parse(packageName: String, title: String, text: String): Parsed? {
        val source = WHITELIST.firstOrNull { it.packageName == packageName } ?: return null
        val body = listOf(title, text).filter { it.isNotBlank() }.joinToString(" ")
        if (body.isBlank()) return null

        val kind = detectKind(body) ?: return null
        val amount = extractAmount(body) ?: return null
        if (amount <= 0L || amount > MAX_AMOUNT_CENTS) return null

        return Parsed(
            source = source.label,
            packageName = packageName,
            amountCents = amount,
            merchant = extractMerchant(body),
            kind = kind,
            // 只留标题，不留正文：正文里可能有卡号尾号、订单详情
            title = title.trim().take(40)
        )
    }

    /** 方向判定：退款优先，其次看是收还是支；都认不出来就不捕。 */
    fun detectKind(body: String): CaptureKind? = when {
        // 先排掉「不是收支」的动作，否则「提现到账」会被「到账」判成收入
        NOT_A_TRANSACTION.any { body.contains(it) } -> null
        REFUND_WORDS.any { body.contains(it) } -> CaptureKind.REFUND
        // 红包单独判：措辞是「收到 XX 的红包」「你领取了 XX 的红包」，
        // 中间隔着人名，「收到红包」这种连写反而匹配不上
        body.contains("红包") && RED_PACKET_CLAIMED.none { body.contains(it) } -> CaptureKind.INCOME
        INCOME_WORDS.any { body.contains(it) } &&
            EXPENSE_WORDS.none { body.contains(it) } -> CaptureKind.INCOME
        EXPENSE_WORDS.any { body.contains(it) } -> CaptureKind.EXPENSE
        else -> null
    }

    fun extractAmount(body: String): Long? {
        for (pattern in AMOUNT_PATTERNS) {
            val raw = pattern.find(body)?.groupValues?.getOrNull(1) ?: continue
            val cleaned = raw.replace(",", "")
            Money.parseYuan(cleaned)?.let { return it }
        }
        return null
    }

    fun extractMerchant(body: String): String {
        for (pattern in MERCHANT_PATTERNS) {
            val hit = pattern.find(body)?.groupValues?.getOrNull(1)?.trim()
            if (!hit.isNullOrBlank()) return hit.take(24)
        }
        return ""
    }

    /**
     * 去重指纹。微信/支付宝在支付成功后会重复推送同一条通知，
     * 同一笔消费只靠「来源 + 金额 + 方向 + 商户」就能区分，配合时间窗足够。
     *
     * v0.28：屏幕侧能读到交易单号时，指纹改用单号（`pkg|order|单号`），
     * 这样同一笔在通知、结果页、详情页读到的三次会落到同一把键上，
     * 由 [com.xm.expense.data.Repo.insertCaptureIfNew] 直接判重，不再依赖时间窗。
     */
    fun fingerprint(packageName: String, amountCents: Long, kind: CaptureKind, merchant: String): String =
        "$packageName|$amountCents|${kind.name}|${merchant.trim()}"

    /** 带单号的指纹；单号为空时退回 [fingerprint]。 */
    fun fingerprint(
        packageName: String,
        amountCents: Long,
        kind: CaptureKind,
        merchant: String,
        orderNo: String
    ): String = if (orderNo.isBlank()) {
        fingerprint(packageName, amountCents, kind, merchant)
    } else {
        "$packageName|order|$orderNo"
    }
}
