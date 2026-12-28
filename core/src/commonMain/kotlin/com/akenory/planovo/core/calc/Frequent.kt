package com.akenory.planovo.core.calc

import com.akenory.planovo.core.edit.FORGOTTEN
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays

/** Статья верхнего уровня: у подкатегории — её родитель. */
fun Budget.rootOf(categoryId: Long): Category {
    val c = category(categoryId)
    return c.parentId?.let { category(it) } ?: c
}

/** Статьи раздела типа [kind] верхнего уровня (без архива) — в порядке разделов и статей. */
fun Budget.topCategories(kind: SectionKind): List<Category> {
    val sectionOrder = sections.filter { it.kind == kind }.associate { it.id to it.order }
    return categories
        .filter { it.parentId == null && !it.archived && it.sectionId in sectionOrder }
        .sortedWith(compareBy<Category>({ sectionOrder[it.sectionId] }, { it.order }, { it.id }))
}

fun Budget.subcategories(parentId: Long): List<Category> =
    categories.filter { it.parentId == parentId && !it.archived }.sortedWith(compareBy({ it.order }, { it.id }))

/**
 * Частые статьи для быстрого добавления (ТЗ 5.2, этап 25): что чаще записывают руками за последние [days] дней, затем
 * повседневные, затем остальные — по числу операций рядом с сегодня. Статьи, где одни регулярные платежи (кредит,
 * связь), — в конце, даже если платёж однажды внесли руками: их отмечают в плане, а не вносят через «+». «Не помню, на
 * что» сюда не входит: это ответ на вопрос о прошлом, а не статья для новой траты.
 */
fun Forecast.frequentCategories(kind: SectionKind, limit: Int = 7, days: Int = 30): List<Category> {
    val entered = HashMap<Long, Int>()
    val past = HashMap<Long, Int>()
    val future = HashMap<Long, Int>()
    val from = today.plusDays(-days)
    val to = today.plusDays(days)
    for (op in operations) {
        val id = op.categoryId ?: continue
        if (op.kind != kind || op.status == OpStatus.SKIPPED || op.date < from || op.date > to) continue
        val root = budget.rootOf(id).id
        val byHand = op.source == OperationSource.ONE_OFF && op.status == OpStatus.FACT && op.plannedAmount == null && op.purchaseId == null
        if (byHand && op.date <= today) entered[root] = (entered[root] ?: 0) + 1
        if (op.date <= today) past[root] = (past[root] ?: 0) + 1 else future[root] = (future[root] ?: 0) + 1
    }
    val everyday = budget.everydayCategoryIds()
    val envelopes = budget.envelopeRules()
    val (budgets, payments) = budget.rules.partition { it.id in envelopes }
    // Повседневные — не платежи, даже если в плане у них одни ежегодные даты: подарки.
    val onlyPayments = payments.mapTo(HashSet()) { budget.rootOf(it.categoryId).id } -
        budgets.mapTo(HashSet()) { budget.rootOf(it.categoryId).id } - everyday
    val all = budget.topCategories(kind)
    val order = all.withIndex().associate { it.value.id to it.index }
    return all.filterNot { it.name.equals(FORGOTTEN, ignoreCase = true) }.sortedWith(
        compareBy<Category> { kind == SectionKind.EXPENSE && it.id in onlyPayments }
            .thenByDescending { entered[it.id] ?: 0 }
            .thenByDescending { it.id in everyday }
            .thenByDescending { past[it.id] ?: 0 }
            .thenByDescending { future[it.id] ?: 0 }
            .thenBy { order[it.id] },
    ).take(limit)
}
