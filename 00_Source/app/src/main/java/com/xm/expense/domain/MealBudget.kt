package com.xm.expense.domain

/**
 * 吃饭双档位：把「吃饭」这件事从三池里单独拎出来看两档价。
 *
 * 用户的问题：基础生存池只有一个总额，到了月底只看到「基础池用了 63%」，
 * 但回答不了「我这期是吃得太省还是吃超了」——63% 可能是省钱，
 * 也可能是前十天吃得好、后二十天啃馒头。两档给了参照系：
 *
 *  - **最低档**（`period.floorDailyCents`）：按这个钱吃能活，但吃不好；
 *  - **吃好档**（`period.mealTargetDailyCents`）：正常吃得好的目标价。
 *
 * ⚠️ 这里只做「对照」不做「拦截」。日均、红黄橙三条规则全都不读它，
 * 所以设错、设成 0（未启用）都不会改变任何预算行为——只是统计口径多一层。
 *
 * 只统计三餐（`c_meal`）。聚餐、加餐属于弹性池的快乐消费，
 * 混进来会让「吃饭」这个数失去意义：一顿 200 的聚餐能把整期吃饭价拉到离谱。
 */
object MealBudget {

    /** 算作「吃饭」的分类。目前分类是固定种子，先只认三餐。 */
    val MEAL_CATEGORY_IDS: Set<String> = setOf("c_meal")

    /** 某个账期的双档位配置。 */
    data class Plan(
        /** 最低档，分/天 */
        val lowestDaily: Long,
        /** 吃好档，分/天；0 = 本账期没设 */
        val targetDaily: Long,
        val totalDays: Int,
        /** 已过天数（含今天），0 = 还没开始 */
        val daysElapsed: Int
    ) {
        val enabled: Boolean get() = targetDaily > 0L && totalDays > 0

        /** 整期最低档总额 */
        val lowestTotal: Long get() = lowestDaily * totalDays

        /** 整期吃好档总额；未启用时为 0 */
        val targetTotal: Long get() = if (targetDaily > 0L) targetDaily * totalDays else 0L

        /** 到今天为止「按最低档该花多少」——按天折算，期初不会假报「吃得太省」 */
        val lowestElapsed: Long get() = lowestDaily * daysElapsed

        /** 到今天为止「按吃好档可以花多少」 */
        val targetElapsed: Long get() = targetDaily * daysElapsed

        /** 吃好档比最低档多出来的部分 = 这期可以「吃好」的浮空间 */
        val headroomTotal: Long get() = (targetTotal - lowestTotal).coerceAtLeast(0L)
    }

    enum class Band {
        /** 没配吃好档，只显示最低档 */
        DISABLED,

        /** 已花低于「按最低档该花的」——在省钱，或者吃得太将就 */
        BELOW_LOWEST,

        /** 落在最低档与吃好档之间——这是目标区间 */
        WITHIN,

        /** 超过吃好档——吃超了 */
        ABOVE_TARGET
    }

    data class Status(
        val plan: Plan,
        /** 饮食类已花（只算支出、只算本账期已发生的） */
        val spent: Long,
        /** 已花 ÷ 已过天数，向下取整 */
        val dailyAverage: Long,
        val band: Band,
        /** 一句话结论，直接能贴到界面上 */
        val summary: String
    ) {
        val isEnabled: Boolean get() = plan.enabled
        /** 距吃好档还剩多少（可为负） */
        val targetLeft: Long get() = plan.targetElapsed - spent
        /** 距最低档还剩多少（可为负） */
        val lowestLeft: Long get() = plan.lowestElapsed - spent
    }

    /** 从账期构造配置。日期坏掉时 totalDays = 0，一切降级但不抛异常。 */
    fun planOf(period: Period, today: String): Plan {
        val totalDays = Dates.daysInclusiveOrNull(period.startDate, period.endDate)
            ?.coerceAtLeast(1) ?: 0
        val elapsed = when {
            totalDays <= 0 -> 0
            today < period.startDate -> 0
            today > period.endDate -> totalDays
            else -> Dates.daysInclusiveOrNull(period.startDate, today)
                ?.coerceIn(1, totalDays) ?: 0
        }
        return Plan(
            lowestDaily = period.floorDailyCents.coerceAtLeast(0L),
            targetDaily = period.mealTargetDailyCents.coerceAtLeast(0L),
            totalDays = totalDays,
            daysElapsed = elapsed
        )
    }

    /**
     * 算饮食类状态。
     *
     * 过滤口径必须与 [Budget.snapshot] 一致：只要支出、只算本账期已发生的、
     * 导入的历史账单和「不计入本账期」的都不算。否则同一屏上
     * 「基础池用了多少」和「吃饭花了多少」会互相矛盾。
     */
    fun status(period: Period, bills: List<Bill>, today: String): Status {
        val plan = planOf(period, today)
        val spent = bills
            .filter {
                it.type == BillType.EXPENSE &&
                    !it.imported &&
                    !it.excludedFromPeriod &&
                    it.categoryId in MEAL_CATEGORY_IDS &&
                    it.date >= period.startDate &&
                    it.date <= today &&
                    it.date <= period.endDate
            }
            .sumOf { it.amountCents }

        val avg = if (plan.daysElapsed > 0) spent / plan.daysElapsed else 0L

        if (!plan.enabled) {
            return Status(
                plan = plan,
                spent = spent,
                dailyAverage = avg,
                band = Band.DISABLED,
                summary = if (plan.totalDays <= 0) {
                    "账期日期异常，算不出吃饭档位"
                } else {
                    "吃饭日均 ${Money.formatYuan(avg)}，未设吃好档"
                }
            )
        }

        val band = when {
            spent < plan.lowestElapsed -> Band.BELOW_LOWEST
            spent <= plan.targetElapsed -> Band.WITHIN
            else -> Band.ABOVE_TARGET
        }
        val summary = when (band) {
            Band.BELOW_LOWEST -> "比最低档省了 ${Money.formatYuan(plan.lowestElapsed - spent)}"
            Band.WITHIN -> "在最低档与吃好档之间，还能花 ${Money.formatYuan(plan.targetElapsed - spent)}"
            Band.ABOVE_TARGET -> "超出吃好档 ${Money.formatYuan(spent - plan.targetElapsed)}"
            Band.DISABLED -> ""
        }
        return Status(plan = plan, spent = spent, dailyAverage = avg, band = band, summary = summary)
    }

    /** 保存前的校验：返回 null = 通过。 */
    fun validate(lowestDaily: Long, targetDaily: Long): String? = when {
        lowestDaily < 0L || targetDaily < 0L -> "档位金额不能为负"
        targetDaily == 0L -> null // 未启用是合法状态
        targetDaily < lowestDaily ->
            "吃好档不能低于最低档，否则「吃好」比「吃饱」还便宜"
        else -> null
    }
}
