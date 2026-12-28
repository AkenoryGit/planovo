package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.sumOfMoney
import kotlinx.datetime.LocalDate

// Прошедшее без отметки (этап 25). Планы сами не отмечаются (решение 28.12) — но и разбирать каждый не заставляем:
// повседневное сложено по статьям, платежи отмечаются одной кнопкой, а то, что было до сверки с банком, не ждёт —
// остаток уже верен, отметки нужны только отчётам.

/** Прошедшие операции плана без отметки «прошло» (ТЗ 5.1). */
fun Forecast.unchecked(): List<Operation> =
    operations.filter { it.needsCheck }.sortedWith(compareBy<Operation> { it.date }.then(budget.dayOrder()))

/** Повседневная статья за прошедшие дни — одной строкой: бюджеты [operations] ждут ответа. */
data class UncheckedBudget(val categoryId: Long, val operations: List<Operation>) {
    /** Осталось по плану — то, про что спрашиваем. */
    val rest: Money get() = operations.sumOfMoney { it.amount }

    /** Уже внесено покупками. */
    val spent: Money get() = operations.sumOfMoney { it.envelope?.spent ?: Money.ZERO }
    val from: LocalDate get() = operations.minOf { it.envelope?.from ?: it.date }
    val to: LocalDate get() = operations.maxOf { it.envelope?.to ?: it.date }
}

/** Прошедшее без отметки: [payments] — платежи и поступления по одному, [budgets] — повседневное по статьям, крупные выше. */
data class UncheckedList(val payments: List<Operation>, val budgets: List<UncheckedBudget>) {
    val isEmpty: Boolean get() = payments.isEmpty() && budgets.isEmpty()

    /** Сколько вопросов на экране (а не операций): статья — один. */
    val questions: Int get() = payments.size + budgets.size
    val operations: List<Operation> get() = payments + budgets.flatMap { it.operations }
}

/** Разложить [ops] (обычно — [unchecked]) на платежи и повседневные статьи. */
fun Forecast.uncheckedList(ops: List<Operation> = unchecked()): UncheckedList {
    val (budgets, payments) = ops.partition { it.envelope != null }
    return UncheckedList(
        payments = payments,
        budgets = budgets.groupBy { budget.rootOf(it.categoryId!!).id }
            .map { (id, list) -> UncheckedBudget(id, list) }
            .sortedWith(compareByDescending<UncheckedBudget> { it.rest }.thenBy { it.categoryId }),
    )
}

/** Ждёт ответа: после последней сверки — от отметки зависит остаток. */
fun Forecast.waiting(): UncheckedList = uncheckedList(unchecked().filter { !it.beforeCheck })

/** «Не проверено»: до последней сверки. Остаток уже верен; ответы нужны только отчётам. */
fun Forecast.unverified(): UncheckedList = uncheckedList(unchecked().filter { it.beforeCheck })

/** Перерыв в записях: с [since] прошло [days] дней без записей и сверок, ответа ждут [waiting] операций. */
data class Pause(val since: LocalDate, val days: Int, val waiting: Int)

/** Перерыв: неделю ничего не записывали, а план накопился; null — перерыва нет. */
fun Forecast.pause(): Pause? {
    val waiting = operations.count { it.needsCheck && !it.beforeCheck }
    if (waiting < PAUSE_WAITING) return null
    val since = maxOf(lastRecord(), lastCheck().date)
    val days = since.daysUntil(today)
    return if (days < PAUSE_DAYS) null else Pause(since, days, waiting)
}

/** День последней записи: отметка «прошло» или внесённая трата; ничего не было — день старта. */
fun Forecast.lastRecord(): LocalDate =
    operations.filter { it.status == OpStatus.FACT && it.categoryId != null && it.date <= today && !it.isUsedUp }.maxOfOrNull { it.date }
        ?.let { maxOf(it, startDate) } ?: startDate

private const val PAUSE_WAITING = 8
private const val PAUSE_DAYS = 7
