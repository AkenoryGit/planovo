package com.akenory.planovo.core.schedule

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.daysInMonth
import com.akenory.planovo.core.calendar.WorkCalendar
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.WeekendShift
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

/**
 * Номинальные даты расписания, начиная с [start] включительно, по возрастанию, без конца.
 * Конец правила и сдвиг с выходных здесь не учитываются.
 */
fun Schedule.nominalDates(start: LocalDate): Sequence<LocalDate> = when (this) {
    is Schedule.MonthlyOnDay -> months(start).map { it.dayClamped(day) }.filter { it >= start }
    Schedule.LastDayOfMonth -> months(start).map { it.lastDay }.filter { it >= start }
    is Schedule.Weekly -> generateSequence(start) { it.plusDays(1) }.filter { it.dayOfWeek in days }
    Schedule.Daily -> generateSequence(start) { it.plusDays(1) }
    is Schedule.EveryNDays -> generateSequence(start) { it.plusDays(n) }
    is Schedule.Yearly -> generateSequence(start.year) { it + 1 }
        .map { y -> LocalDate(y, month, minOf(day, daysInMonth(y, month))) }
        .filter { it >= start }
}

private fun months(start: LocalDate): Sequence<YearMonth> =
    generateSequence(start.yearMonth) { it.plusMonths(1) }

/** Сдвиг даты с выходного или праздника на ближайший рабочий день в нужную сторону. */
fun WeekendShift.apply(date: LocalDate, calendar: WorkCalendar = WorkCalendar.WEEKENDS_ONLY): LocalDate {
    if (this == WeekendShift.NONE) return date
    val step = if (this == WeekendShift.PREVIOUS_WORKDAY) -1 else 1
    var d = date
    var guard = 0
    while (!calendar.isWorkday(d) && guard < 31) {
        d = d.plusDays(step)
        guard++
    }
    return d
}

/** Одно вхождение регулярной операции с учётом конца, последней суммы, сдвига и исключения. */
data class RuleOccurrence(
    val rule: Rule,
    /** Порядковый номер вхождения с начала правила, с нуля. */
    val index: Int,
    /** Дата по расписанию — ключ исключения. */
    val nominalDate: LocalDate,
    /** Дата по плану: номинальная со сдвигом с выходных. */
    val plannedDate: LocalDate,
    /** Сумма по плану (последний раз — [Rule.lastAmount], если задана). */
    val plannedAmount: Money,
    /** Итоговая дата — с учётом переноса. */
    val date: LocalDate,
    /** Итоговая сумма — с учётом правки. */
    val amount: Money,
    val status: OpStatus,
    val isLast: Boolean,
    val edit: OccurrenceEdit?,
)

/**
 * Вхождения правила, номинальные даты которых не позже [until] (и не позже дат его исключений,
 * чтобы перенос из далёкого будущего тоже попал в расчёт). Итоговую дату вызывающий фильтрует сам.
 * [edits] — исключения этого правила по номинальной дате.
 */
fun Rule.occurrences(
    until: LocalDate,
    edits: Map<LocalDate, OccurrenceEdit> = emptyMap(),
    calendar: WorkCalendar = WorkCalendar.WEEKENDS_ONLY,
): List<RuleOccurrence> {
    // Сдвиг с выходных может вынести дату за until на несколько дней — берём с запасом.
    var limit = until.plusDays(7)
    for (d in edits.keys) if (d > limit) limit = d

    val result = mutableListOf<RuleOccurrence>()
    val iterator = schedule.nominalDates(start).iterator()
    var current = iterator.next()
    var index = 0
    if (!withinEnd(current, 0)) return result
    while (current <= limit) {
        val next = iterator.next()
        val isLast = !withinEnd(next, index + 1)
        val plannedAmount = if (isLast && lastAmount != null) lastAmount else amount
        val plannedDate = weekendShift.apply(current, calendar)
        val edit = edits[current]
        result += RuleOccurrence(
            rule = this,
            index = index,
            nominalDate = current,
            plannedDate = plannedDate,
            plannedAmount = plannedAmount,
            date = edit?.newDate ?: plannedDate,
            amount = edit?.newAmount ?: plannedAmount,
            status = edit?.status ?: OpStatus.PLAN,
            isLast = isLast,
            edit = edit,
        )
        if (isLast) break
        current = next
        index++
    }
    return result
}

/** Попадает ли вхождение номер [index] с номинальной датой [date] в срок правила. */
internal fun Rule.withinEnd(date: LocalDate, index: Int): Boolean = when (val e = end) {
    RuleEnd.Never -> true
    is RuleEnd.OnDate -> date <= e.date
    is RuleEnd.AfterCount -> index < e.count
}

/** Номинальная дата последнего вхождения; null — правило без конца. */
fun Rule.lastNominalDate(): LocalDate? {
    if (end == RuleEnd.Never) return null
    var last: LocalDate? = null
    var index = 0
    for (d in schedule.nominalDates(start)) {
        if (!withinEnd(d, index)) break
        last = d
        index++
    }
    return last
}
