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
 */
object PageMark {

    /** 有时刻的指纹：`T|包名|方向|日期|时刻|金额`。 */
    const val TIMED = "T"

    /** 只有金额的指纹：`A|包名|方向|日期|金额`。 */
    const val AMOUNT_ONLY = "A"

    /**
     * 有时刻时的窗口期：120 秒（钱迹 `r()` 里那个 `120000`）。
     *
     * 给这么大是因为**同一页**在两分钟内重进两次（退出去看别的、又切回来）很常见，
     * 而「同包 + 同方向 + 同一个秒级时刻 + 同金额」撞车在实际消费里不可能发生。
     */
    const val WINDOW_TIMED_MS = 120_000L

    /**
     * 只有金额时的窗口期：10 秒（钱迹 `r()` 里那个 `10000`）。
     *
     * 这种指纹没有任何唯一性，窗口必须短到「只够覆盖一次页面渲染的连发几枪」。
     * 代价是同一 App 10 秒内两笔同价会被吞一笔——钱迹明确接受了这个取舍，
     * 因为没单号时，宁可少记也不要给用户两行他分不清的记录。
     */
    const val WINDOW_AMOUNT_ONLY_MS = 10_000L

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

    /** 这个指纹该用多长的窗口期。前缀自带答案，不需要额外存一列。 */
    fun windowMsOf(mark: String): Long =
        if (isTimed(mark)) WINDOW_TIMED_MS else WINDOW_AMOUNT_ONLY_MS

    /** 指纹里有没有「秒级时刻」——有就说明它足够精确，可以直接判同一笔。 */
    fun isTimed(mark: String): Boolean = mark.startsWith("$TIMED|")
}
