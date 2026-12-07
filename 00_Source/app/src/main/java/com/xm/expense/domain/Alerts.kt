package com.xm.expense.domain

/**
 * 三级提醒规则引擎。
 *
 *  黄色预警：弹性池消耗达到 70% → 娱乐额度快用完，之后网购聚餐要停。
 *  橙色预警：基础池累计连续两天超支 → 你已经透支后面几天的伙食费。
 *  红色拦截：弹性池不足 + 基础池折算日均低于保底线 + 仍要记一笔非刚需 → 强提醒二次确认。
 *
 * 为什么红灯是这三个条件而不是「基础池日均低于保底线」单独触发：
 * 非刚需本来就该走弹性池，弹性池空了规则已经拦住——单看基础池是拦不住的。
 * 真正危险的场景是「弹性池空了，用户想挪伙食费」，所以红灯必须三条件同时成立。
 */
object Alerts {

    enum class Level { NONE, YELLOW, ORANGE, RED }

    data class Alert(
        val level: Level,
        val title: String,
        val message: String
    )

    /** 弹性池黄色预警阈值（默认值；v0.5 起实际阈值取 `period.warnFlexRatio`）。 */
    const val FLEX_YELLOW_RATIO = 0.70

    /** 橙色预警需要连续超支的天数（默认值；v0.5 起实际取 `period.orangeStreakDays`）。 */
    const val ORANGE_STREAK_DAYS = 2

    /**
     * 黄色预警：弹性额度消耗达到阈值（默认 70%，可按账期配置）。
     *
     * v0.8 拆池后分三级措辞，因为「日常花完了」和「享乐也花完了」完全是两件事：
     *  1. 两池都空 → 该类消费全停；
     *  2. 日常空了但享乐还有 → 提醒「下一笔会进享乐池」，这是最容易被忽略的越档点；
     *  3. 日常用到阈值 → 常规的快用完提醒。
     */
    fun yellow(snapshot: Budget.Snapshot): Alert? {
        val daily = snapshot.daily
        val pleasure = snapshot.pleasure
        val flexTotal = daily.total + pleasure.total
        if (flexTotal <= 0L) return null
        // 账期没配置就退回默认值：老账期升级上来是 70，行为不变
        val ratio = snapshot.period.warnFlexRatio.coerceIn(1, 100) / 100.0
        return when {
            daily.remaining <= 0L && pleasure.remaining <= 0L -> Alert(
                Level.YELLOW,
                "弹性额度已用完",
                "本账期日常弹性和享乐池都花完了，网购、聚餐、加餐这类消费已全部停用。" +
                    "想继续花只能从基础伙食费里挪——那会直接压缩吃饭的钱。"
            )
            daily.remaining <= 0L -> Alert(
                Level.YELLOW,
                "日常额度用完了",
                "日常弹性池（奶茶零食这类）已经花光，还剩享乐池 " +
                    "${Money.formatYuan(pleasure.remaining)}。" +
                    "下一笔弹性消费会开始吃享乐额度——那是留给你真正想买的大件的。"
            )
            daily.usedRatio >= ratio -> Alert(
                Level.YELLOW,
                "日常额度快用完",
                "日常弹性池已用 ${(daily.usedRatio * 100).toInt()}%，" +
                    "剩 ${Money.formatYuan(daily.remaining)}。" +
                    "之后奶茶零食这类要收着点，别把享乐额度提前吃掉。"
            )
            else -> null
        }
    }

    /**
     * 橙色预警：基础池累计连续两天超支。
     *
     * 按累计口径判（见 [Budget.consecutiveOverrunDays]）：单日超但累计没超不算，
     * 那是滚动预算允许的「花之前省下来的」。
     */
    fun orange(snapshot: Budget.Snapshot, overrunDays: Int): Alert? {
        val need = snapshot.period.orangeStreakDays.coerceAtLeast(1)
        if (overrunDays < need) return null
        val over = -snapshot.todayAvailable
        return Alert(
            Level.ORANGE,
            "你已经透支后面几天的伙食费",
            "基础池连续 $overrunDays 天累计超支，已透支 ${Money.formatYuan(over)}。" +
                "照这个速度，账期结束前会不够吃。"
        )
    }

