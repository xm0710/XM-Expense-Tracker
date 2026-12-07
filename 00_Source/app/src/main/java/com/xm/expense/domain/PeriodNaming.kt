package com.xm.expense.domain

/**
 * 账期自动命名：`N月账期`。
 *
 * 规则（文档 1.2）：
 *  1. 把起止区间里的**每一天**按自然月计数，取天数最多的那个月；
 *  2. 平局取**结束日期所在月份**；
 *  3. 单日账期取当天月份；
 *  4. 命名只是显示名，**数据归属仍以起止日期为准**——改名不影响任何流水。
 *
 * 为什么不按「起始月」或「结束月」简单取：生活费经常是 11-30 到账、12-31 用完，
 * 按起始月会叫「11月账期」，但实际花的钱几乎全在 12 月，用户会认错账。
 */
object PeriodNaming {

    /** 单次扫描的天数上限：防手滑输入 `2026-01-01 ~ 2099-12-31` 把主线程卡死。 */
    private const val MAX_SCAN_DAYS = 800

    /**
     * @return 建议名称；日期非法返回空串（调用方回退到默认名）
     */
    fun suggest(startDate: String, endDate: String): String {
        val start = Dates.parseOrNull(startDate) ?: return ""
        val end = Dates.parseOrNull(endDate) ?: return ""
        if (end.isBefore(start)) return ""

        val counts = mutableMapOf<Int, Int>()
        var cursor = start
        var guard = 0
        while (!cursor.isAfter(end) && guard < MAX_SCAN_DAYS) {
            counts[cursor.monthValue] = (counts[cursor.monthValue] ?: 0) + 1
            cursor = cursor.plusDays(1)
            guard++
        }
        if (counts.isEmpty()) return ""

        val max = counts.values.maxOrNull() ?: return ""
        val winners = counts.filterValues { it == max }.keys

        val month = if (winners.size == 1) winners.first() else end.monthValue
        return "${month}月账期"
    }

    /**
     * 这个名字是不是「自动生成」的样式。
     *
     * 用途：老版本把账期名存成了 `2026-11-30 账期`，升级时要不要改名得先判断——
     * 用户自己写的名字（如「十二月吃饭」）绝对不能动。
     */
    fun looksAuto(name: String): Boolean =
        name.isBlank() || Regex("""^\d{1,2}月账期$""").matches(name) ||
            Regex("""^\d{4}-\d{2}-\d{2} 账期$""").matches(name)
}
