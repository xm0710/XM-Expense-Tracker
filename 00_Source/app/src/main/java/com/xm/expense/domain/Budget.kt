package com.xm.expense.domain

/**
 * 四池预算引擎：到账拆分 + 滚动预算。
 *
 * 核心设计（用户定的模型）：
 *  1. 生活费到账即分池，固定必扣池先预留、不参与日均；
 *  2. 只有基础生存池用来算「每日安全基准」，它是红线；
 *  3. 日常弹性池与弹性享乐池各自独立总额、不摊日均；
 *     日常花光了才轮到享乐——这是**提示**不是拦截（v0.8 明确选方案 B）；
 *  4. 滚动预算：每天有固定额度，当天没用完滚存到后面，
 *     但**不允许提前透支未来多天的额度**给单次消费。
 *
 * 与「事后推算」的区别：旧模式是花完一笔重算一遍新日均，天生容易破防——
 * 因为日均会被单次大额消费稀释成「反正还能活」。这里日基准在期初就锁死，
 * 透支会直接显示为负的今日可用，而不是把压力摊到后面。
 */
object Budget {

    /**
     * 全部池子的固定顺序：界面按这个顺序展示，四处口径必须一致。
     *
     * 顺序就是消耗顺序：基础生存 → 日常弹性 → 弹性享乐 → 固定必扣。
     * 固定必扣排在最后，因为它不是「可花的钱」，是账期初就锁定的支出。
     */
    val ORDER: List<Pool> = listOf(Pool.BASE, Pool.DAILY, Pool.PLEASURE, Pool.FIXED)

    /** 单个池子的状态。 */
    data class PoolState(
        val pool: Pool,
        val total: Long,
        /** 已消耗：支出为正、退款为负。允许为负——退回的比花出去的还多。 */
        val spent: Long
    ) {
        val remaining: Long get() = total - spent
        val usedRatio: Double
            get() = if (total <= 0L) 0.0 else (spent.toDouble() / total).coerceIn(0.0, 1.0)
        val isExhausted: Boolean get() = remaining <= 0L

        /** 退款把池子填回去、超过总额了。界面要说明一句，不能装作没发生。 */
        val isOverRefunded: Boolean get() = spent < 0L
    }

    /**
     * 某个账期在「今天」的完整快照，界面与规则引擎共用同一份口径。
     *
     * ⚠️ 列表与统计必须共用同一个过滤口径（按账单发生日 + 账期区间），
     * 否则页面上的条数和金额对不上。
     */
    data class Snapshot(
        val period: Period,
        /** 账期总天数（含首尾） */
        val totalDays: Int,
        /** 已过天数（含今天）；今天早于起始日时为 0 */
        val daysElapsed: Int,
        /** 剩余天数（含今天）；今天晚于结束日时为 0 */
        val daysRemaining: Int,
        /** 每日安全基准 = 基础池 ÷ 总天数，期初锁定，不随消费变化 */
        val baseDaily: Long,
        /** 累计应得额度（滚动预算的「收入侧」） */
        val cumulativeAllowance: Long,
        /** 累计已花（仅基础池，仅统计到今天） */
        val cumulativeSpent: Long,
        /** 今日可用 = 累计应得 - 累计已花。可能为负，负值就是已透支的部分 */
        val todayAvailable: Long,
        /** 剩余日均 = 基础池余额 ÷ 剩余天数，用于和保底线比较 */
        val remainingDaily: Long,
        val pools: Map<Pool, PoolState>
    ) {
        fun pool(p: Pool): PoolState = pools.getValue(p)
        val base: PoolState get() = pool(Pool.BASE)
        val fixed: PoolState get() = pool(Pool.FIXED)
        val daily: PoolState get() = pool(Pool.DAILY)
        val pleasure: PoolState get() = pool(Pool.PLEASURE)

        /** 两个弹性池合计剩余，首页「还能随手花多少」用它。 */
        val flexRemaining: Long get() = daily.remaining + pleasure.remaining
    }

    /**
     * 累计应得额度。
     *
     * 用 `base * elapsed / total` 而不是 `baseDaily * elapsed`：
     * 后者会因为整数除法丢掉的余数，让最后一天也凑不满基础池总额。
     * 按比例算，最后一天的应得恰好等于基础池全额，一分钱不差。
     */
    fun cumulativeAllowance(baseCents: Long, totalDays: Int, daysElapsed: Int): Long {
        if (totalDays <= 0 || daysElapsed <= 0 || baseCents <= 0L) return 0L
        val e = daysElapsed.coerceAtMost(totalDays)
        return baseCents * e / totalDays
    }

