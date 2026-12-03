package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AmountInputTest {
    private val nb = Money.NBSP

    private fun type(keys: String, start: String = ""): String = keys.fold(start) { t, k -> AmountInput.press(t, k) }

    @Test
    fun sumWithPlus() {
        val t = type("350+120")
        assertEquals("350+120", t)
        assertEquals(rub(470), AmountInput.parse(t))
        assertTrue(AmountInput.hasSum(t))
        assertEquals("350 + 120", AmountInput.display(t))
        assertEquals(rub(350), AmountInput.parse("350+"), "пустое последнее слагаемое не мешает")
        assertFalse(AmountInput.hasSum("350+"))
    }

    @Test
    fun spacesBetweenThousandsWhileTyping() {
        assertEquals("1${nb}234${nb}567", AmountInput.display(type("1234567")))
        assertEquals("1${nb}234,5 + 56", AmountInput.display(type("1234,5+56")))
    }

    @Test
    fun kopecksAndGuards() {
        assertEquals("0,", type(","), "запятая первой — «0,»")
        assertEquals("12,34", type("12,345"), "не больше двух знаков после запятой")
        assertEquals("12,3", type("12,,3"), "одна запятая в слагаемом")
        assertEquals("", type("+"), "не начинать с «+»")
        assertEquals("5+", type("5++"), "не два «+» подряд")
        assertEquals("5+", type("5,+"), "висячая запятая уходит")
        assertEquals("5", type("05"), "без ведущего нуля")
        assertEquals("12", type("123<"), "стереть последнюю цифру")
        assertEquals(Money(123_450), AmountInput.parse("1234,5"))
        assertNull(AmountInput.parse(""))
    }

    @Test
    fun startFromAmount() {
        assertEquals("157000", AmountInput.of(rub(157_000)))
        assertEquals("1234,5", AmountInput.of(Money(123_450)))
        assertEquals("3208,87", AmountInput.of(Money(320_887)))
        assertEquals("0,05", AmountInput.of(Money(5)))
    }

    private fun r(schedule: Schedule, end: RuleEnd = RuleEnd.Never) = Rule(1, LOAN, rub(1), schedule, d("2026-10-01"), end)

    @Test
    fun scheduleInWords() {
        assertEquals("каждое 10-е", Words.schedule(r(Schedule.MonthlyOnDay(10))))
        assertEquals("каждое 10-е, до 08.02.2028", Words.schedule(r(Schedule.MonthlyOnDay(10), RuleEnd.OnDate(d("2028-02-08")))))
        assertEquals("в последний день месяца, 42 раза", Words.schedule(r(Schedule.LastDayOfMonth, RuleEnd.AfterCount(42))))
        assertEquals("по субботам", Words.schedule(r(Schedule.Weekly(setOf(DayOfWeek.SATURDAY)))))
        val monSat = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
        assertEquals("пн–сб", Words.schedule(r(Schedule.Weekly(monSat))))
        assertEquals("пн, ср, пт", Words.schedule(r(Schedule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)))))
        assertEquals("каждый день", Words.schedule(r(Schedule.Daily)))
        assertEquals("раз в 45 дней", Words.schedule(r(Schedule.EveryNDays(45))))
        assertEquals("каждый год 10 ноября, 5 раз", Words.schedule(r(Schedule.Yearly(11, 10), RuleEnd.AfterCount(5))))
    }
}
