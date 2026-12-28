package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth

/**
 * Итоги месяца (ТЗ 4.5): пришло, ушло (по разделам и статьям), итог, остаток на конец,
 * самый низкий остаток. Доходы и расходы — положительные суммы; пропущенные не считаются.
 * Операции раньше даты старта в итоги месяца входят, на остаток — нет.
 */
data class MonthSummary(
    val month: YearMonth,
    val income: Money,
    val expense: Money,
    val adjustments: Money,
    /** Остаток на конец месяца; null — месяц раньше старта или за горизонтом. */
    val endBalance: Money?,
    /** Самый низкий остаток месяца среди дней с расчётом. */
    val minBalance: BalancePoint?,
    /** Суммы по разделам (id раздела → сумма). */
    val bySection: Map<Long, Money>,
    /** Суммы по категориям и подкатегориям (id → сумма). */
    val byCategory: Map<Long, Money>,
    /**
     * Из [adjustments] — сверки с банком (остальное — подушка). Минус — денег оказалось меньше, чем по записям: это
     * «не разобрано», ушло неизвестно на что (этап 25); плюс — нашлось при сверке.
     */
    val checks: Money = Money.ZERO,
) {
    /** Итог месяца: пришло − ушло ± корректировки. */
    val net: Money get() = income - expense + adjustments

    /** Подушка за месяц: плюс — взяли из неё на карты, минус — отложили. */
    val cushion: Money get() = adjustments - checks
}

fun Forecast.monthSummary(month: YearMonth): MonthSummary {
    var income = 0L
    var expense = 0L
    var adjustments = 0L
    var checks = 0L
    val bySection = HashMap<Long, Long>()
    val byCategory = HashMap<Long, Long>()
    for (op in operations) {
        if (op.date !in month || op.status == OpStatus.SKIPPED) continue
        val categoryId = op.categoryId
        if (categoryId == null) {
            adjustments += op.effect.kopecks
            if (op.source == OperationSource.ADJUSTMENT) checks += op.effect.kopecks
            continue
        }
        val k = op.amount.kopecks
        if (op.kind == SectionKind.INCOME) income += k else expense += k
        val sectionId = budget.category(categoryId).sectionId
        bySection[sectionId] = (bySection[sectionId] ?: 0L) + k
        byCategory[categoryId] = (byCategory[categoryId] ?: 0L) + k
    }

    var minPoint: BalancePoint? = null
    var d = month.firstDay
    while (d <= month.lastDay) {
        val b = balanceOn(d)
        if (b != null && (minPoint == null || b < minPoint.balance)) minPoint = BalancePoint(d, b)
        d = d.plusDays(1)
    }

    return MonthSummary(
        month = month,
        income = Money(income),
        expense = Money(expense),
        adjustments = Money(adjustments),
        endBalance = balanceOn(month.lastDay),
        minBalance = minPoint,
        bySection = bySection.mapValues { Money(it.value) },
        byCategory = byCategory.mapValues { Money(it.value) },
        checks = Money(checks),
    )
}

/** План и факт по статье за месяц. */
data class PlanFact(val categoryId: Long, val plan: Money, val fact: Money) {
    /** Факт − план: плюс у расходов — перерасход. */
    val difference: Money get() = fact - plan
}

/**
 * План и факт по статьям за месяц (ТЗ 4.5).
 * План — вхождения и разовые операции, как их запланировали (по плановой дате);
 * факт — отмеченные как факт (по фактической дате). Трата «по факту» без плана входит только в факт.
 */
fun Forecast.planFact(month: YearMonth): List<PlanFact> {
    val plan = HashMap<Long, Long>()
    val fact = HashMap<Long, Long>()
    for (op in operations) {
        val categoryId = op.categoryId ?: continue
        val plannedDate = op.plannedDate
        val plannedAmount = op.plannedAmount
        if (plannedDate != null && plannedAmount != null && plannedDate in month) {
            plan[categoryId] = (plan[categoryId] ?: 0L) + plannedAmount.kopecks
        }
        if (op.status == OpStatus.FACT && op.date in month) {
            fact[categoryId] = (fact[categoryId] ?: 0L) + op.amount.kopecks
        }
    }
    return (plan.keys + fact.keys).sorted().map { id ->
        PlanFact(id, Money(plan[id] ?: 0L), Money(fact[id] ?: 0L))
    }
}

/** Месяцы горизонта: от месяца старта до месяца конца горизонта. */
fun Forecast.months(): List<YearMonth> {
    val result = mutableListOf<YearMonth>()
    var m = startDate.yearMonth
    val last = horizonEnd.yearMonth
    while (m <= last) {
        result += m
        m = m.plusMonths(1)
    }
    return result
}
