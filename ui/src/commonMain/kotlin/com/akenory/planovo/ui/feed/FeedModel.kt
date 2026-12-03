package com.akenory.planovo.ui.feed

import androidx.compose.runtime.Immutable
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calc.CollapsedDay
import com.akenory.planovo.core.calc.DayBalance
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.MonthSummary
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.collapseDay
import com.akenory.planovo.core.calc.dayOperations
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

/** День ленты: остаток, итоги дня и операции в порядке экрана. */
@Immutable
class FeedDay(
    val date: LocalDate,
    val totals: DayBalance,
    val operations: List<Operation>,
    val collapsed: CollapsedDay,
    /** Праздник или перенос по производственному календарю. */
    val holiday: String?,
)

/** Элемент ленты: заголовок месяца (закреплённый) или день. */
sealed interface FeedEntry {
    val key: String

    @Immutable
    class Month(val summary: MonthSummary) : FeedEntry {
        override val key: String = "m${summary.month}"
    }

    @Immutable
    class Day(val day: FeedDay) : FeedEntry {
        override val key: String = "d${day.date}"
    }
}

/**
 * Лента целиком (ТЗ 5.2): все дни от даты старта до конца горизонта, сверху вниз,
 * перед каждым месяцем — его заголовок. Строится вне главного потока после каждого пересчёта.
 */
@Immutable
class Feed(
    val entries: List<FeedEntry>,
    val first: LocalDate,
    val last: LocalDate,
    val months: List<YearMonth>,
    private val summaries: Map<YearMonth, MonthSummary>,
    private val days: List<FeedDay>,
    private val dayIndex: IntArray,
) {
    private val firstEpoch = first.epochDay

    operator fun contains(date: LocalDate): Boolean = date >= first && date <= last

    /** Дата в пределах ленты: раньше старта — старт, позже горизонта — последний день. */
    fun clamp(date: LocalDate): LocalDate = when {
        date < first -> first
        date > last -> last
        else -> date
    }

    fun day(date: LocalDate): FeedDay? = if (date in this) days[date.epochDay - firstEpoch] else null

    /** Номер строки дня в ленте (с учётом заголовков месяцев). */
    fun indexOf(date: LocalDate): Int = dayIndex[clamp(date).epochDay - firstEpoch]

    fun summary(month: YearMonth): MonthSummary? = summaries[month]

    fun monthIndex(date: LocalDate): Int = months.indexOf(clamp(date).yearMonth).coerceAtLeast(0)
}

fun buildFeed(forecast: Forecast, summaries: List<MonthSummary>): Feed {
    val first = forecast.startDate
    val last = maxOf(forecast.horizonEnd, first)
    val large = forecast.budget.settings.largeOperation
    val calendar = forecast.budget.workCalendar
    val byMonth = summaries.associateBy { it.month }
    val entries = ArrayList<FeedEntry>()
    val days = ArrayList<FeedDay>()
    val count = last.epochDay - first.epochDay + 1
    val dayIndex = IntArray(count)
    val months = ArrayList<YearMonth>()
    var date = first
    for (i in 0 until count) {
        val month = date.yearMonth
        if (months.lastOrNull() != month) {
            months += month
            byMonth[month]?.let { entries += FeedEntry.Month(it) }
        }
        val ops = forecast.dayOperations(date)
        val totals = forecast.day(date)
            ?: DayBalance(date, Money.ZERO, Money.ZERO, Money.ZERO, forecast.budget.account.startBalance)
        val day = FeedDay(date, totals, ops, collapseDay(ops, large), calendar.nameOf(date))
        days += day
        dayIndex[i] = entries.size
        entries += FeedEntry.Day(day)
        date = date.plusDays(1)
    }
    return Feed(entries, first, last, months, byMonth, days, dayIndex)
}
