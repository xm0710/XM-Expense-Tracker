package com.xm.expense.domain

/**
 * 页面指纹（v0.29.1）——借自钱迹 v4.5.6 的 `billMark`。
 *
 * 为什么需要它：v0.29.0 之前，同一页被读几次就落几条待核对，全靠「单号唯一索引」
 * 和「90 秒同金额」在**入库时**兜。可这两个都是「事后比内容」——
 * 单号读不到（结果页、支付宝部分页面）时没有硬键，90 秒又会误吞同价的两笔真消费。
 *
 * 钱迹的做法更早一层：在**读屏那一刻**就给这一页算一个指纹，
 * 同一个指纹在窗口期内再出现，直接判定「这页刚才已经读过了」，连解析结果都不入库。
 * 它的指纹（`SelectToSpeakService#p`）是
 * `窗口代次 + 来源包 + 收支方向 + 页面时间文本(没有就退回金额)`；
 * 窗口期分两档（`SelectToSpeakService#r`）：有时间的 120 秒、只有金额的 10 秒。
 *
 * 我们照这个骨架，但把「时间文本」换成归一化后的 `yyyy-MM-dd + HH:mm:ss`，
 * 并且在判定时**让单号优先**（见 [com.xm.expense.data.Repository.insertCaptureIfNew]）：
 * 两个不同单号落在同一指纹上，说明是两笔真消费，指纹让位给硬凭据。
 * 钱迹没有单号概念，所以它只能一路软判、最后弹窗让用户裁决。
 *
 * v0.31 改口径（用户反馈「每次打开微信最近的一笔都要被重新记录一次」）：
 * 钱迹那套「窗口期」只挡得住两分钟内的重读。读不到日期的页面（支付成功页、
 * 微信会话列表里「已支付¥12.00」那一行）用的日期是**今天兜底**的，隔一天日期段就变了；
 * 隔半小时再打开一次，窗口期也早就过了。现在改成 [sameReading]：**不看日期、
 * 不看隔了多久、时刻只认到分钟**——同一页再看几遍都只算一笔。
 */
object PageMark {

    /** 有时刻的指纹：`T|包名|方向|日期|时刻|金额`。 */
    const val TIMED = "T"

    /** 只有金额的指纹：`A|包名|方向|日期|金额`。 */
    const val AMOUNT_ONLY = "A"

    /**
     * 算这一页的指纹。
     *
     * @param date 生效日期（`yyyy-MM-dd`）。调用方传的是**最终写库的那个日期**
     *   （结果页读不到日期时由今天兜底），保证连发几枪算出来的是同一个串。
     * @param time `HH:mm:ss`；空 = 这一页没有时刻（结果页常见）。
     */
    fun of(
        pkg: String,
        kind: CaptureKind,
        amountCents: Long,
        date: String,
        time: String
    ): String = if (time.isBlank()) {
        "$AMOUNT_ONLY|$pkg|${kind.name}|$date|$amountCents"
    } else {
        "$TIMED|$pkg|${kind.name}|$date|$time|$amountCents"
    }

    /** 指纹里有没有「秒级时刻」——有就说明它足够精确，可以直接判同一笔。 */
    fun isTimed(mark: String): Boolean = mark.startsWith("$TIMED|")

    /**
     * 「同一次读数」判定（v0.31）：这两张指纹说的是不是**同一笔的同一页**。
     *
     * 三条：
     *  1. 同包、同方向、同金额——不同 App / 不同方向 / 不同数额不可能是同一页；
     *  2. **日期不参与**：读不到日期的页面（支付成功页、「已支付¥12.00」的会话预览）
     *     日期段是「今天」兜底的，隔天再打开就变了，可那明明是同一笔；
     *  3. **时刻只认到分钟**：详情页写着 `12:17:03`，会话列表里是 `12:17`（补成 `12:17:00`），
     *     它们是同一个时刻的两种写法。有一边压根没有时刻（结果页）也不算冲突。
     *
     * 两笔真同价消费怎么分开：详情页带单号（硬凭据，单号不同就放行），
     * 或者两边的时刻落在不同的分钟。
     */
    fun sameReading(a: String, b: String): Boolean {
        val pa = parts(a) ?: return false
        val pb = parts(b) ?: return false
        if (pa.pkg != pb.pkg || pa.kind != pb.kind || pa.amount != pb.amount) return false
        if (pa.time.isNotEmpty() && pb.time.isNotEmpty()) {
            return pa.time.take(5) == pb.time.take(5)
        }
        return true
    }

    /**
     * 去掉日期段的内容键（v0.31）：同一条读屏读数隔天再看，只有日期段不一样。
     *
     * 和 [sameReading] 的区别：这里时刻按原样比（不缩到分钟、也不跨 T/A 型），
     * 是个真正的等价关系——升级清理存量重复时按它分组才不会被「链式相等」带偏。
     */
    fun contentKey(mark: String): String {
        val p = mark.split("|")
        return when {
            p.size == 6 && p[0] == TIMED -> "${p[0]}|${p[1]}|${p[2]}|${p[4]}|${p[5]}"
            p.size == 5 && p[0] == AMOUNT_ONLY -> "${p[0]}|${p[1]}|${p[2]}|${p[4]}"
            else -> mark
        }
    }

    private class Parts(val pkg: String, val kind: String, val time: String, val amount: String)

    private fun parts(mark: String): Parts? {
        val p = mark.split("|")
        return when {
            p.size == 6 && p[0] == TIMED -> Parts(p[1], p[2], p[4], p[5])
            p.size == 5 && p[0] == AMOUNT_ONLY -> Parts(p[1], p[2], "", p[4])
            else -> null
        }
    }
}