    /** 每日安全基准（展示用，向下取整）。 */
    fun baseDaily(baseCents: Long, totalDays: Int): Long =
        if (totalDays <= 0) 0L else baseCents / totalDays

    /** 剩余日均（展示与保底线比较用，向下取整）。 */
    fun remainingDaily(baseRemaining: Long, daysRemaining: Int): Long =
        if (daysRemaining <= 0) 0L else baseRemaining / daysRemaining

    /**
     * 到账拆分校验：四池合计不得超过到账总额。
     * 返回 null 表示通过，否则返回给用户看的原因。
     */
    fun validateSplit(
        incomeCents: Long,
        fixedCents: Long,
        baseCents: Long,
        dailyCents: Long,
        pleasureCents: Long
    ): String? {
        if (incomeCents <= 0L) return "到账金额必须大于 0"
        if (fixedCents < 0L || baseCents < 0L || dailyCents < 0L || pleasureCents < 0L) {
            return "池子金额不能为负"
        }
        val sum = fixedCents + baseCents + dailyCents + pleasureCents
        if (sum > incomeCents) {
            return "四池合计 ${Money.formatYuan(sum)} 超过到账 ${Money.formatYuan(incomeCents)}"
        }
        if (baseCents <= 0L) return "基础生存池必须大于 0，否则算不出日均"
        return null
    }

    /**
     * 计算账期快照。
     *
     * @param bills 该账期内的全部账单（调用方保证已按 periodId 过滤）
     * @param today 今天（yyyy-MM-dd）
     *
     * ⚠️ 绝不抛异常。账期日期一旦是坏数据（历史版本写进去的），
     * 这里抛一次就等于 App 启动即崩。宁可返回一个「降级快照」，
     * 让界面显示异常并引导用户修掉，也不要让整个应用起不来。
     */
    fun snapshot(period: Period, bills: List<Bill>, today: String): Snapshot {
        val totalDays = Dates.daysInclusiveOrNull(period.startDate, period.endDate)
            ?.coerceAtLeast(1) ?: return degraded(period)

        val daysElapsed = when {
            today < period.startDate -> 0
            today > period.endDate -> totalDays
            else -> Dates.daysInclusiveOrNull(period.startDate, today)?.coerceIn(1, totalDays) ?: 0
        }
        // 剩余天数 = 总天数 − 已过天数（v0.9 口径，用户拍板）。
        // 旧口径 `+1` 把今天也算进剩余，33 天账期过 8 天会算出 26 天，
        // 日均被摊薄——但今天的钱已经在「已过」里算过一遍了，再占一次等于重复计。
        // 今天还能花多少由 todayAvailable 单独回答，不依赖这个数。
        val daysRemaining = (totalDays - daysElapsed).coerceAtLeast(0)

        // 只统计「已发生」的账单：未来的日期不提前占用额度
        val spentByPool = mutableMapOf<Pool, Long>()
        for (b in bills) {
            // 收入只是事实，不进任何池
            if (b.type == BillType.INCOME) continue
            // 导入的是历史事实，不参与本期的预算决策（v0.4 起的口径，v0.5 保留）
            if (b.imported) continue
            // 不计本账期的（报销/垫付）不占任何池
            if (b.excludedFromPeriod) continue
            // 上界：未来的不提前扣；下界：被兜底归入相邻账期的旧账不算进本期
            if (b.date < period.startDate || b.date > today) continue
            // 退款是负支出：把额度退回它指向的池子
            // （没匹配上原单的，写入时已归到享乐池）
            val delta = when (b.type) {
                BillType.EXPENSE -> b.amountCents
                BillType.REFUND -> -b.amountCents
                BillType.INCOME -> 0L
            }
            spentByPool[b.pool] = (spentByPool[b.pool] ?: 0L) + delta
        }

        val totals = mapOf(
            Pool.FIXED to period.fixedCents,
            Pool.BASE to period.baseCents,
            Pool.DAILY to period.dailyCents,
            Pool.PLEASURE to period.pleasureCents
        )
        val pools = totals.mapValues { (pool, total) ->
            PoolState(pool, total, spentByPool[pool] ?: 0L)
        }

        val baseSpent = pools.getValue(Pool.BASE).spent
        val allowance = cumulativeAllowance(period.baseCents, totalDays, daysElapsed)
        val baseRemaining = pools.getValue(Pool.BASE).remaining

        return Snapshot(
            period = period,
            totalDays = totalDays,
            daysElapsed = daysElapsed,
            daysRemaining = daysRemaining,
            baseDaily = baseDaily(period.baseCents, totalDays),
            cumulativeAllowance = allowance,
            cumulativeSpent = baseSpent,
            todayAvailable = allowance - baseSpent,
            remainingDaily = remainingDaily(baseRemaining, daysRemaining),
            pools = pools
        )
    }

