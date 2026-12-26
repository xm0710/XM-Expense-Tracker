package com.xm.expense.domain

/**
 * 吃饭安全底线模型（v0.10 起取代多池预算）。
 *
 * 账本只有一个余额：**余额 = 到账总额 + 到账外收入 − 已计入支出**
 * （吃饭与不吃饭都从同一个余额扣）。
 *
 * 为什么有「到账外收入」（v0.32）：到账只填了生活费，但同一账期里还会记
 * 兼职、奖学金、礼金、退款之类收入账单；这些钱是真进了口袋的。以前收入一律
 * 不进余额，于是首页上方「结余 ¥168」、下方「余额 −¥279」同屏打架，
 * 还会误报「吃饭底线风险」。现在生活费仍与到账对账、不重复计，
 * 其余收入直接加到余额里——余额与结余对得上。
 * 唯一的保护区是「吃饭安全底线」：
 *
 *  - **安全底线 = 剩余天数 × 每日吃饭保底**。剩余天数含今天——今天还没过完，
 *    今天的饭钱必须留在底线里；每过完一天，底线自动降一档保底金额；
 *  - **吃饭支出不受限制**：可以消耗底线内的资金。当天吃超，直接扣余额，
 *    底线只随剩余天数动态重算；当天吃得少，省下的钱自然留在余额作缓冲，
 *    底线不减少——没有「结转」，没有「重算日均」，也就没有旧滚动预算的整套餐锁；
 *  - **非吃饭支出受底线保护**：保护开关开启时，支出后余额不许低于安全底线，
 *    会触线就风险提示、由人确认（确认后照记，钱从底线里出）；
 *  - **保护关闭时**：全部消费不校验底线、无提醒，底线数字仅作展示参考。
 *
 * 输出口径（界面与小组件统一用它）：安全底线金额、可自由支配金额（余额 − 安全底线）。
 *
 * ⚠️ 绝不抛异常。账期日期坏掉时返回降级快照（底线 0、余额按到账全额），
 * 让界面显示「日期异常」引导修复，而不是把启动路径炸掉——v0.3 的教训。
 */
object FloorBudget {

    /**
     * 算作「吃饭」的分类。
     *
     * 底线内的资金只允许这些消费自由消耗；咖啡、奶茶、饮料、聚餐、加餐
     * 都不算吃饭——它们是弹性消费，触线一样要过确认。
     */
    val MEAL_CATEGORY_IDS: Set<String> = setOf("c_meal")

    fun isMeal(categoryId: String): Boolean = categoryId in MEAL_CATEGORY_IDS

    /**
     * 「生活费」分类 id：这笔收入与账期里的「到账总额」是同一笔钱，不重复加进余额。
     * 记的生活费超过到账的部分仍按到账外收入算（很少见，但不能让钱凭空消失）。
     */
    const val ALLOWANCE_CATEGORY_ID: String = "i_allowance"

    /**
     * 某个账期在「今天」的完整快照，界面、记账弹窗、小组件共用同一份口径。
     */
    data class Snapshot(
        val period: Period,
        /** 底线保护是否开启（全局开关，关闭时只展示数字不做校验） */
        val protectEnabled: Boolean,
        /** 账期总天数（含首尾）；日期不可用为 0 */
        val totalDays: Int,
        /** 已过天数（含今天）；今天早于起始日为 0 */
        val daysElapsed: Int,
        /**
         * 剩余天数（**含今天**）：今天到账期结束还有几天要吃饭。
         * 今天晚于结束日为 0——账期过完，底线归零，余额全部可自由支配。
         */
        val daysRemaining: Int,
        /**
         * 实际用于算底线的天数（v0.29.4）：默认 = [daysRemaining]，
         * 用户可以在「本期还要吃几天」里改小（放假回家、在学校只吃 10 天）。
         * v0.31 起手填的天数**每天自动减 1**（见 [Period.floorDaysSetOn]），
         * 减到 0 就按 0 天算。
         */
        val floorDays: Int,
        /** 这个天数是用户手动定的，不是日历推算的。 */
        val floorDaysManual: Boolean,
        /** 每日吃饭保底（分/天） */
        val mealFloorDailyCents: Long,
        /**
         * 余额 = 到账总额 + 到账外收入 − 已计入支出（吃饭不吃饭都在内）。
         * 退款冲减支出；生活费收入与到账对账不重复计，其余收入（兼职/奖学金/礼金/其他）
         * 直接加进余额（v0.32）。
         */
        val balanceCents: Long,
        /** 本账期已计入的支出合计（已退款冲减）；界面展示「到账 − 支出」用这个，别用余额反推。 */
        val spentCents: Long,
        /** 到账外收入：非生活费收入 + 记的生活费中超过到账的部分（v0.32）。 */
        val extraIncomeCents: Long,
        /** 吃饭安全底线 = [floorDays] × 每日吃饭保底 */
        val safeFloorCents: Long,
        /** 可自由支配 = 余额 − 安全底线。可为负：负数就是已经动用了吃饭的钱。 */
        val freeCents: Long,
        /** 本账期已计入的吃饭支出合计（展示用） */
        val mealSpentCents: Long
    ) {
        /** 余额是否已低于安全底线（仅保护开启时有意义）。 */
        val isBelowFloor: Boolean
            get() = protectEnabled && safeFloorCents > 0L && balanceCents < safeFloorCents

        /** 整个账期按保底算的吃饭总额（展示参照）。 */
        val mealFloorTotalCents: Long
            get() = mealFloorDailyCents * totalDays

        /**
         * 每日可花（v0.28）：可自由支配 ÷ **还要吃饭的天数**（[floorDays]，v0.29.4）。
         *
         * 这是用户要的「按本账期剩余天数算」的那个数——它不是保底，而是
         * 「在不动饭钱的前提下，接下来每天还能自由花多少」。要跟保底分开看：
         * 保底管「每天饭钱留多少」，每日可花管「每天零花还能有多少」。
         * 用户手动把天数改小时，这个数跟着变大：天数少，每天能花的自然更多。
         */
        val dailyFreeCents: Long
            get() = when {
                floorDays <= 0 -> freeCents
                else -> freeCents / floorDays
            }
    }

