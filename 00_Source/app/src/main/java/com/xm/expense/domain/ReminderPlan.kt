package com.xm.expense.domain

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 「每天几点提醒」的时间计算。
 *
 * 单独抽出来是为了**能在 JVM 上测**：闹钟本身要真机才能验，
 * 但「下一次该在什么时刻响」是纯算术，算错一天用户就再也收不到提醒，
 * 这种错不该只能在手机上发现。
 *
 * 一律用毫秒时间戳 + 时区，不做日期字符串拼接：
 * 22:00 这类边界一旦用字符串比大小，跨天、跨时区都会翻车。
 */
object ReminderPlan {

    /** 默认 21:30：晚饭后、睡前，正好把当天花的钱核一遍。 */
    const val DEFAULT_HOUR = 21
    const val DEFAULT_MINUTE = 30

    fun sanitizeHour(hour: Int): Int = hour.coerceIn(0, 23)

    fun sanitizeMinute(minute: Int): Int = minute.coerceIn(0, 59)

    /** `21:30`。补零，固定宽度——设置页里时间不能跳位。 */
    fun label(hour: Int, minute: Int): String =
        "%02d:%02d".format(sanitizeHour(hour), sanitizeMinute(minute))

    /**
     * 下一次触发时刻（毫秒）。
     *
     * 规则：今天这个点还没到 → 今天；已经过了（含正好等于）→ 明天。
     * 正好等于现在也算「过了」，否则闹钟设在当前这一分钟会立刻响一次，
     * 然后明天同一分钟再响——用户会以为设置重复触发了。
     */
    fun nextTriggerMillis(
        nowMillis: Long,
        hour: Int,
        minute: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        var target: ZonedDateTime = now
            .withHour(sanitizeHour(hour))
            .withMinute(sanitizeMinute(minute))
            .withSecond(0)
            .withNano(0)
        if (!target.isAfter(now)) target = target.plusDays(1)
        return target.toInstant().toEpochMilli()
    }
}
