package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.SURE_DAYS
import com.akenory.planovo.core.calc.SURE_PERCENT
import com.akenory.planovo.core.calc.envelopeRules
import com.akenory.planovo.core.calc.relatedCategories
import com.akenory.planovo.core.edit.APPROXIMATELY
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/** Куда ложится строка выписки, когда её статья известна. */
sealed interface Route {
    /** Новая запись. [budget] — бюджет периода, из которого она возьмётся сама (этап 25). */
    data class Enter(val budget: Operation? = null) : Route

    /** Запланированный платёж: план получит сумму и день из банка. */
    data class Payment(val operation: Operation) : Route

    /** Почти такая же запись уже сделана рукой: та же это трата или другая — знает только человек. */
    data class Similar(val operation: Operation) : Route

    /** Период отметили своей суммой: эта трата уже в ней. */
    data class Counted(val operation: Operation) : Route
}

/**
 * План и записи рядом с днями выписки — общее для загрузки в приложении и для помощника на сервере, чтобы одна и та же
 * выписка не разошлась по-разному. [operations] — операции этих дней, [days] — дни, за которые выписка полная (null —
 * неполная: уведомления банка, слова из чата).
 */
class PlanRoutes(private val budget: Budget, val operations: List<Operation>, private val days: ClosedRange<LocalDate>?) {
    private val parents = budget.categories.associate { it.id to it.parentId }
    private val related = HashMap<Long, Set<Long>>()
    private val envelopes = budget.envelopeRules()

    /** Статья и её подкатегория для плана — одно и то же. */
    fun isRelated(a: Long, b: Long): Boolean = b in related.getOrPut(a) { budget.relatedCategories(a) }

    /** Бюджет на период, а не платёж. */
    fun isBudget(op: Operation): Boolean = op.envelope != null || op.source == OperationSource.RULE && op.sourceId in envelopes

    /** Бюджет, из которого возьмётся трата статьи [categoryId] за [day]: своя статья важнее общей, неотмеченный — отмеченного. */
    fun budgetOf(day: LocalDate, categoryId: Long): Operation? =
        operations.filter { op ->
            val e = op.envelope
            e != null && op.status != OpStatus.SKIPPED && day in e.from..e.to && op.categoryId.let { it == categoryId || it == parents[categoryId] }
        }.maxWithOrNull(compareBy({ it.categoryId == categoryId }, { it.status == OpStatus.PLAN }, { it.envelope!!.from }))

    /** Весь ли период бюджета есть в выписке. */
    fun covers(op: Operation): Boolean = op.envelope.let { it != null && days != null && it.from >= days.start && it.to <= days.endInclusive }

    /**
     * Период отмечен «прошло» без своей суммы: «как в плане», остаток после покупок или прикидка [APPROXIMATELY].
     * Выписка знает точнее. Сумму, вписанную рукой, не трогаем.
     */
    fun isTicked(op: Operation): Boolean {
        val planned = op.plannedAmount ?: return false
        if (op.source != OperationSource.RULE || op.status != OpStatus.FACT || op.amount <= Money.ZERO) return false
        return op.amount == planned || op.amount == planned - (op.envelope?.spent ?: Money.ZERO) || op.note.trim() == APPROXIMATELY
    }

    /** Куда идёт строка на [amount] статьи [categoryId]; [free] — операции, которые ещё не заняты другими строками. */
    fun route(day: LocalDate, amount: Money, categoryId: Long, free: (Operation) -> Boolean): Route {
        val from = budgetOf(day, categoryId)
        if (from != null && from.status == OpStatus.FACT && from.amount > Money.ZERO && !isTicked(from)) return Route.Counted(from)
        if (from == null) payment(day, amount, categoryId, free)?.let { return Route.Payment(it) }
        similar(day, amount, categoryId, free)?.let { return Route.Similar(it) }
        return Route.Enter(from)
    }

    /**
     * Платёж по плану той же статьи рядом по дню и сумме: счёт пришёл чуть другой или оплатили на днях раньше.
     * Отметили «как в плане» — тоже он: выписка знает точную сумму.
     */
    private fun payment(day: LocalDate, amount: Money, categoryId: Long, free: (Operation) -> Boolean): Operation? =
        near(day, amount, categoryId, free) { op ->
            when {
                op.status == OpStatus.PLAN || isTicked(op) && !op.isFromStatement -> Limits(SURE_DAYS, SURE_PERCENT)
                else -> null
            }
        }

    /**
     * Запись рукой почти на ту же сумму («560» вместо 559,90) или платёж, отмеченный своей суммой. У покупки, которую
     * задумали заранее, сумма могла измениться сильнее.
     */
    private fun similar(day: LocalDate, amount: Money, categoryId: Long, free: (Operation) -> Boolean): Operation? =
        near(day, amount, categoryId, free) { op ->
            when {
                op.status != OpStatus.FACT || op.isFromStatement || op.amount <= Money.ZERO -> null
                op.source == OperationSource.RULE -> Limits(SURE_DAYS, SURE_PERCENT)
                op.plannedAmount != null -> Limits(PLANNED_DAYS, PLANNED_PERCENT)
                else -> Limits(SIMILAR_DAYS, SIMILAR_PERCENT)
            }
        }

    private class Limits(val days: Int, val percent: Int)

    private fun near(day: LocalDate, amount: Money, categoryId: Long, free: (Operation) -> Boolean, limits: (Operation) -> Limits?): Operation? {
        val kind = budget.kindOf(categoryId)
        return operations.filter { op ->
            val limit = if (op.kind != kind || op.categoryId == null || isBudget(op) || !isRelated(categoryId, op.categoryId)) null else limits(op)
            limit != null && free(op) && abs(op.date.epochDay - day.epochDay) <= limit.days &&
                abs(op.amount.kopecks - amount.kopecks) * 100 <= op.amount.kopecks * limit.percent
        }.minWithOrNull(compareBy({ it.status == OpStatus.FACT }, { abs(it.date.epochDay - day.epochDay) }, { abs(it.amount.kopecks - amount.kopecks) }))
    }

    private companion object {
        const val SIMILAR_DAYS = 2
        const val SIMILAR_PERCENT = 5
        const val PLANNED_DAYS = 5
        const val PLANNED_PERCENT = 20
    }
}

/** Внесена из выписки (или её сумма уточнена выпиской). */
val Operation.isFromStatement: Boolean get() = Reconcile.NOTE_PREFIX in note