    /**
     * 计算快照。
     *
     * 过滤口径与旧 Budget.snapshot 保持同一套纪律：
     *  - 收入分两类（v0.32）：生活费与「到账总额」对账、不重复计；
     *    其他收入（兼职/奖学金/礼金/其他收入）计入余额；记的生活费超过到账的部分也计入；
     *  - 导入的历史账单不进余额（导入的是事实不是本期的计划，
     *    要让它占余额得在导入时勾「计入余额」→ imported = false）；
     *  - 「不计入本账期」（报销/垫付）不进余额；
     *  - 只统计账期内、今天（含）之前发生的账单，未来的不提前占用。
     *
     * @param bills 该账期内全部账单（调用方保证已按 periodId 过滤）
     * @param autoFloorDaily v0.28：每日吃饭保底是否按账期自动算（见 [autoFloorRate]）
     */
    fun snapshot(
        period: Period,
        bills: List<Bill>,
        today: String,
        protectEnabled: Boolean,
        autoFloorDaily: Boolean = false
    ): Snapshot {
        val totalDays = Dates.daysInclusiveOrNull(period.startDate, period.endDate)
        if (totalDays == null || totalDays <= 0) return degraded(period, protectEnabled)

        val daysElapsed = when {
            today < period.startDate -> 0
            today > period.endDate -> totalDays
            else -> Dates.daysInclusiveOrNull(period.startDate, today)?.coerceIn(1, totalDays) ?: 0
        }
        // 剩余天数含今天：今天的饭还没吃完，饭钱必须留在底线里
        val daysRemaining = when {
            today < period.startDate -> totalDays
            today > period.endDate -> 0
            else -> Dates.daysInclusiveOrNull(today, period.endDate)?.coerceIn(1, totalDays) ?: 0
        }

        val lastCountedDay = if (today > period.endDate) period.endDate else today
        var spent = 0L
        var mealSpent = 0L
        var allowanceIncome = 0L
        var otherIncome = 0L
        for (b in bills) {
            if (b.imported) continue
            if (b.excludedFromPeriod) continue
            if (b.date < period.startDate || b.date > lastCountedDay) continue
            if (b.type == BillType.INCOME) {
                // 生活费与账期「到账」对应，不重复加；其余收入是真进账，加到余额（v0.32）
                if (b.categoryId == ALLOWANCE_CATEGORY_ID) allowanceIncome += b.amountCents
                else otherIncome += b.amountCents
                continue
            }
            // 退款冲减支出：钱退回来了，余额就回去
            val delta = when (b.type) {
                BillType.EXPENSE -> b.amountCents
                BillType.REFUND -> -b.amountCents
                BillType.INCOME -> 0L
            }
            spent += delta
            if (b.type == BillType.EXPENSE && isMeal(b.categoryId)) mealSpent += b.amountCents
        }

        // 记的生活费超过账期到账的部分也算到账外收入，避免多记的钱看不见
        val extraIncome = otherIncome + (allowanceIncome - period.incomeCents).coerceAtLeast(0L)
        val balance = (period.incomeCents + extraIncome - spent).coerceAtLeast(Long.MIN_VALUE / 2)
        val rate = if (autoFloorDaily) autoFloorRate(period, totalDays) else period.floorDailyCents
        // v0.29.4：预算用的是「还要吃几天饭」，不是「日历上还剩几天」。
        // v0.31：手填的天数**每天自动减 1**——填的是「从设定那天起还要吃几天」。
        //   设定当天（今天 = floorDaysSetOn）= N，次日 N−1 …… 减到 0 就按 0 天算。
        //   减到 0 仍算「手动」，不能把 0 当成「自动」：一回到剩余天数，底线会突然涨一大截。
        //   老数据没记设定日（setOn 为空）就当今天设的，行为与 v0.29.4 一致。
        val setOn = period.floorDaysSetOn
        val elapsedDays = if (setOn.isBlank()) 0 else
            (Dates.daysInclusiveOrNull(setOn, today)?.minus(1) ?: 0).coerceAtLeast(0)
        val manualDays = period.floorDaysOverride.takeIf { it > 0 }
            ?.let { (it - elapsedDays).coerceAtLeast(0) }
            ?.takeIf { daysRemaining > 0 }   // 账期过完 → 一律按 0 天，不是手动
        // 手动值最多算到剩余天数（填大了没有意义，天数不会变多）
        val floorDays = manualDays?.coerceAtMost(daysRemaining) ?: daysRemaining
        val floor = if (floorDays <= 0) 0L else rate * floorDays
        return Snapshot(
            period = period,
            protectEnabled = protectEnabled,
            totalDays = totalDays,
            daysElapsed = daysElapsed,
            daysRemaining = daysRemaining,
            floorDays = floorDays,
            floorDaysManual = manualDays != null,
            mealFloorDailyCents = rate,
            balanceCents = balance,
            spentCents = spent,
            extraIncomeCents = extraIncome,
            safeFloorCents = floor,
            freeCents = balance - floor,
            mealSpentCents = mealSpent
        )
    }

