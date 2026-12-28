package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.onCards
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.sumOfMoney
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
 * Сверка с банком «сейчас» (этап 25): [note] — сколько на картах в эту минуту. Корректировка — якорь на конец дня, а
 * день ещё идёт: запиши сумму на сегодня — и вечерняя покупка пропала бы из прогноза. Поэтому якорь — вчерашний вечер:
 * введённая сумма без того, что сегодня уже внесено (в банке это тоже учтено). Настоящий день сверки — в заметке.
 *
 * [passed] — сегодняшние платежи по плану, про которые ответили «уже прошло»: отмечаются той же правкой, иначе
 * вычлись бы дважды — и из суммы банка, и из плана. В первый день учёта «вчера» нет: сумма заменяет сумму на старте.
 */
fun Forecast.checkNow(note: CheckNote, passed: List<Operation> = emptyList()): Change {
    val marks = budget.editAll(passed) { setStatus(it, OpStatus.FACT) }
    val replaced = Change(adjustments = budget.adjustments.filter { it.date == today }.associate { it.id to null })
    val before = marks + replaced
    val clean = Forecast(budget.apply(before), today, horizonEnd)
    val yesterday = today.plusDays(-1)
    if (yesterday < startDate) return before + clean.adjust(today, note.total, note.text())
    val counted = clean.operationsOn(today)
        .filter { it.status == OpStatus.FACT && it.source != OperationSource.ADJUSTMENT }
        .sumOfMoney { it.effect }
    return before + clean.adjust(yesterday, note.total - counted, note.text())
}

/** Сколько сейчас должно быть на картах по записям, если [passed] из сегодняшнего плана уже прошли. */
fun Forecast.expectedNow(passed: List<Operation> = emptyList()): Money? = onCards()?.let { it + passed.sumOfMoney { op -> op.effect } }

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
