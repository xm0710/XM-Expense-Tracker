package com.xm.expense.domain

/**
 * 屏幕文本解析：从支付 App 的「结果页」或「账单详情页」里认出一笔交易。
 *
 * 为什么要有它：通知捕获依赖用户没有关掉支付通知。现实里很多人把微信支付通知关了，
 * 那边一笔都收不到。无障碍服务能直接看到屏幕文字，补上这个缺口。
 *
 * v0.28 起多认一种页面——**账单详情页**（微信「账单详情」、支付宝「账单详情」）。
 * 原因很具体：用户反馈「自动记账经常重复、有时反应太慢」，而详情页上有一样东西
 * 结果页没有：**交易单号**。拿它当幂等键，重复问题从「靠时间窗猜」变成「靠单号判」。
 *
 * 边界（写在这里是为了让后面改代码的人别越界）：
 *  - **只在白名单包名上工作**，系统层面还用 packageNames 再限定一次；
 *  - 只认两种页：结果页（有「支付成功」这类强特征）/ 详情页（有单号 + 金额）；
 *  - **一屏只能出一笔**：金额候选超过 3 个就判定是列表页，直接放弃；
 *  - 只取金额、方向、商户、单号、时间，**不保存屏幕全文**；
 *  - 解析结果只进「待确认」，绝不自动入账。
 */
object ScreenCaptureParser {

    /**
     * 强特征：支付「结果页」才会出现的完成态文案。
     *
     * 刻意排除「交易成功」「支付成功」以外的宽泛词——支付宝账单列表每一行都有
     * 「交易成功」，拿它当特征会导致每次划列表都被当成一笔新交易。
     * 「支付成功」保留：详情页的「当前状态」也是这四个字，但那类页面还有单号，
     * 由 [ORDER_LABELS] 兜住，见下面的两段式判断。
     */
    private val SUCCESS_MARKERS = listOf(
        "支付成功", "付款成功", "支付完成", "转账成功", "收款成功", "已支付", "碰一下成功"
    )

    /** 详情页的状态文案：单独出现不算数，必须同时有单号。 */
    private val DETAIL_STATUS = listOf("支付成功", "交易成功", "付款成功", "已支付", "当前状态")

    /** 收款类文案：这几句出现时方向是收入。 */
    private val INCOME_MARKERS = listOf("收款成功", "收款到账", "已收款")

    /** 单号标签：详情页上「标签 … 值」通常是两个相邻节点。 */
    private val ORDER_LABELS = listOf("交易单号", "商户单号", "订单号", "交易订单号", "支付宝交易号")

    /** 商户标签：优先取「全称」，比标题里的简称准确。 */
    private val MERCHANT_LABELS = listOf("商户全称", "收款方全称", "商户名称", "收款方", "商户")

    /** 时间标签：详情页有精确到秒的支付时间。 */
    private val TIME_LABELS = listOf("支付时间", "交易时间", "付款时间", "创建时间")

    /** 结果页上的按钮与辅助文字，不能当商户名。 */
    private val NOISE = listOf(
        "完成", "查看详情", "返回", "确定", "知道了", "分享", "账单", "详情", "全部账单",
        "交易成功", "支付成功", "付款成功", "支付完成", "转账成功", "收款成功", "当前状态",
        "交易服务", "账单服务", "联系商家", "账单管理", "账单分类", "标签", "更多"
    )

    /**
     * 一屏金额候选上限。超过就是列表页，宁可漏捕也不抓错。
     *
     * v0.28.2 由 3 抬到 5：支付宝的结果页本身就常有三四个金额
     * （实付、优惠、余额、积分抵扣），上限 3 会把**真实的结果页**当列表页丢掉，
     * 用户端表现就是「支付宝干脆不识别」。列表页另有更硬的判据：[LIST_MARKER_FLOOR]。
     */
    const val MAX_AMOUNT_CANDIDATES = 5

    /** 一屏里出现这么多条完成态文案，就按列表页处理（结果页只该有一条）。 */
    private const val LIST_MARKER_FLOOR = 3

    /** 这些词旁边的金额不是交易额：优惠、抵扣、余额、积分…… */
    private val NOISE_AMOUNT_WORDS = listOf("优惠", "立减", "红包", "抵扣", "折扣", "余额", "积分", "满减", "省")

