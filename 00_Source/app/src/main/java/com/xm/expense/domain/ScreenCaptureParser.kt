package com.xm.expense.domain

/**
 * 屏幕文本解析：从支付 App 的「结果页」里认出一笔交易。
 *
 * 为什么要有它：通知捕获依赖用户没有关掉支付通知。现实里很多人把微信支付通知关了，
 * 那边一笔都收不到。无障碍服务能直接看到「支付成功」这一屏，补上这个缺口。
 *
 * 边界（写在这里是为了让后面改代码的人别越界）：
 *  - **只在白名单包名上工作**，系统层面还用 packageNames 再限定一次；
 *  - **只认结果页**：屏幕上必须出现「支付成功」这类强特征，账单列表页不触发；
 *  - **一屏只能出一笔**：金额候选超过 3 个就判定是列表页，直接放弃；
 *  - 只取金额、方向、商户，**不保存屏幕全文**；
 *  - 解析结果只进「待确认」，绝不自动入账——三池要求每笔明确刚需/弹性。
 */
object ScreenCaptureParser {

    /**
     * 强特征：支付「结果页」才会出现的完成态文案。
     *
     * 刻意排除「交易成功」——支付宝账单列表每一行都有这四个字，
     * 拿它当特征会导致每次划列表都被当成一笔新交易。
     */
    private val SUCCESS_MARKERS = listOf(
        "支付成功", "付款成功", "支付完成", "转账成功", "收款成功", "已支付"
    )

    /** 收款类文案：这几句出现时方向是收入。 */
    private val INCOME_MARKERS = listOf("收款成功", "收款到账", "已收款")

    /** 结果页上的按钮与辅助文字，不能当商户名。 */
    private val NOISE = listOf(
        "完成", "查看详情", "返回", "确定", "知道了", "分享", "账单", "详情",
        "交易成功", "支付成功", "付款成功", "支付完成", "转账成功", "收款成功"
    )

    /** 一屏金额候选上限。超过就是列表页，宁可漏捕也不抓错。 */
    const val MAX_AMOUNT_CANDIDATES = 3

    data class Hit(
        val amountCents: Long,
        val kind: CaptureKind,
        val merchant: String,
        /** 命中的特征文案，用于日志与调试，不写进账本。 */
        val marker: String
    )

    /**
     * @param packageName 当前前台包名，必须在通知白名单里
     * @param nodes 屏幕上的文本节点，按从上到下的顺序传入
     */
    fun parse(packageName: String, nodes: List<String>): Hit? {
        // 防御性再查一次：调用方（服务）已经查过，但纯函数不能依赖调用方的自觉
        if (NotificationParser.WHITELIST.none { it.packageName == packageName }) return null

        val texts = nodes.map { it.trim() }.filter { it.isNotEmpty() }
        if (texts.isEmpty()) return null

        // 找强特征所在位置
        val markerIdx = texts.indexOfFirst { t -> SUCCESS_MARKERS.any { t.contains(it) } }
        if (markerIdx < 0) return null
        val marker = SUCCESS_MARKERS.first { texts[markerIdx].contains(it) }

        // 收集金额候选
        val amounts = texts.mapIndexedNotNull { i, t ->
            amountOf(t)?.let { i to it }
        }
        if (amounts.isEmpty()) return null
        if (amounts.size > MAX_AMOUNT_CANDIDATES) return null

        // 取离特征文案最近的那个：结果页上金额就印在「支付成功」旁边
        val (amountIdx, cents) = amounts.minByOrNull { kotlin.math.abs(it.first - markerIdx) }!!
        if (cents <= 0L || cents > NotificationParser.MAX_AMOUNT_CENTS) return null

        val kind = if (INCOME_MARKERS.any { marker.contains(it) }) {
            CaptureKind.INCOME
        } else {
            CaptureKind.EXPENSE
        }

        return Hit(
            amountCents = cents,
            kind = kind,
            merchant = pickMerchant(texts, markerIdx, amountIdx),
            marker = marker
        )
    }

    /**
     * 单个文本节点是不是一个「金额」。
     *
     * 两步：
     *  ① 整个节点就是金额（`¥12.50`、`12.50元`、`12.50`）；
     *  ② 节点里混了文字但带货币符号（`实付 ¥15.00`、`原价 ¥20.00`）——
     *     结果页经常把优惠和实付并排显示，只认第 ① 种会把实付金额整个漏掉。
     *
     * 光秃秃的整数一律不认（"12" 可能是订单号片段、期数、时间），
     * 必须有货币符号、带「元」、或者写成带小数的形式。
     */
    fun amountOf(text: String): Long? {
        val s = text.trim()
        if (s.isEmpty() || s.length > 30) return null

        val whole = AMOUNT_ONLY.find(s)
        if (whole != null) {
            val num = whole.groupValues[1]
            val hasSymbol = s.contains('¥') || s.contains('￥') || s.contains('元')
            if (hasSymbol || num.contains('.')) {
                return Money.parseYuan(num.replace(",", ""))
            }
            return null
        }

        // 混排文本：只有货币符号能作为「这是金额」的凭据
        if (s.contains('¥') || s.contains('￥')) {
            SYMBOL_AMOUNT.find(s)?.let { m ->
                return Money.parseYuan(m.groupValues[1].replace(",", ""))
            }
        }
        return null
    }

    private val AMOUNT_ONLY = Regex(
        """^[¥￥]?\s*(-?\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*元?$"""
    )

    private val SYMBOL_AMOUNT = Regex(
        """[¥￥]\s*(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""
    )

    /**
     * 商户名的取法：先看结果页上有没有「收款方：XX」这类显式标签，
     * 没有就取金额上方最近的那段文字——支付结果页的排版基本是
     * 「收款方 / 金额 / 支付成功」这样的顺序。
     */
    private fun pickMerchant(texts: List<String>, markerIdx: Int, amountIdx: Int): String {
        NotificationParser.extractMerchant(texts.joinToString(" ")).let {
            if (it.isNotBlank()) return it
        }

        // 从金额位置往上找，找第一个既不是金额、也不是按钮的短文本
        val from = minOf(amountIdx - 1, markerIdx - 1)
        for (i in from downTo 0) {
            val t = texts[i]
            if (t.length !in 2..24) continue
            if (amountOf(t) != null) continue
            if (NOISE.any { t.contains(it) }) continue
            if (t.all { it.isDigit() || it == '-' || it == ':' }) continue
            return t
        }
        return ""
    }
}
