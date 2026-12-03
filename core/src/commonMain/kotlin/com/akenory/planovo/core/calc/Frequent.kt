package com.akenory.planovo.core.calc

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
 * Частые статьи для быстрого добавления (ТЗ 5.2): сначала — по числу операций за последние [days] дней,
 * при равенстве — по числу на столько же вперёд (свежие данные ещё без истории), дальше — по порядку.
 */
fun Forecast.frequentCategories(kind: SectionKind, limit: Int = 7, days: Int = 30): List<Category> {
    val past = HashMap<Long, Int>()
    val future = HashMap<Long, Int>()
    val from = today.plusDays(-days)
    val to = today.plusDays(days)
    for (op in operations) {
        val id = op.categoryId ?: continue
        if (op.kind != kind || op.status == OpStatus.SKIPPED || op.date < from || op.date > to) continue
        val root = budget.rootOf(id).id
        if (op.date <= today) past[root] = (past[root] ?: 0) + 1 else future[root] = (future[root] ?: 0) + 1
    }
    val all = budget.topCategories(kind)
    val order = all.withIndex().associate { it.value.id to it.index }
    return all.sortedWith(
        compareByDescending<Category> { past[it.id] ?: 0 }
            .thenByDescending { future[it.id] ?: 0 }
            .thenBy { order[it.id] },
    ).take(limit)
}
