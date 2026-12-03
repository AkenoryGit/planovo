package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calendar.WorkCalendar
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// «Заработано за день» (ТЗ 4.5) — только для наглядности, на остаток не влияет.

/** Заработок за месяц: запись этого месяца или последняя более ранняя; null — данных нет. */
fun Earner.monthlyFor(month: YearMonth): Money? {
    monthly[month]?.let { return it }
    return monthly.entries.filter { it.key < month }.maxByOrNull { it.key }?.value
}

/** Одинаковый заработок несколько месяцев подряд: [from]…[to]; [to] = null — и дальше, пока не поменяют. */
data class MonthlyRange(val from: YearMonth, val to: YearMonth?, val amount: Money)

/**
 * Заработок по месяцам начиная с [from] — подряд идущие одинаковые суммы склеены
 * («окт – дек 2026: 120 000 ₽, янв 2027: 100 000 ₽, …»). Последний отрезок открыт: так считается и дальше.
 */
fun Earner.monthlyRanges(from: YearMonth): List<MonthlyRange> {
    if (monthly.isEmpty()) return emptyList()
    val start = maxOf(from, monthly.keys.min())
    val last = maxOf(start, monthly.keys.max())
    val result = mutableListOf<MonthlyRange>()
    var m = start
    while (m <= last) {
        val amount = monthlyFor(m)!!
        val prev = result.lastOrNull()
        if (prev != null && prev.amount == amount) result[result.lastIndex] = prev.copy(to = m)
        else result += MonthlyRange(m, m, amount)
        m = m.plusMonths(1)
    }
    result[result.lastIndex] = result.last().copy(to = null)
    return result
}

/** Рабочий ли день у человека: по производственному календарю или по его дням недели. */
fun Earner.worksOn(date: LocalDate, calendar: WorkCalendar = WorkCalendar.WEEKENDS_ONLY): Boolean =
    if (productionCalendar) calendar.isWorkday(date) else date.dayOfWeek in workdays

/** Сколько рабочих дней у человека в месяце. */
fun Earner.workdaysIn(month: YearMonth, calendar: WorkCalendar = WorkCalendar.WEEKENDS_ONLY): Int {
    var count = 0
    var d = month.firstDay
    while (d <= month.lastDay) {
        if (worksOn(d, calendar)) count++
        d = d.plusDays(1)
    }
    return count
}

/**
 * Заработано за день: факт за день, если внесён; иначе месячный заработок,
 * делённый на рабочие дни месяца; в нерабочий день — 0.
 */
fun Earner.earnedOn(date: LocalDate, calendar: WorkCalendar = WorkCalendar.WEEKENDS_ONLY): Money {
    dailyFacts[date]?.let { return it }
    if (!worksOn(date, calendar)) return Money.ZERO
    val month = date.yearMonth
    val monthly = monthlyFor(month) ?: return Money.ZERO
    val days = workdaysIn(month, calendar)
    return if (days == 0) Money.ZERO else monthly.dividedBy(days)
}

/** Заработок семьи за день и «заработали − потратили». */
data class DayEarnings(
    val date: LocalDate,
    /** id человека → заработано. */
    val byEarner: Map<Long, Money>,
    val total: Money,
    /** Заработали − потратили (расходы дня; корректировки не считаются). */
    val earnedMinusSpent: Money,
)

fun Forecast.earningsOn(date: LocalDate): DayEarnings {
    val calendar = budget.workCalendar
    val byEarner = budget.earners.associate { it.id to it.earnedOn(date, calendar) }
    val total = Money(byEarner.values.sumOf { it.kopecks })
    val spent = Money(
        operationsOn(date)
            .filter { it.kind == SectionKind.EXPENSE && it.status != OpStatus.SKIPPED }
            .sumOf { it.amount.kopecks },
    )
    return DayEarnings(date, byEarner, total, total - spent)
}