    /**
     * 自动保底口径（v0.28）：**本账期到账总额 ÷ 账期总天数**。
     *
     * 为什么不是「余额 ÷ 剩余天数」——那样保底 × 剩余天数恰好等于余额，
     * 可自由支配会被算成 0，等于「一分钱都不许乱花」，那是另一个功能。
     * 用「到账 ÷ 总天数」的口径：账期一开始每天多少就是多少，
     * 而底线 = 剩余天数 × 这个值，越接近月底底线越低，省下来的自然变成自由支配。
     * 想按剩余天数看「每天还能自由花多少」，用 [Snapshot.dailyFreeCents]。
     */
    fun autoFloorRate(period: Period, totalDays: Int): Long {
        if (totalDays <= 0) return period.floorDailyCents
        return (period.incomeCents / totalDays).coerceAtLeast(1L)
    }

    /**
     * 降级快照：账期日期不可用（历史坏数据）时返回。
     *
     * 余额按到账全额、底线 0——「底线 ¥0」本身就是异常信号，
     * 界面配合 [Period.hasUsableDates] 显示「账期日期异常，请重建」。
     */
    private fun degraded(period: Period, protectEnabled: Boolean): Snapshot = Snapshot(
        period = period,
        protectEnabled = protectEnabled,
        totalDays = 0,
        daysElapsed = 0,
        daysRemaining = 0,
        floorDays = 0,
        floorDaysManual = false,
        mealFloorDailyCents = period.floorDailyCents,
        balanceCents = period.incomeCents,
        spentCents = 0L,
        extraIncomeCents = 0L,
        safeFloorCents = 0L,
        freeCents = period.incomeCents,
        mealSpentCents = 0L
    )

    /**
     * 非吃饭支出的触线评估。
     *
     * @return null = 不需要确认（保护关闭 / 吃饭消费 / 支出后仍在底线之上）；
     *         非 null = 界面要弹风险确认，人确认后照记
     */
    fun checkExpense(snap: Snapshot, amountCents: Long, categoryId: String): Risk? {
        if (!snap.protectEnabled) return null
        if (amountCents <= 0L) return null
        if (isMeal(categoryId)) return null
        val floor = snap.safeFloorCents
        if (floor <= 0L) return null
        val after = snap.balanceCents - amountCents
        if (after >= floor) return null
        return Risk(
            balanceAfterCents = after,
            safeFloorCents = floor,
            alreadyBelow = snap.balanceCents < floor
        )
    }

    /**
     * 一次触线评估的结果。
     *
     * @param balanceAfterCents 记下这笔之后的余额（已经低于底线，负数如实给）
     * @param safeFloorCents 当前的安全底线
     * @param alreadyBelow true = 记这笔之前余额就已经在底线以下（每笔非吃饭都要确认）
     */
    data class Risk(
        val balanceAfterCents: Long,
        val safeFloorCents: Long,
        val alreadyBelow: Boolean
    ) {
        /** 触线缺口：这笔记完后离底线还差多少。 */
        val shortfallCents: Long
            get() = (safeFloorCents - balanceAfterCents).coerceAtLeast(0L)
    }
}
