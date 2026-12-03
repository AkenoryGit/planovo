package com.akenory.planovo.core

import com.akenory.planovo.core.text.Words
import kotlin.test.Test
import kotlin.test.assertEquals

class WordsTest {
    private val nb = Money.NBSP

    @Test
    fun plurals() {
        val forms = listOf(1, 2, 4, 5, 11, 12, 14, 21, 22, 25, 101, 111, 0).map { Words.days(it) }
        assertEquals(
            listOf(
                "1 день", "2 дня", "4 дня", "5 дней", "11 дней", "12 дней", "14 дней",
                "21 день", "22 дня", "25 дней", "101 день", "111 дней", "0 дней",
            ),
            forms,
        )
        assertEquals("3 платежа", Words.payments(3))
        assertEquals("5 операций", Words.operations(5))
        assertEquals("2 поступления", Words.incomes(2))
    }

    @Test
    fun datesInLists() {
        val today = d("2026-10-08") // четверг
        assertEquals("сегодня", Words.relativeDay(today, today))
        assertEquals("завтра", Words.relativeDay(d("2026-10-09"), today))
        assertEquals("вчера", Words.relativeDay(d("2026-10-07"), today))
        assertEquals("вт 13 окт", Words.relativeDay(d("2026-10-13"), today))
        assertEquals("вт 9 фев 2027", Words.relativeDay(d("2027-02-09"), today))
        assertEquals("пн 5 окт", Words.weekdayDate(d("2026-10-05")))
        assertEquals("вс 11 окт", Words.weekdayDate(d("2026-10-11")))
    }

    @Test
    fun datesInCards() {
        assertEquals("08.10.2026", Words.date(d("2026-10-08")))
        assertEquals("09.02", Words.short(d("2027-02-09")))
        assertEquals("9 февраля", Words.dayMonth(d("2027-02-09")))
        assertEquals("9 февраля 2027", Words.dayMonth(d("2027-02-09"), withYear = true))
        assertEquals("Октябрь 2026", Words.month(YearMonth(2026, 10)))
        assertEquals("в декабре 2027", Words.inMonth(YearMonth(2027, 12)))
        assertEquals("в мае 2028", Words.inMonth(YearMonth(2028, 5)))
        assertEquals("апрель 2028", Words.monthLower(YearMonth(2028, 4)))
        assertEquals("четверг, 8 октября 2026", Words.fullDate(d("2026-10-08")))
        assertEquals("воскресенье, 11 октября 2026", Words.fullDate(d("2026-10-11")))
    }

    @Test
    fun relativeCounts() {
        assertEquals("сегодня", Words.daysAgo(0))
        assertEquals("вчера", Words.daysAgo(1))
        assertEquals("3 дня назад", Words.daysAgo(3))
        assertEquals("завтра", Words.inDays(1))
        assertEquals("через 124 дня", Words.inDays(124))
    }

    @Test
    fun compactMoney() {
        assertEquals("−264", rub(-264_229).thousands())
        assertEquals("60", rub(59_704).thousands())
        assertEquals("0", rub(-499).thousands(), "меньше половины тысячи — ноль без минуса")
        assertEquals("−1${nb}250", rub(-1_250_000).thousands())
        assertEquals("−264${nb}тыс$nb₽", rub(-264_229).formatCompact())
        assertEquals("−850$nb₽", rub(-850).formatCompact())
        assertEquals(rub(5), rub(-5).abs())

        // Клетки вида «Месяц»: всегда с единицей.
        assertEquals("785$nb₽", rub(785).formatShort())
        assertEquals("−499$nb₽", rub(-499).formatShort(), "до тысячи — рубли, не «0»")
        assertEquals("0$nb₽", Money(-40).formatShort(), "меньше половины рубля — ноль без минуса")
        assertEquals("1${nb}тыс", Money(99_960).formatShort(), "999,60 ₽ — уже тысяча")
        assertEquals("23${nb}тыс", rub(23_400).formatShort())
        assertEquals("−264${nb}тыс", rub(-264_229).formatShort())
        assertEquals("1${nb}млн", rub(999_600).formatShort())
        assertEquals("−1,3${nb}млн", rub(-1_250_000).formatShort())
        assertEquals("12${nb}млн", rub(12_340_000).formatShort())
        assertEquals("1${nb}250${nb}млн", rub(1_250_000_000).formatShort())

        // Цели: «осталось 1,43 млн».
        assertEquals("1,43${nb}млн", rub(1_434_700).formatBrief())
        assertEquals("1,4${nb}млн", rub(1_396_000).formatBrief())
        assertEquals("2${nb}млн", rub(1_999_000).formatBrief())
        assertEquals("8,54${nb}млн", rub(8_543_304).formatBrief())
        assertEquals("450${nb}тыс", rub(450_000).formatBrief())
        assertEquals("850$nb₽", rub(850).formatBrief())
    }
}
