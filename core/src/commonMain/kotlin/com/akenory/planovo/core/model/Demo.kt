package com.akenory.planovo.core.model

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calendar.RussianCalendar
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

/**
 * «Попробовать на примере» (этап 20): выдуманная семья Паши и Ани — от сегодняшнего дня, чтобы пример не устаревал.
 * Свой бюджет не трогается: пример ставится только на первом запуске, «Начать свой» заменяет его своим.
 * Пример узнаётся по статье [MARK] — отдельного флага не нужно.
 */
object Demo {
    /** Статья «Зарплата Ани» — метка примера. */
    const val MARK = 9001L

    private val extra = listOf(
        Category(MARK, 1, "Зарплата Ани", order = 2),
        Category(9002, 2, "Ипотека", order = 1),
        Category(9003, 2, "Кредит на машину (Паша)", order = 2),
        Category(9004, 4, "Кафе", order = 3),
    )

    fun isDemo(budget: Budget): Boolean = budget.categories.any { it.id == MARK }

    fun budget(today: LocalDate): Budget {
        val ym = today.yearMonth
        fun monthly(id: Long, cat: Long, rub: Long, day: Int, title: String = ""): Rule {
            val start = ym.dayClamped(day).let { if (it > today) it else ym.plusMonths(1).dayClamped(day) }
            return Rule(id, cat, Money.rub(rub), Schedule.MonthlyOnDay(day), start, title = title)
        }
        fun weekly(id: Long, cat: Long, rub: Long, day: kotlinx.datetime.DayOfWeek, title: String = ""): Rule {
            var d = today.plusDays(1)
            while (d.dayOfWeek != day) d = d.plusDays(1)
            return Rule(id, cat, Money.rub(rub), Schedule.Weekly(setOf(day)), d, title = title)
        }
        val rules = listOf(
            monthly(1, 101, 95_000, 10, "Паша"),
            monthly(2, MARK, 70_000, 25),
            monthly(3, 9002, 38_000, 20),
            monthly(4, 9003, 14_000, 5),
            monthly(5, 301, 9_500, 12),
            monthly(6, 403, 8_000, 1),
            weekly(7, 401, 6_500, kotlinx.datetime.DayOfWeek.SATURDAY),
            weekly(8, 402, 1_200, kotlinx.datetime.DayOfWeek.MONDAY),
            weekly(9, 9004, 2_000, kotlinx.datetime.DayOfWeek.FRIDAY),
        )
        return Budget(
            account = Account(today, Money.rub(85_000), Money.rub(50_000)),
            sections = Defaults.sections,
            categories = Defaults.categories + extra,
            rules = rules,
            calendar = RussianCalendar.days,
            debts = listOf(
                Debt(1, 9003, Money.rub(240_000), today, rate = 1890, kind = DebtKind.LOAN),
                Debt(2, 9002, Money.rub(2_900_000), today, rate = 790, kind = DebtKind.MORTGAGE),
            ),
            cushion = Cushion(Money.rub(60_000), today),
        )
    }
}
