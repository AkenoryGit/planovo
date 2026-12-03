package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Budget
import kotlinx.datetime.LocalDate

// Корректировка счёта (ТЗ 4.6, 5.5).

/**
 * Корректировка: сумма из банка [actual] на конец [date] (деньги на картах минус долг по кредиткам).
 * В расчёт идёт разница с расчётом — операцией «Корректировка счёта»; с этого дня прогноз совпадает
 * с банком, остальные операции не меняются. В один день — одна корректировка: новая заменяет прежнюю.
 * Дата — от старта до [Forecast.today].
 */
fun Forecast.adjust(date: LocalDate, actual: Money, note: String = ""): Change {
    require(date <= today) { "Корректировка — на сегодня или на прошедший день" }
    val calculated = requireNotNull(calculatedOn(date)) { "На эту дату расчёта нет — она раньше старта" }
    val sameDay = budget.adjustments.filter { it.date == date }
    val id = sameDay.maxOfOrNull { it.id } ?: budget.nextAdjustmentId()
    val adjustment = Adjustment(id, date, actual, calculated, note.trim())
    return Change(adjustments = sameDay.filter { it.id != id }.associate { it.id to null } + (id to adjustment))
}

/**
 * Изменить корректировку [id]: сумму, дату, заметку. Другая дата — как новая корректировка на неё.
 * Корректировки уже нет (удалили, отменили) — записывается новая: введённое не теряется.
 */
fun Forecast.updateAdjustment(id: Long, date: LocalDate, actual: Money, note: String = ""): Change {
    val current = budget.adjustments.firstOrNull { it.id == id } ?: return adjust(date, actual, note)
    if (current.date == date) return adjust(date, actual, note)
    val moved = Forecast(budget.apply(budget.deleteAdjustment(id)), today, horizonEnd).adjust(date, actual, note)
    return budget.deleteAdjustment(id) + moved
}

/**
 * Расчёт на конец [date] для правки корректировки [id]: без неё самой (при переносе на другой день
 * она не должна влиять на расчёт). [id] == null — как [Forecast.calculatedOn].
 */
fun Forecast.calculatedWithout(id: Long?, date: LocalDate): Money? {
    val current = id?.let { i -> budget.adjustments.firstOrNull { it.id == i } }
    if (current == null || current.date == date) return calculatedOn(date)
    return Forecast(budget.apply(budget.deleteAdjustment(current.id)), today, horizonEnd).calculatedOn(date)
}

/** Удалить корректировку: прогноз снова считается от предыдущей сверки. */
fun Budget.deleteAdjustment(id: Long): Change =
    if (adjustments.any { it.id == id }) Change(adjustments = mapOf(id to null)) else Change()
