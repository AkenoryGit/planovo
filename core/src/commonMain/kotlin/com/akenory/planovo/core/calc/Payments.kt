package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Defaults
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate

// Ближайшие платежи словами (этап 25): «Завтра: Ипотека, Квартплата и ещё 12 на 86 044 ₽» — на главной и в
// уведомлениях. Бюджеты на период (еда, автобус) сюда не входят: их тратят не одним днём, и день от них не «платёжный».

/** Как назвать операцию коротко: название правила, если оно — название, а не подсказка первого запуска, иначе статья. */
fun Budget.nameOf(op: Operation): String {
    val id = op.categoryId ?: return op.title
    return op.title.takeUnless { it.isBlank() || Defaults.isHint(it) } ?: category(id).name
}

/**
 * Платежи и поступления дня [date], крупные первыми: без пропущенных, запасов и повседневных бюджетов. Недельное вне
 * повседневного (кружок по средам) — платёж своего дня, оно здесь есть.
 */
fun Forecast.payments(date: LocalDate): List<Operation> {
    val everyday = budget.everydayCategoryIds()
    val skip = budget.rules
        .filter { it.reserve || budget.isEnvelope(it, everyday) && (it.categoryId in everyday || it.schedule == Schedule.Daily) }
        .mapTo(HashSet()) { it.id }
    return operationsOn(date)
        .filter { it.categoryId != null && it.status != OpStatus.SKIPPED && !(it.source == OperationSource.RULE && it.sourceId in skip) }
        .sortedWith(compareByDescending<Operation> { it.amount }.thenBy { it.sourceId })
}

/** День с платежами: [operations] — крупные первыми. */
data class PaymentDay(val date: LocalDate, val operations: List<Operation>) {
    val income: Money get() = operations.filter { it.kind == SectionKind.INCOME }.sumOfMoney { it.amount }
    val expense: Money get() = operations.filter { it.kind == SectionKind.EXPENSE }.sumOfMoney { it.amount }

    /** «Зарплата +139 100 ₽, Ипотека, Квартплата и ещё 12 на 86 044 ₽»; [money] — как писать суммы (на экране их скрывают). */
    fun text(budget: Budget, money: (Money) -> String = { it.format() }): String {
        val (income, expense) = operations.partition { it.kind == SectionKind.INCOME }
        return listOfNotNull(
            income.takeIf { it.isNotEmpty() }?.let { "${names(budget, it)} +${money(this.income)}" },
            expense.takeIf { it.isNotEmpty() }?.let { names(budget, it) + (if (it.size == 1) " " else " на ") + money(this.expense) },
        ).joinToString(", ")
    }

    private fun names(budget: Budget, ops: List<Operation>): String = Words.names(ops.map { budget.nameOf(it) })
}

/** Ближайший день с платежами после сегодня, не дальше [days] дней; null — таких нет. */
fun Forecast.nextPayments(days: Int = 7): PaymentDay? {
    for (i in 1..days) {
        val date = today.plusDays(i)
        if (date !in this) return null
        val ops = payments(date).filter { it.status == OpStatus.PLAN }
        if (ops.isNotEmpty()) return PaymentDay(date, ops)
    }
    return null
}
