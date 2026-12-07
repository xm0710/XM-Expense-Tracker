package com.xm.expense

import com.xm.expense.domain.ReminderPlan
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 「每天几点提醒」的时间算术。
 *
 * 为什么值得单独测：闹钟一旦算错一天，用户当天就收不到提醒，
 * 而这类问题在真机上只能靠等——等到 21:30 发现没响，再怀疑一整天。
 * 这里把边界（今天还没到 / 已经过了 / 正好等于现在）全钉死。
 */
class ReminderPlanTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun at(millis: Long): LocalDateTime =
        java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()

    @Test
    fun `今天还没到点就排今天`() {
        val now = millis(2026, 12, 7, 10, 0)
        val next = ReminderPlan.nextTriggerMillis(now, 21, 30, zone)
        assertEquals(LocalDateTime.of(2026, 12, 7, 21, 30), at(next))
    }

    @Test
    fun `今天已经过点就排明天`() {
        val now = millis(2026, 12, 7, 23, 59)
        val next = ReminderPlan.nextTriggerMillis(now, 21, 30, zone)
        assertEquals(LocalDateTime.of(2026, 12, 8, 21, 30), at(next))
    }

    @Test
    fun `正好等于现在要排明天，不能立刻响一次又重复`() {
        val now = millis(2026, 12, 7, 21, 30)
        val next = ReminderPlan.nextTriggerMillis(now, 21, 30, zone)
        assertEquals(LocalDateTime.of(2026, 12, 8, 21, 30), at(next))
    }

    @Test
    fun `跨月跨年也要正确进位`() {
        val now = millis(2026, 12, 31, 23, 50)
        val next = ReminderPlan.nextTriggerMillis(now, 23, 45, zone)
        assertEquals(LocalDateTime.of(2027, 1, 1, 23, 45), at(next))
    }

    @Test
    fun `秒和纳秒被清零，不会因为毫秒导致每次都判定为已过`() {
        val now = millis(2026, 12, 7, 8, 0) + 999
        val next = ReminderPlan.nextTriggerMillis(now, 9, 0, zone)
        val dt = at(next)
        assertEquals(0, dt.second)
        assertEquals(0, dt.nano)
        assertEquals(LocalDateTime.of(2026, 12, 7, 9, 0), dt)
    }

    @Test
    fun `越界时间会被夹回合法范围`() {
        assertEquals(0, ReminderPlan.sanitizeHour(-5))
        assertEquals(23, ReminderPlan.sanitizeHour(99))
        assertEquals(0, ReminderPlan.sanitizeMinute(-1))
        assertEquals(59, ReminderPlan.sanitizeMinute(61))
    }

    @Test
    fun `展示时间固定补零`() {
        assertEquals("09:05", ReminderPlan.label(9, 5))
        assertEquals("21:30", ReminderPlan.label(21, 30))
        assertEquals("00:00", ReminderPlan.label(0, 0))
    }
}
