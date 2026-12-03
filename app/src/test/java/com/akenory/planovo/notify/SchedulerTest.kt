package com.akenory.planovo.notify

import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.ui.DevicePrefs
import com.akenory.planovo.ui.OpenRequest
import kotlinx.datetime.LocalDate
import org.junit.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals

/** Расписание и открытие экранов по касанию (без Android). */
class SchedulerTest {
    @Test
    fun nextTimeTodayOrTomorrow() {
        val now = LocalDateTime.of(2026, 10, 9, 20, 30)
        assertEquals(LocalDateTime.of(2026, 10, 9, 21, 0), Scheduler.nextAt(now, 21 * 60))
        assertEquals(LocalDateTime.of(2026, 10, 10, 20, 0), Scheduler.nextAt(now, 20 * 60), "20:00 прошло — завтра")
        assertEquals(LocalDateTime.of(2026, 10, 10, 0, 5), Scheduler.nextAt(now, 5))
        assertEquals(LocalDateTime.of(2026, 10, 10, 20, 30), Scheduler.nextAt(now, 20 * 60 + 30), "ровно сейчас — завтра")
    }

    @Test
    fun defaultTimesFromSpec() {
        val p = DevicePrefs()
        assertEquals(21 * 60, p.timeOf(ReminderKind.ENTER_SPENDING))
        assertEquals(20 * 60, p.timeOf(ReminderKind.BIG_DAY))
        assertEquals(9 * 60, p.timeOf(ReminderKind.UNCHECKED))
        assertEquals(true, ReminderKind.entries.all { p.isOn(it) })
    }

    @Test
    fun openRequestsRoundTrip() {
        val all = listOf(OpenRequest.QuickAdd, OpenRequest.Unchecked, OpenRequest.Adjustment, OpenRequest.Home, OpenRequest.Feed(LocalDate(2026, 12, 9)))
        all.forEach { assertEquals(it, OpenRequest.parse(it.encode())) }
        assertEquals(null, OpenRequest.parse("feed:вчера"))
        assertEquals(null, OpenRequest.parse(null))
    }
}
