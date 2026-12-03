package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calendar.RussianCalendar
import com.akenory.planovo.core.calendar.WorkCalendar
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.WeekendShift
import com.akenory.planovo.core.schedule.apply
import com.akenory.planovo.core.schedule.lastNominalDate
import com.akenory.planovo.core.schedule.nominalDates
import com.akenory.planovo.core.schedule.occurrences
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleTest {

    private fun Schedule.first(start: String, n: Int) = nominalDates(d(start)).take(n).map { it.toString() }.toList()

    @Test
    fun monthlyOn31stFallsToLastDayOfShortMonths() {
        assertEquals(
            listOf("2026-10-31", "2026-11-30", "2026-12-31", "2027-01-31", "2027-02-28", "2027-03-31"),
            Schedule.MonthlyOnDay(31).first("2026-10-01", 6),
        )
        assertEquals("2028-02-29", Schedule.MonthlyOnDay(30).first("2028-02-01", 1).single())
    }

    @Test
    fun monthlyStartsFromNextMonthIfDayAlreadyPassed() {
        assertEquals(listOf("2026-11-10", "2026-12-10"), Schedule.MonthlyOnDay(10).first("2026-10-15", 2))
        assertEquals(listOf("2026-10-10", "2026-11-10"), Schedule.MonthlyOnDay(10).first("2026-10-10", 2))
    }

    @Test
    fun lastDayOfMonthIncludingLeapFebruary() {
        assertEquals(
            listOf("2028-01-31", "2028-02-29", "2028-03-31", "2028-04-30"),
            Schedule.LastDayOfMonth.first("2028-01-05", 4),
        )
    }

    @Test
    fun weeklyOnSeveralDays() {
        // Автобус: все дни, кроме понедельника. 12.10.2026 — понедельник.
        val bus = Schedule.Weekly(
            setOf(
                DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY,
            ),
        )
        assertEquals(
            listOf("2026-10-10", "2026-10-11", "2026-10-13", "2026-10-14"),
            bus.first("2026-10-10", 4),
        )
        assertEquals(
            listOf("2026-10-10", "2026-10-17", "2026-10-24"),
            Schedule.Weekly(setOf(DayOfWeek.SATURDAY)).first("2026-10-06", 3),
        )
    }

    @Test
    fun dailyAndEveryNDays() {
        assertEquals(listOf("2026-12-31", "2027-01-01"), Schedule.Daily.first("2026-12-31", 2))
        // Корм собаке раз в 45 дней.
        assertEquals(
            listOf("2026-11-24", "2027-01-08", "2027-02-22", "2027-04-08"),
            Schedule.EveryNDays(45).first("2026-11-24", 4),
        )
    }

    @Test
    fun yearlyOn29FebruaryFallsTo28InCommonYears() {
        assertEquals(
            listOf("2027-02-28", "2028-02-29", "2029-02-28"),
            Schedule.Yearly(2, 29).first("2026-10-01", 3),
        )
        assertEquals(listOf("2027-11-10", "2028-11-10"), Schedule.Yearly(11, 10).first("2026-11-11", 2))
    }

    @Test
    fun invalidSchedulesAreRejected() {
        assertFailsWith<IllegalArgumentException> { Schedule.MonthlyOnDay(0) }
        assertFailsWith<IllegalArgumentException> { Schedule.MonthlyOnDay(32) }
        assertFailsWith<IllegalArgumentException> { Schedule.Weekly(emptySet()) }
        assertFailsWith<IllegalArgumentException> { Schedule.EveryNDays(0) }
        assertFailsWith<IllegalArgumentException> { Schedule.Yearly(2, 30) }
        assertFailsWith<IllegalArgumentException> { RuleEnd.AfterCount(0) }
    }

    @Test
    fun countEndAndDifferentLastAmount() {
        // Кредит: 12 раз по 3 000, последний платёж 2 508,87.
        val r = rule(1, LOAN, rub(3_000), Schedule.MonthlyOnDay(10), "2026-11-10", RuleEnd.AfterCount(12), Money(250_887))
        val occ = r.occurrences(d("2030-01-01"))
        assertEquals(12, occ.size)
        assertEquals(d("2027-10-10"), occ.last().date)
        assertTrue(occ.last().isLast)
        assertEquals(Money(250_887), occ.last().amount)
        assertEquals(rub(3_000), occ[10].amount)
        assertEquals(d("2027-10-10"), r.lastNominalDate())
    }

    @Test
    fun dateEndIsInclusive() {
        val r = rule(1, LOAN, rub(100), Schedule.MonthlyOnDay(10), "2026-11-10", RuleEnd.OnDate(d("2027-01-10")), rub(50))
        val occ = r.occurrences(d("2030-01-01"))
        assertEquals(listOf("2026-11-10", "2026-12-10", "2027-01-10"), occ.map { it.date.toString() })
        assertEquals(rub(50), occ.last().amount)
        // Без конца последнего раза нет.
        val open = r.copy(end = RuleEnd.Never)
        val occOpen = open.occurrences(d("2027-03-31"))
        assertEquals(5, occOpen.size)
        assertTrue(occOpen.none { it.isLast })
        assertNull(open.lastNominalDate())
    }

    @Test
    fun occurrencesStopAtUntilButNotBeforeLastNeededDate() {
        val r = rule(1, LOAN, rub(100), Schedule.Daily, "2026-10-01")
        // Запас в неделю на случай сдвига с выходных.
        assertEquals(d("2026-10-17"), r.occurrences(d("2026-10-10")).last().nominalDate)
    }

    @Test
    fun weekendShiftToFridayOrMonday() {
        // 10.10.2026 — суббота.
        assertEquals(d("2026-10-09"), WeekendShift.PREVIOUS_WORKDAY.apply(d("2026-10-10")))
        assertEquals(d("2026-10-12"), WeekendShift.NEXT_WORKDAY.apply(d("2026-10-10")))
        assertEquals(d("2026-10-10"), WeekendShift.NONE.apply(d("2026-10-10")))
        // Праздник тоже нерабочий: 04.11.2026 (среда) → 03.11 или 05.11.
        val ru = WorkCalendar(RussianCalendar.days)
        assertEquals(d("2026-11-03"), WeekendShift.PREVIOUS_WORKDAY.apply(d("2026-11-04"), ru))
        assertEquals(d("2026-11-05"), WeekendShift.NEXT_WORKDAY.apply(d("2026-11-04"), ru))
        // Новогодние каникулы 2027: платёж 03.01 → 31.12.2026 тоже нерабочий (перенос) → 30.12; вперёд — 11.01.
        assertEquals(d("2026-12-30"), WeekendShift.PREVIOUS_WORKDAY.apply(d("2027-01-03"), ru))
        assertEquals(d("2027-01-11"), WeekendShift.NEXT_WORKDAY.apply(d("2027-01-03"), ru))
        // Рабочая суббота 20.02.2027 не сдвигается.
        assertEquals(d("2027-02-20"), WeekendShift.NEXT_WORKDAY.apply(d("2027-02-20"), ru))
    }

    @Test
    fun shiftedOccurrenceKeepsNominalDateAsKey() {
        val r = rule(1, LOAN, rub(100), Schedule.MonthlyOnDay(10), "2026-10-01")
            .copy(weekendShift = WeekendShift.PREVIOUS_WORKDAY)
        val first = r.occurrences(d("2026-10-31")).first()
        assertEquals(d("2026-10-10"), first.nominalDate)
        assertEquals(d("2026-10-09"), first.date)
        assertEquals(d("2026-10-09"), first.plannedDate)
    }

    @Test
    fun editsMoveChangeMarkAndSkipSingleOccurrences() {
        val r = rule(7, LOAN, rub(12_480), Schedule.MonthlyOnDay(10), "2026-10-10")
        val edits = mapOf(
            d("2026-10-10") to OccurrenceEdit(7, d("2026-10-10"), newDate = d("2026-10-14")),
            d("2026-11-10") to OccurrenceEdit(7, d("2026-11-10"), newAmount = rub(13_000), status = OpStatus.FACT),
            d("2026-12-10") to OccurrenceEdit(7, d("2026-12-10"), status = OpStatus.SKIPPED),
        )
        val occ = r.occurrences(d("2027-01-31"), edits)
        assertEquals(d("2026-10-14"), occ[0].date)
        assertEquals(d("2026-10-10"), occ[0].plannedDate)
        assertEquals(rub(12_480), occ[0].amount)
        assertEquals(rub(13_000), occ[1].amount)
        assertEquals(rub(12_480), occ[1].plannedAmount)
        assertEquals(OpStatus.FACT, occ[1].status)
        assertEquals(OpStatus.SKIPPED, occ[2].status)
        assertEquals(OpStatus.PLAN, occ[3].status)
    }

    @Test
    fun editMovingFarFutureOccurrenceIntoRangeIsIncluded() {
        val r = rule(7, LOAN, rub(100), Schedule.MonthlyOnDay(10), "2026-10-10")
        val edits = mapOf(d("2027-06-10") to OccurrenceEdit(7, d("2027-06-10"), newDate = d("2026-10-20")))
        val occ = r.occurrences(d("2026-10-31"), edits)
        assertTrue(occ.any { it.nominalDate == d("2027-06-10") && it.date == d("2026-10-20") })
    }
}
