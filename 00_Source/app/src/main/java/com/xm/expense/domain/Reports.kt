package com.xm.expense.domain

/**
 * 报表与日历的聚合层。
 *
 * ⚠️ 口径铁律：**列表、日历、报表必须共用这里的过滤函数**。
 * 三个页面各写一套过滤，条数和金额必然对不上——这是记账应用最常见也最伤信任的 bug。
 *
 * 与三池预算的关系：这里只看「自然月 / 年」的收支事实，不碰三池；
 * 三池与日均在 [Budget] 里按账期算。两套维度并存是有意的：
 * 「这个月花了多少」是事实问题，「今天还能花多少」是预算问题。
 */
object Reports {

    /** 收支合计。结余 = 收入 − 支出。 */
    data class Totals(val income: Long, val expense: Long) {
        val balance: Long get() = income - expense
    }

    /** 序列上的一个点：日维度是 yyyy-MM-dd，月维度是 yyyy-MM。 */
    data class Point(val label: String, val income: Long, val expense: Long)

    /** 分类占比。 */
    data class CategoryStat(
        val categoryId: String,
        val amount: Long,
        val count: Int
    ) {
        val name: String get() = DefaultCategories.name(categoryId)
    }

    /** 日历格子里的一天。 */
    data class DayCell(
        val date: String,
        val day: Int,
        /** 是否属于当前月；补齐的上下月空格为 false */
        val inMonth: Boolean,
        val totals: Totals
    )

    // ---------------- 过滤 ----------------

    fun inMonth(bills: List<Bill>, ym: String): List<Bill> =
        bills.filter { Dates.yearMonthOf(it.date) == ym }

    fun inYear(bills: List<Bill>, year: String): List<Bill> =
        bills.filter { Dates.yearOf(it.date) == year }

    fun onDate(bills: List<Bill>, date: String): List<Bill> =
        bills.filter { it.date == date }

    /**
     * **计入统计的唯一口径**（v0.5 起）。
     *
     * 「不计本账期」的账单（报销、他人代付、一次性支出）钱确实出去了，所以流水里留着，
     * 但**金额和笔数都不算进合计**——否则报销一笔就等于自掏腰包两次。
     *
     * ⚠️ 任何页面都不许自己写 `filter`：三个页面各写一套，条数和金额必然对不上，
     * 这是记账应用最伤信任的 bug。所有聚合入口都从这里过。
     */
    fun countable(bills: List<Bill>): List<Bill> = bills.filter { !it.excludedFromPeriod }

    /** 计入统计的笔数。验收里「52 笔」就是它。 */
    fun count(bills: List<Bill>): Int = countable(bills).size

    /** 账期区间内的账单（含首尾）。归属以日期为准，不看 periodId。 */
    fun inPeriod(bills: List<Bill>, period: Period): List<Bill> =
        bills.filter { it.date >= period.startDate && it.date <= period.endDate }

    /**
     * 账期跨过的所有自然月（含首尾），按 yyyy-MM 升序。
     *
     * 日历在账期口径下要展示完整跨度——比如 11-20 ~ 12-19 的账期，
     * 必须能从上往下滚着看到 11 月和 12 月两张月历，而不是只显示起始月。
     * yyyy-MM 定宽，字典序即时间序，直接比字符串即可。
     */
    fun monthsOfPeriod(period: Period): List<String> {
        val start = period.startDate.take(7)
        val end = period.endDate.take(7)
        if (start.isEmpty() || end.isEmpty() || start > end) return listOfNotNull(start.ifEmpty { null })
        val out = mutableListOf<String>()
        var ym = start
        // 防御：账期数据坏了也别把循环跑飞（上界 240 个月 = 20 年）
        var guard = 0
        while (ym <= end && guard++ < 240) {
            out += ym
            ym = Dates.shiftYearMonth(ym, 1)
        }
        return out
    }

    // ---------------- 合计 ----------------

    fun totals(bills: List<Bill>): Totals {
        var income = 0L
        var expense = 0L
        for (b in countable(bills)) {
            when (b.type) {
                BillType.INCOME -> income += b.amountCents
                // 退款不是支出，也不是收入：钱退回来了，必须**冲减**支出。
                // v0.29.3 修：这里以前是 `else expense +=`，把退款也加进支出，
                // 一笔 100 的消费 + 100 的退款会显示成 200 的支出，比不记还糟。
                // 与 FloorBudget / 小组件同一口径（那两处早就是 -amount）。
                BillType.REFUND -> expense -= b.amountCents
                BillType.EXPENSE -> expense += b.amountCents
            }
        }
        return Totals(income, expense)
    }

    // ---------------- 序列 ----------------