    /**
     * 降级快照：账期日期不可用时返回。
     *
     * 池子金额照常给（那是库里真实的钱），但天数类指标全部归零——
     * 「剩 0 天」「日均 ¥0.00」本身就是最直白的异常信号，
     * 界面上会配合 [Period.hasUsableDates] 显示「账期日期异常，请重建」。
     */
    private fun degraded(period: Period): Snapshot {
        val pools = mapOf(
            Pool.FIXED to PoolState(Pool.FIXED, period.fixedCents, 0L),
            Pool.BASE to PoolState(Pool.BASE, period.baseCents, 0L),
            Pool.DAILY to PoolState(Pool.DAILY, period.dailyCents, 0L),
            Pool.PLEASURE to PoolState(Pool.PLEASURE, period.pleasureCents, 0L)
        )
        return Snapshot(
            period = period,
            totalDays = 0,
            daysElapsed = 0,
            daysRemaining = 0,
            baseDaily = 0L,
            cumulativeAllowance = 0L,
            cumulativeSpent = 0L,
            todayAvailable = 0L,
            remainingDaily = 0L,
            pools = pools
        )
    }

    /**
     * 逐日累计超支天数（以今天结尾的连续天数）。
     *
     * 口径说明：看的是**累计已花 vs 累计应得**，不是「单日是否超过日均」。
     * 滚动预算本来就允许某天多花（花的是之前省下来的），按单日判会天天误报；
     * 按累计判，只有真的把后面的额度吃掉了才算超支。
     *
     * 退款按负数计：退回伙食费的那天，累计支出往下走，这是对的。
     *
     * @return 连续超支天数；0 = 当前没有超支；日期坏掉时同样返回 0（不抛异常）
     */
    fun consecutiveOverrunDays(period: Period, bills: List<Bill>, today: String): Int {
        if (today < period.startDate) return 0
        val totalDays = Dates.daysInclusiveOrNull(period.startDate, period.endDate)
            ?.coerceAtLeast(1) ?: return 0
        val lastDay = if (today > period.endDate) period.endDate else today
        val days = Dates.daysInclusiveOrNull(period.startDate, lastDay) ?: return 0

        val spentByDate = mutableMapOf<String, Long>()
        for (b in bills) {
            if (b.pool != Pool.BASE) continue
            if (b.imported || b.excludedFromPeriod) continue
            if (b.date < period.startDate || b.date > lastDay) continue
            val delta = when (b.type) {
                BillType.EXPENSE -> b.amountCents
                BillType.REFUND -> -b.amountCents
                BillType.INCOME -> 0L
            }
            if (delta == 0L) continue
            spentByDate[b.date] = (spentByDate[b.date] ?: 0L) + delta
        }

        var cumulative = 0L
        var streak = 0
        for (i in 0 until days) {
            val date = Dates.plusDaysOrNull(period.startDate, i) ?: break
            cumulative += spentByDate[date] ?: 0L
            val allowance = cumulativeAllowance(period.baseCents, totalDays, i + 1)
            streak = if (cumulative > allowance) streak + 1 else 0
        }
        return streak
    }

    /**
     * 一笔账单默认从哪个池扣。
     *
     * 刚需 → 基础生存池；弹性 → 日常弹性池（先花日常那一档）。
     * 弹性要落到享乐池必须由用户显式选——它是最后一档，不该被默认消费闯进去。
     */
    fun defaultPool(needType: NeedType): Pool =
        if (needType == NeedType.NEED) Pool.BASE else Pool.DAILY

    /**
     * 这次消费能不能动享乐池（v0.8 方案 B：只提示，不拦截）。
     *
     * @return null = 不该有提示；非 null = 界面要显示这句黄条
     */
    fun pleasureHint(snap: Snapshot): String? {
        if (snap.pleasure.total <= 0L) return null
        val dailyLeft = snap.daily.remaining
        val baseLeft = snap.base.remaining
        if (dailyLeft <= 0L && baseLeft <= 0L) return null
        return buildString {
            append("日常额度还没花完")
            if (dailyLeft > 0L) append("（日常弹性剩 ${Money.formatYuan(dailyLeft)}）")
            if (baseLeft > 0L) append("，基础生存剩 ${Money.formatYuan(baseLeft)}")
            append("。享乐池是最后一档，建议先花前面的")
        }
    }
}
