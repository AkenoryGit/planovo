package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import kotlinx.datetime.LocalDate
import kotlin.math.abs

// «+» и план (этап 25): внесли трату — не та ли это, что уже запланирована? Раньше она всегда прибавлялась к плану,
// и одна квартплата вычиталась из прогноза дважды.

/** Что нашли в плане для новой траты. */
enum class PlanMatchKind {
    /** Платёж или поступление: отметить его «прошло» на сумму по факту. */
    PAYMENT,

    /** Бюджет на период: трата берётся из него. */
    BUDGET,

    /** Период уже отмечен «прошло» целиком: трата сверх него или входит в него. */
    MARKED,
}

/** [operation] — запись плана; [sure] — ответ «да» по умолчанию. */
data class PlanMatch(val kind: PlanMatchKind, val operation: Operation, val sure: Boolean)

/** Статьи, которые для плана — одно и то же: сама, её родитель и подкатегории. */
fun Budget.relatedCategories(categoryId: Long): Set<Long> {
    val parent = categories.firstOrNull { it.id == categoryId }?.parentId
    return categories.filter { it.parentId == categoryId }.mapTo(HashSet()) { it.id } + categoryId + listOfNotNull(parent)
}

/** Регулярные, которые в плане — бюджет на период, а не платёж. */
fun Budget.envelopeRules(): Set<Long> {
    val everyday = everydayCategoryIds()
    return rules.filter { isEnvelope(it, everyday) }.mapTo(HashSet()) { it.id }
}

/**
 * Что в плане похоже на трату [amount] статьи [categoryId] за день [date]; null — ничего. Похожий платёж (до
 * [SURE_DAYS] дней, сумма в пределах [SURE_PERCENT] %) важнее бюджета, бюджет — важнее непохожего платежа.
 */
fun Forecast.planMatch(date: LocalDate, amount: Money?, categoryId: Long): PlanMatch? {
    if (date > today || date <= startDate) return null
    val related = budget.relatedCategories(categoryId)
    val kind = budget.kindOf(categoryId)
    val envelopes = budget.envelopeRules()
    val near = operations.filter { it.kind == kind && it.categoryId in related && it.status != OpStatus.SKIPPED }
    fun isBudget(op: Operation) = op.source == OperationSource.RULE && op.sourceId in envelopes

    val payment = near
        .filter { it.status == OpStatus.PLAN && !isBudget(it) && it.amount > Money.ZERO && date.daysUntil(it.date) in -DAYS_BACK..DAYS_AHEAD }
        .minByOrNull { op ->
            val far = if (amount == null) 0L else abs(op.amount.kopecks - amount.kopecks) * 100 / op.amount.kopecks
            abs(date.daysUntil(op.date)) + far + if (op.categoryId == categoryId) 0 else 5
        }
        ?.let { op ->
            val close = amount == null || abs(op.amount.kopecks - amount.kopecks) * 100 <= op.amount.kopecks * SURE_PERCENT
            PlanMatch(PlanMatchKind.PAYMENT, op, sure = close && abs(date.daysUntil(op.date)) <= SURE_DAYS)
        }
    if (payment?.sure == true) return payment

    val periods = near.filter { it.envelope != null && date in it.envelope.from..it.envelope.to }
        .sortedWith(compareBy<Operation> { it.categoryId != categoryId }.thenByDescending { it.envelope!!.from }.thenBy { it.sourceId })
    val open = periods.filter { it.status == OpStatus.PLAN }
    (open.firstOrNull { !it.isUsedUp } ?: open.firstOrNull())?.let { return PlanMatch(PlanMatchKind.BUDGET, it, sure = true) }
    if (payment != null) return payment
    return periods.firstOrNull { it.status == OpStatus.FACT && it.amount > Money.ZERO }?.let { PlanMatch(PlanMatchKind.MARKED, it, sure = false) }
}

private const val DAYS_BACK = 35
private const val DAYS_AHEAD = 10

/** Похоже настолько, что «да» — по умолчанию. */
const val SURE_DAYS = 10
const val SURE_PERCENT = 35