    /**
     * 红色拦截：是否需要在提交这笔非刚需支出前强提醒二次确认。
     *
     * 三个条件必须同时成立：
     *  ① 这笔是非刚需（弹性）支出；
     *  ② 弹性池余额不够扣这一笔；
     *  ③ 基础池折算日均已经低于保底吃饭线。
     *
     * @return 需要拦截时返回 Alert（level = RED），否则 null
     */
    fun redIntercept(
        snapshot: Budget.Snapshot,
        amountCents: Long,
        needType: NeedType
    ): Alert? {
        if (needType != NeedType.FLEX) return null
        if (amountCents <= 0L) return null
        // 用两个弹性池的合计余额：日常不够但享乐够，本来就不算「动到吃饭的钱」
        val flexRemaining = snapshot.flexRemaining
        if (flexRemaining >= amountCents) return null
        val floor = snapshot.period.floorDailyCents
        if (snapshot.remainingDaily >= floor) return null

        val shortage = amountCents - flexRemaining.coerceAtLeast(0L)
        return Alert(
            Level.RED,
            "这笔会动到吃饭的钱",
            "日常弹性 + 享乐池合计只剩 ${Money.formatYuan(flexRemaining.coerceAtLeast(0L))}，" +
                "还差 ${Money.formatYuan(shortage)}。" +
                "基础池折算下来每天只剩 ${Money.formatYuan(snapshot.remainingDaily)}，" +
                "已经低于保底线 ${Money.formatYuan(floor)}。" +
                "确认后这 ${Money.formatYuan(shortage)} 会从伙食费里扣，并记为一次破防。"
        )
    }

    /**
     * 一次记账前的完整评估：按严重度取最高的一条。
     * 界面只需要处理一条最高级提醒，避免三个弹窗连着砸用户。
     */
    fun evaluate(
        snapshot: Budget.Snapshot,
        overrunDays: Int,
        pendingAmountCents: Long = 0L,
        pendingNeedType: NeedType? = null
    ): Alert? {
        if (pendingNeedType != null) {
            redIntercept(snapshot, pendingAmountCents, pendingNeedType)?.let { return it }
        }
        orange(snapshot, overrunDays)?.let { return it }
        return yellow(snapshot)
    }

    /**
     * 这笔账单是否构成「打破预算事件」。
     *
     * 两种情况算破防：
     *  ① 弹性消费被迫从基础池扣（挪用伙食费）；
     *  ② 弹性两池已经花光后仍继续弹性消费（无视独立开关）。
     *
     * ⚠️ 从享乐池扣但日常还没花完，**不算破防**：v0.8 定的是「越档只提示不拦截」，
     * 既然允许用户这么记，就不能背地里给他打个破防标记——那会让月底汇总变噪音。
     *
     * 破防会在账期汇总里按类别聚合，用来给反复击穿的类别单独设月度上限。
     */
    fun isBreach(
        bill: Bill,
        snapshot: Budget.Snapshot,
        flexRemainingBefore: Long
    ): Boolean {
        if (bill.type != BillType.EXPENSE) return false
        if (bill.needType != NeedType.FLEX) return false
        if (bill.pool == Pool.BASE) return true
        return flexRemainingBefore < bill.amountCents
    }

    /** 破防原因文案（写进账单，供汇总页展示）。 */
    fun breachReason(bill: Bill, flexRemainingBefore: Long): String = when {
        bill.pool == Pool.BASE ->
            "弹性消费从基础生存池扣款，挪用了伙食费"
        flexRemainingBefore < bill.amountCents ->
            "弹性额度不足仍继续消费（差 ${Money.formatYuan(bill.amountCents - flexRemainingBefore.coerceAtLeast(0L))}）"
        else -> ""
    }
}
