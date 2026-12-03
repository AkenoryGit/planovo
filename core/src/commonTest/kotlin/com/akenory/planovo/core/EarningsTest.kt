package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.earnedOn
import com.akenory.planovo.core.calc.earningsOn
import com.akenory.planovo.core.calc.monthlyFor
import com.akenory.planovo.core.calc.workdaysIn
import com.akenory.planovo.core.calendar.RussianCalendar
import com.akenory.planovo.core.calendar.WorkCalendar
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.Schedule
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EarningsTest {

    // Дима работает все дни, кроме понедельника; Марина — Пн–Пт без праздников.
    private val dima = Earner(
        1, "Дима",
        workdays = setOf(DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
        monthly = mapOf(YearMonth(2026, 10) to rub(120_000), YearMonth(2027, 1) to rub(100_000)),
        dailyFacts = mapOf(d("2026-10-01") to rub(3_210)),
    )
    private val marina = Earner(
        2, "Марина",
        workdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
        productionCalendar = true,
        monthly = mapOf(YearMonth(2026, 10) to rub(135_000)),
    )
    private val ru = WorkCalendar(RussianCalendar.days)

    @Test
    fun monthlyAmountCarriesForward() {
        assertEquals(rub(120_000), dima.monthlyFor(YearMonth(2026, 12)))
        assertEquals(rub(100_000), dima.monthlyFor(YearMonth(2027, 3)))
        assertNull(dima.monthlyFor(YearMonth(2026, 9)))
    }

    @Test
    fun perDayIsMonthlyDividedByWorkdays() {
        // Октябрь 2026: 31 день, понедельников 4 → 27 рабочих дней у Димы. 120 000 / 27 = 4 444,44.
        assertEquals(27, dima.workdaysIn(YearMonth(2026, 10)))
        assertEquals(Money(444_444), dima.earnedOn(d("2026-10-08")))
        assertEquals(Money.ZERO, dima.earnedOn(d("2026-10-12"))) // понедельник
        assertEquals(rub(3_210), dima.earnedOn(d("2026-10-01"))) // факт за день
        // Ноябрь 2026 у Марины: 21 будний день минус 04.11 = 20. 135 000 / 20 = 6 750.
        assertEquals(20, marina.workdaysIn(YearMonth(2026, 11), ru))
        assertEquals(rub(6_750), marina.earnedOn(d("2026-11-05"), ru))
        assertEquals(Money.ZERO, marina.earnedOn(d("2026-11-04"), ru))
        // Февраль 2027: 19 рабочих дней, суббота 20.02 рабочая, 22.02 и 23.02 — нет. 135 000 / 19 = 7 105,26.
        assertEquals(19, marina.workdaysIn(YearMonth(2027, 2), ru))
        assertEquals(Money(710_526), marina.earnedOn(d("2027-02-20"), ru))
        assertEquals(Money.ZERO, marina.earnedOn(d("2027-02-22"), ru))
        // Дима работает по своим дням, календарь ему не важен: 23.02.2027 (вторник) — рабочий.
        assertEquals(24, dima.workdaysIn(YearMonth(2027, 2), ru))
    }

    @Test
    fun earnedMinusSpent() {
        val budget = TestData.budget(
            "2026-10-05", rub(0),
            rules = listOf(rule(1, FOOD, rub(5_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10")),
        ).copy(earners = listOf(dima, marina), calendar = RussianCalendar.days)
        val f = Forecast(budget, today = d("2026-10-08"), horizonEnd = d("2026-11-30"))
        val sat = f.earningsOn(d("2026-10-10"))
        assertEquals(Money(444_444), sat.byEarner[1L])
        assertEquals(Money.ZERO, sat.byEarner[2L])
        assertEquals(Money(444_444) - rub(5_000), sat.earnedMinusSpent)
    }
}
