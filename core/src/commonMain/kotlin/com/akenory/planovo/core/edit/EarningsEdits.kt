package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.CalendarDay
import com.akenory.planovo.core.model.Earner
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

// «Ещё» → «Заработок» (ТЗ 5.5): люди, заработок по месяцам, рабочие дни, факт по дням, праздники.
// Только для наглядности («Заработано сегодня») — на остаток не влияет.

private fun Budget.earner(id: Long): Earner =
    earners.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Нет человека с id=$id")

/** Новый человек: рабочие дни недели или производственный календарь (как у Марины). */
fun Budget.addEarner(name: String, workdays: Set<DayOfWeek>, productionCalendar: Boolean): Change {
    require(name.isNotBlank()) { "Нужно имя" }
    require(productionCalendar || workdays.isNotEmpty()) { "Отметьте хотя бы один рабочий день" }
    val id = nextEarnerId()
    return Change(earners = mapOf(id to Earner(id, name.trim(), workdays, productionCalendar)))
}

/** Имя и рабочие дни. Нужен хотя бы один рабочий день недели, если не по календарю. */
fun Budget.updateEarner(id: Long, name: String, workdays: Set<DayOfWeek>, productionCalendar: Boolean): Change {
    require(name.isNotBlank()) { "Нужно имя" }
    require(productionCalendar || workdays.isNotEmpty()) { "Выберите хотя бы один рабочий день" }
    val e = earner(id)
    val next = e.copy(name = name.trim(), workdays = workdays, productionCalendar = productionCalendar)
    return if (next == e) Change() else Change(earners = mapOf(id to next))
}

/**
 * Заработок за месяц «с этого месяца»: месяцы без своей записи берут последнюю более раннюю.
 * [amount] == null — убрать запись месяца (снова как в прошлом месяце).
 */
fun Budget.setMonthly(id: Long, month: YearMonth, amount: Money?): Change {
    val e = earner(id)
    require(amount == null || !amount.isNegative) { "Заработок не бывает меньше нуля" }
    val monthly = if (amount == null) e.monthly - month else e.monthly + (month to amount)
    return if (monthly == e.monthly) Change() else Change(earners = mapOf(id to e.copy(monthly = monthly)))
}

/** Факт за день (сколько заработал на самом деле); null — убрать, снова по месяцу. */
fun Budget.setDailyFact(id: Long, date: LocalDate, amount: Money?): Change {
    val e = earner(id)
    require(amount == null || !amount.isNegative) { "Заработок не бывает меньше нуля" }
    val facts = if (amount == null) e.dailyFacts - date else e.dailyFacts + (date to amount)
    return if (facts == e.dailyFacts) Change() else Change(earners = mapOf(id to e.copy(dailyFacts = facts)))
}

fun Budget.deleteEarner(id: Long): Change =
    if (earners.any { it.id == id }) Change(earners = mapOf(id to null)) else Change()

/** Праздник, перенесённый выходной ([CalendarDay.workday] = false) или рабочая суббота (true). */
fun Budget.setCalendarDay(day: CalendarDay): Change {
    require(day.name.isNotBlank()) { "Нужно название дня" }
    val next = day.copy(name = day.name.trim())
    return if (calendar.any { it == next }) Change() else Change(calendar = mapOf(next.date to next))
}

fun Budget.removeCalendarDay(date: LocalDate): Change =
    if (calendar.any { it.date == date }) Change(calendar = mapOf(date to null)) else Change()