    data class Hit(
        val amountCents: Long,
        val kind: CaptureKind,
        val merchant: String,
        /** 命中的特征文案，用于日志与调试，不写进账本。 */
        val marker: String,
        /**
         * 交易单号（v0.28）。
         *
         * 有它就能做到「同一笔永远只进一次」——微信/支付宝的通知、结果页、详情页
         * 三条路径读到的是同一串单号，靠它对齐比靠「金额 + 商户 + 时间窗」可靠得多。
         */
        val orderNo: String = "",
        /** 详情页上读到的支付日期（yyyy-MM-dd）；结果页读不到就是空，由调用方用今天兜底。 */
        val date: String = "",
        /**
         * 详情页上读到的支付时刻（HH:mm:ss，v0.29.0）。
         *
         * 以前只读到「哪一天」，于是「消费订单的时间」永远只能是日期。
         * 微信/支付宝的详情页都写着「2026年12月10日 12:17:03」，把它读到秒，
         * 才能和通知到达时间、导入账单逐秒对上。
         */
        val time: String = "",
        /** 是否来自详情页：决定要不要按「补录历史」处理。 */
        val fromDetail: Boolean = false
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

        val orderNo = pickOrderNo(texts)
        val markerIdx = texts.indexOfFirst { t -> SUCCESS_MARKERS.any { t.contains(it) } }

        // 两段式准入：
        //  ① 结果页：有强特征 —— 老路子；
        //  ② 详情页：没有强特征，但有单号 + 状态 —— v0.28 新增（碰一碰这类页面就落在这里）。
        val fromDetail = markerIdx < 0
        if (fromDetail) {
            if (orderNo.isBlank()) return null
            if (DETAIL_STATUS.none { s -> texts.any { it.contains(s) } }) return null
        }
        val marker = if (markerIdx >= 0) {
            SUCCESS_MARKERS.first { texts[markerIdx].contains(it) }
        } else {
            DETAIL_STATUS.first { s -> texts.any { it.contains(s) } }
        }
        // 特征位置用于「取最近的金额」；详情页没有单点特征，退化成取第一个金额
        val anchor = if (markerIdx >= 0) markerIdx else 0

        // 列表页还有个更硬的判据：一屏好几条「支付成功/交易成功」，那不可能是某一笔的结果页
        val markers = texts.count { t -> SUCCESS_MARKERS.any { t.contains(it) } }
        if (markers >= LIST_MARKER_FLOOR) return null

        val amounts = texts.mapIndexedNotNull { i, t -> amountOf(t)?.let { i to it } }
        if (amounts.isEmpty()) return null
        if (amounts.size > MAX_AMOUNT_CANDIDATES) return null

        // 交易额优先：优惠/红包/余额旁边的数字不是这笔花的钱
        val realAmounts = amounts.filter { (i, _) -> !isNoiseAmount(texts[i]) }

        // 结果页取离特征最近的那个；详情页取「带负号或货币符号」的那个（账单额，
        // 不是优惠额/余额），都没有就取第一个。
        val pool = realAmounts.ifEmpty { amounts }
        val picked = if (markerIdx >= 0) {
            pool.minByOrNull { kotlin.math.abs(it.first - anchor) }!!
        } else {
            pool.firstOrNull { signedAmount(texts[it.first]) } ?: pool.first()
        }
        val cents = picked.second
        if (cents <= 0L || cents > NotificationParser.MAX_AMOUNT_CENTS) return null

        val kind = when {
            INCOME_MARKERS.any { marker.contains(it) } -> CaptureKind.INCOME
            texts.any { it.contains("退款") || it.contains("已退款") } -> CaptureKind.REFUND
            else -> CaptureKind.EXPENSE
        }

        return Hit(
            amountCents = cents,
            kind = kind,
            merchant = pickMerchant(texts, anchor, picked.first),
            marker = marker,
            orderNo = orderNo,
            date = pickDate(texts),
            time = pickTime(texts),
            fromDetail = fromDetail
        )
    }

    /** 这个节点里的金额是不是「非交易额」（优惠、红包、余额…）。 */
    private fun isNoiseAmount(text: String): Boolean =
        NOISE_AMOUNT_WORDS.any { text.contains(it) }

    /** 金额前面带减号或货币符号 —— 账单详情里「-12.00」才是交易额。 */
    private fun signedAmount(text: String): Boolean {
        val s = text.trim()
        return s.startsWith("-") || s.startsWith("−") || s.contains('¥') || s.contains('￥')
    }

    /**
     * 单号：标签与值在无障碍树里通常是两个相邻节点（「交易单号」/「45000…」），
     * 所以先找标签、再取它后面那个像单号的节点；标签和值黏在一个节点里的写法也兼容。
     */
    fun pickOrderNo(texts: List<String>): String {
        texts.forEachIndexed { i, t ->
            val label = ORDER_LABELS.firstOrNull { t.contains(it) } ?: return@forEachIndexed
            // ① 同一节点里就带值：「交易单号 4500…」
            ORDER_INLINE.find(t)?.groupValues?.getOrNull(1)?.let { return it }
            // ② 值在下一个节点
            for (j in i + 1 until minOf(i + 3, texts.size)) {
                val cand = texts[j].trim()
                if (BARE_ORDER.matches(cand)) return cand
                if (!cand.contains(label)) break
            }
        }
        return ""
    }

