package com.akenory.planovo.core

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/** Сдвиг даты на [days] дней (быстро, через номер дня). */
fun LocalDate.plusDays(days: Int): LocalDate = LocalDate.fromEpochDays(toEpochDays() + days)

/** Номер дня с 01.01.1970 — удобен как индекс массива остатков. */
val LocalDate.epochDay: Int get() = toEpochDays()

val LocalDate.yearMonth: YearMonth get() = YearMonth(year, monthNumber)

val LocalDate.isWeekend: Boolean get() = dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY

fun isLeapYear(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

fun daysInMonth(year: Int, month: Int): Int = when (month) {
    2 -> if (isLeapYear(year)) 29 else 28
    4, 6, 9, 11 -> 30
    in 1..12 -> 31
    else -> throw IllegalArgumentException("Нет месяца с номером $month")
}

/** Месяц года: «октябрь 2026». В kotlinx-datetime 0.6 такого типа нет, поэтому свой. */
data class YearMonth(val year: Int, val month: Int) : Comparable<YearMonth> {
    init {
        require(month in 1..12) { "Нет месяца с номером $month" }
    }

    val length: Int get() = daysInMonth(year, month)
    val firstDay: LocalDate get() = LocalDate(year, month, 1)
    val lastDay: LocalDate get() = LocalDate(year, month, length)

    /** Дата с числом [day]; если такого числа нет (31-е в ноябре) — последний день месяца. */
    fun dayClamped(day: Int): LocalDate = LocalDate(year, month, minOf(day, length))

    fun plusMonths(n: Int): YearMonth {
        val index = year * 12 + (month - 1) + n
        return YearMonth(index.floorDiv(12), index.mod(12) + 1)
    }

    operator fun contains(date: LocalDate): Boolean = date.year == year && date.monthNumber == month

    override fun compareTo(other: YearMonth): Int =
        if (year != other.year) year.compareTo(other.year) else month.compareTo(other.month)

    override fun toString(): String = "$year-${month.toString().padStart(2, '0')}"

    companion object {
        /** «2026-10» → октябрь 2026. */
        fun parse(text: String): YearMonth {
            val parts = text.split('-')
            require(parts.size == 2) { "Месяц ожидается в виде ГГГГ-ММ: «$text»" }
            return YearMonth(parts[0].toInt(), parts[1].toInt())
        }
    }
}

/** Все месяцы от [this] до [to] включительно. */
operator fun YearMonth.rangeTo(to: YearMonth): List<YearMonth> {
    val result = mutableListOf<YearMonth>()
    var m = this
    while (m <= to) {
        result += m
        m = m.plusMonths(1)
    }
    return result
}