    /**
     * 某年月的逐日序列，**缺失的日期补 0**。
     *
     * 补 0 是为了画折线图：只画有账单的那几天，折线会在没记账的日子断开，
     * 看起来像「那几天没花钱」，实际是「那几天没记账」。
     */
    fun dailySeries(bills: List<Bill>, ym: String): List<Point> {
        val byDate = inMonth(bills, ym).groupBy { it.date }
        return (1..Dates.daysInMonth(ym)).map { day ->
            val date = Dates.dayOf(ym, day)
            val t = totals(byDate[date].orEmpty())
            Point(label = date, income = t.income, expense = t.expense)
        }
    }

    /** 某年的逐月序列，12 个月补齐。 */
    fun monthlySeries(bills: List<Bill>, year: String): List<Point> {
        val byMonth = inYear(bills, year).groupBy { Dates.yearMonthOf(it.date) }
        return (1..12).map { m ->
            val ym = "%s-%02d".format(year, m)
            val t = totals(byMonth[ym].orEmpty())
            Point(label = ym, income = t.income, expense = t.expense)
        }
    }

    /**
     * 任意日期区间（含首尾）的逐日序列，**缺失的日期补 0**（v0.9.1）。
     *
     * 账期口径的报表用：账期很少恰好对齐自然月，折线必须按账期的
     * 首尾日画，否则第一天或最后一天会被切掉。
     * 调用方负责先筛好区间内的账单；起止倒挂时返回空列表（防死循环）。
     */
    fun dailySeries(bills: List<Bill>, startDate: String, endDate: String): List<Point> {
        if (endDate < startDate) return emptyList()
        val byDate = bills.groupBy { it.date }
        val points = mutableListOf<Point>()
        var d = startDate
        while (d <= endDate) {
            val t = totals(byDate[d].orEmpty())
            points += Point(label = d, income = t.income, expense = t.expense)
            d = Dates.plusDays(d, 1)
        }
        return points
    }

    // ---------------- 分类 ----------------

    /** 按分类聚合，只统计指定方向（支出 / 收入）。金额大的排前面。 */
    fun byCategory(bills: List<Bill>, type: BillType): List<CategoryStat> =
        countable(bills).filter { it.type == type }
            .groupBy { it.categoryId }
            .map { (id, list) ->
                CategoryStat(id, list.sumOf { it.amountCents }, list.size)
            }
            .sortedByDescending { it.amount }

    // ---------------- 日历 ----------------

    /**
     * 某年月的日历格子（6 行 × 7 列 = 42 格，恒定长度）。
     *
     * 恒定 42 格是刻意的：行数会变的日历翻页时整页跳动，
     * 手指点「下一月」的时候目标位置会漂。
     */
    fun monthGrid(bills: List<Bill>, ym: String): List<DayCell> {
        val offset = Dates.firstWeekdayOffset(ym)
        val days = Dates.daysInMonth(ym)
        val byDate = inMonth(bills, ym).groupBy { it.date }
        val prevYm = Dates.shiftYearMonth(ym, -1)
        val prevDays = Dates.daysInMonth(prevYm)

        val cells = mutableListOf<DayCell>()

        // 前置补齐：上个月的尾巴
        for (i in 0 until offset) {
            val day = prevDays - offset + 1 + i
            val date = Dates.dayOf(prevYm, day)
            cells += DayCell(date, day, inMonth = false, totals = Totals(0L, 0L))
        }
        // 本月
        for (day in 1..days) {
            val date = Dates.dayOf(ym, day)
            cells += DayCell(date, day, inMonth = true, totals = totals(byDate[date].orEmpty()))
        }
        // 后置补齐到 42 格
        val nextYm = Dates.shiftYearMonth(ym, 1)
        var nextDay = 1
        while (cells.size < 42) {
            val date = Dates.dayOf(nextYm, nextDay)
            cells += DayCell(date, nextDay, inMonth = false, totals = Totals(0L, 0L))
            nextDay++
        }
        return cells
    }

    // ---------------- 筛选 ----------------

    /** 报表页的筛选条件。空集合 = 不筛。 */
    data class Filter(
        val types: Set<BillType> = emptySet(),
        val needTypes: Set<NeedType> = emptySet(),
        val categoryIds: Set<String> = emptySet()
    ) {
        val isEmpty: Boolean
            get() = types.isEmpty() && needTypes.isEmpty() && categoryIds.isEmpty()

        /** 当前有多少条筛选在生效，用于漏斗图标上的角标。 */
        val activeCount: Int get() = types.size + needTypes.size + categoryIds.size
    }

    fun apply(bills: List<Bill>, filter: Filter): List<Bill> {
        if (filter.isEmpty) return bills
        return bills.filter { b ->
            (filter.types.isEmpty() || b.type in filter.types) &&
                (filter.needTypes.isEmpty() || b.needType in filter.needTypes) &&
                (filter.categoryIds.isEmpty() || b.categoryId in filter.categoryIds)
        }
    }
}
