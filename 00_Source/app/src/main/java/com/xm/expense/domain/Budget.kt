package com.xm.expense.domain

/**
 * 三池预算引擎：到账拆分 + 滚动预算。
 *
 * 核心设计（用户定的模型）：
 *  1. 生活费到账即分三池，固定必扣池先预留、不参与日均；
 *  2. 只有基础生存池用来算「每日安全基准」，它是红线；
 *  3. 弹性快乐池是独立开关，不从基础池挪用，花光即禁此类消费；
 *  4. 滚动预算：每天有固定额度，当天没用完滚存到后面，
 *     但**不允许提前透支未来多天的额度**给单次消费。
 *
 * 与「事后推算」的区别：旧模式是花完一笔重算一遍新日均，天生容易破防——
 * 因为日均会被单次大额消费稀释成「反正还能活」。这里日基准在期初就锁死，
 * 透支会直接显示为负的今日可用，而不是把压力摊到后面。
 */
object Budget {

    /** 单个池子的状态。 */
    data class PoolState(
        val pool: Pool,
        val total: Long,
        val spent: Long
    ) {
        val remaining: Long get() = total - spent
        val usedRatio: Double get() = if (total <= 0L) 0.0 else spent.toDouble() / total
        val isExhausted: Boolean get() = remaining <= 0L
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
        val flex: PoolState get() = pool(Pool.FLEX)
        val fixed: PoolState get() = pool(Pool.FIXED)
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
     * 到账拆分校验：三池合计不得超过到账总额。
     * 返回 null 表示通过，否则返回给用户看的原因。
     */
    fun validateSplit(
        incomeCents: Long,
        fixedCents: Long,
        baseCents: Long,
        flexCents: Long
    ): String? {
        if (incomeCents <= 0L) return "到账金额必须大于 0"
        if (fixedCents < 0L || baseCents < 0L || flexCents < 0L) return "池子金额不能为负"
        val sum = fixedCents + baseCents + flexCents
        if (sum > incomeCents) {
            return "三池合计 ${Money.formatYuan(sum)} 超过到账 ${Money.formatYuan(incomeCents)}"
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
        val daysRemaining = (totalDays - daysElapsed + 1).coerceAtLeast(0)

        // 只统计「已发生」的账单：未来的日期不提前占用额度
        val spentByPool = mutableMapOf<Pool, Long>()
        for (b in bills) {
            if (b.type != BillType.EXPENSE) continue
            // 导入的是历史事实，不参与本期的预算决策（v0.4 起的口径，v0.5 保留）
            if (b.imported) continue
            // 不计本账期的（报销/垫付）不占任何池
            if (b.excludedFromPeriod) continue
            // 上界：未来的不提前扣；下界：被兜底归入相邻账期的旧账不算进本期
            if (b.date < period.startDate || b.date > today) continue
            spentByPool[b.pool] = (spentByPool[b.pool] ?: 0L) + b.amountCents
        }

        val totals = mapOf(
            Pool.FIXED to period.fixedCents,
            Pool.BASE to period.baseCents,
            Pool.FLEX to period.flexCents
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
            Pool.FLEX to PoolState(Pool.FLEX, period.flexCents, 0L)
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
            if (b.type != BillType.EXPENSE || b.pool != Pool.BASE) continue
            if (b.imported || b.excludedFromPeriod) continue
            if (b.date < period.startDate || b.date > lastDay) continue
            spentByDate[b.date] = (spentByDate[b.date] ?: 0L) + b.amountCents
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
     * 刚需 → 基础生存池；弹性 → 弹性快乐池。
     * 「强制走弹性池」是硬规则：非刚需消费永远不能默认落到基础池，
     * 用户想挪必须显式走 [Alerts.redIntercept] 的二次确认。
     */
    fun defaultPool(needType: NeedType): Pool =
        if (needType == NeedType.NEED) Pool.BASE else Pool.FLEX
}