    private val ORDER_INLINE = Regex("""(?:交易单号|商户单号|订单号|交易订单号|支付宝交易号)\s*[:：]?\s*(\d{10,32})""")
    private val BARE_ORDER = Regex("""^\d{10,32}$""")

    /** 支付日期：`2026年12月10日 12:17:03` / `2026-12-09 19:25:44`。 */
    fun pickDate(texts: List<String>): String {
        texts.forEachIndexed { i, t ->
            val hasLabel = TIME_LABELS.any { t.contains(it) }
            val probe = if (hasLabel) listOf(t) + texts.drop(i + 1).take(2) else listOf(t)
            probe.forEach { raw ->
                DATE_YMD.find(raw)?.let { m ->
                    val y = m.groupValues[1]
                    val mo = m.groupValues[2].padStart(2, '0')
                    val d = m.groupValues[3].padStart(2, '0')
                    return "$y-$mo-$d"
                }
            }
        }
        return ""
    }

    private val DATE_YMD = Regex("""(\d{4})\s*[-年/]\s*(\d{1,2})\s*[-月/]\s*(\d{1,2})""")

    /**
     * 支付时刻：`19:25:44` / `12:17`（v0.29.0）。
     *
     * 只在「时间标签附近」或整段本身就是时间时才取，避免把页面上的倒计时、
     * 「剩余 23:59」之类的数字当成支付时间。没秒就补 `00`，宁可少精度也不要编。
     */
    fun pickTime(texts: List<String>): String {
        for ((i, t) in texts.withIndex()) {
            val near = TIME_LABELS.any { t.contains(it) }
            val probe = if (near) listOf(t) + texts.drop(i + 1).take(2) else listOf(t)
            for (raw in probe) {
                val m = TIME_HMS.find(raw) ?: continue
                val h = m.groupValues[1].padStart(2, '0')
                val mi = m.groupValues[2]
                val s = m.groupValues[3].ifBlank { "00" }
                return "$h:$mi:$s"
            }
        }
        return ""
    }

    /** 前后不能再贴数字，避免从单号、金额里截出「12:34」。 */
    private val TIME_HMS = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?::([0-5]\d))?(?!\d)""")

    /**
     * 单个文本节点是不是一个「金额」。
     *
     * 两步：
     *  ① 整个节点就是金额（`¥12.50`、`12.50元`、`12.50`、`-12.00`）；
     *  ② 节点里混了文字但带货币符号（`实付 ¥15.00`、`原价 ¥20.00`）。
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
        // v0.28.2：支付宝有些页面把金额写成「付款金额 12.00」，既没有货币符号也没「元」。
        // 这种只有**明确金额标签**才认——没标签的裸小数（版本号、时间）一律不认。
        LABEL_AMOUNT.find(s)?.let { m ->
            return Money.parseYuan(m.groupValues[1].replace(",", ""))
        }
        return null
    }

    /** 「实付 12.00」「付款金额：12.00」——标签必须是我们列出来的那几个。 */
    private val LABEL_AMOUNT = Regex(
        """^(?:实付|付款金额|支付金额|交易金额|订单金额|应付金额|共计|合计)\s*[:：]?\s*[¥￥]?\s*(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""
    )

    /** 允许前导负号：账单详情页的交易额写成 `-12.00`。 */
    private val AMOUNT_ONLY = Regex(
        """^[¥￥]?\s*-?\s*(-?\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*元?$"""
    )

    private val SYMBOL_AMOUNT = Regex(
        """[¥￥]\s*(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""
    )

    /**
     * 商户名的取法，按可靠度排队：
     *  ① 详情页的「商户全称 / 收款方全称」标签的下一个节点；
     *  ② 通知里那套「收款方：XX」；
     *  ③ 金额上方最近的一段短文本。
     */
    private fun pickMerchant(texts: List<String>, anchorIdx: Int, amountIdx: Int): String {
        texts.forEachIndexed { i, t ->
            if (MERCHANT_LABELS.any { t.contains(it) }) {
                for (j in i + 1 until minOf(i + 3, texts.size)) {
                    val cand = texts[j].trim()
                    if (cand.length !in 2..30) continue
                    if (amountOf(cand) != null) continue
                    if (NOISE.any { cand.contains(it) }) continue
                    return cand
                }
            }
        }

        NotificationParser.extractMerchant(texts.joinToString(" ")).let {
            if (it.isNotBlank()) return it
        }

        val from = minOf(amountIdx - 1, anchorIdx - 1)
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
