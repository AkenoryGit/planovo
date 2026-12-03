package com.akenory.planovo.core

import com.akenory.planovo.core.calendar.RussianCalendar
import com.akenory.planovo.core.calendar.WorkCalendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Число рабочих дней по месяцам сверено с официальными производственными календарями. */
class RussianCalendarTest {
    private val ru = WorkCalendar(RussianCalendar.days)

    private fun workdays(year: Int): List<Int> = (1..12).map { m ->
        val ym = YearMonth(year, m)
        (1..ym.length).count { ru.isWorkday(ym.dayClamped(it)) }
    }

    @Test
    fun year2026Has247WorkingDays() {
        assertEquals(listOf(15, 19, 21, 22, 19, 21, 23, 21, 22, 22, 20, 22), workdays(2026))
        assertEquals(247, workdays(2026).sum())
    }

    @Test
    fun year2027MatchesDecree1187() {
        assertEquals(listOf(15, 19, 22, 22, 19, 21, 22, 22, 22, 21, 20, 22), workdays(2027))
        assertTrue(ru.isWorkday(d("2027-02-20"))) // рабочая суббота
        assertFalse(ru.isWorkday(d("2027-02-22")))
        assertFalse(ru.isWorkday(d("2027-11-05")))
    }

    @Test
    fun year2028PreliminaryMovesNov4ToMonday() {
        assertFalse(ru.isWorkday(d("2028-11-06")))
        assertFalse(ru.isWorkday(d("2028-01-03")))
        assertEquals("День России", ru.nameOf(d("2028-06-12")))
    }
}
