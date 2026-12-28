package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// «Ещё» → «Отчёты» → месяц подробно (ТЗ 4.5, 5.5): план, факт и разница по статьям и подкатегориям,
// итоги по разделам, корректировки — отдельной строкой.

/** Прошедший, текущий или будущий месяц: от этого зависит, с каким планом сравнивать факт. */
enum class MonthState { PAST, CURRENT, FUTURE }

/**
 * План и факт статьи (с подкатегориями — [subs]) или подкатегории за месяц.
 * [plan] — всё, что запланировано на месяц (по плановой дате и сумме); [planToDate] — то, что
 * по плану уже должно было пройти (у прошлого месяца — весь план, у текущего — с датой по сегодня:
 * оплаченное заранее — уже да, перенесённое на потом — ещё нет);
 * [fact] — отмеченное «прошло» (по фактической дате); [unchecked] — прошедший план без отметки.
 */
data class PlanFactLine(
    val categoryId: Long,
    val plan: Money,
    val planToDate: Money,
    val fact: Money,
    val unchecked: Money,
    val subs: List<PlanFactLine> = emptyList(),
) {
    /** Факт − план к дате: у расходов плюс — перерасход, у доходов — больше плана. */
    val difference: Money get() = fact - planToDate
}

data class SectionPlanFact(
    val section: Section,
    val plan: Money,
    val planToDate: Money,
    val fact: Money,
    val unchecked: Money,
    val lines: List<PlanFactLine>,
) {
    val difference: Money get() = fact - planToDate
}

data class MonthReport(
    val summary: MonthSummary,
    val state: MonthState,
    /** По какую дату план сравнивается с фактом; null — месяц ещё не начался. */
    val asOf: LocalDate?,
    val sections: List<SectionPlanFact>,
    /** Корректировки счёта за месяц — своими строками. */
    val adjustments: List<Operation>,
)

private class Sums {
    var plan = 0L
    var planToDate = 0L
    var fact = 0L
    var unchecked = 0L
    val isEmpty: Boolean get() = plan == 0L && fact == 0L && unchecked == 0L
}

fun Forecast.monthReport(month: YearMonth): MonthReport {
    val current = today.yearMonth
    val state = when {
        month < current -> MonthState.PAST
        month == current -> MonthState.CURRENT
        else -> MonthState.FUTURE
    }
    val asOf = when (state) {
        MonthState.PAST -> month.lastDay
        MonthState.CURRENT -> today
        MonthState.FUTURE -> null
    }
    val byCategory = HashMap<Long, Sums>()
    val adjustments = ArrayList<Operation>()
    for (op in operations) {
        val categoryId = op.categoryId
        if (categoryId == null) {
            if (op.date in month && op.status != OpStatus.SKIPPED) adjustments += op
            continue
        }
        // До даты старта и в неё — история, уже учтённая в сумме на старте: прошло как в плане
        // (внесённое из таблицы фактом без плана — тоже).
        val history = op.date <= startDate && op.status != OpStatus.SKIPPED
        val plannedDate = op.plannedDate ?: op.date.takeIf { history }
        val plannedAmount = op.plannedAmount ?: op.amount.takeIf { history }
        val planned = plannedDate != null && plannedAmount != null && plannedDate in month
        val fact = (op.status == OpStatus.FACT || history) && op.date in month
        val unchecked = op.needsCheck && op.date in month
        if (!planned && !fact && !unchecked) continue
        val s = byCategory.getOrPut(categoryId) { Sums() }
        if (planned) {
            s.plan += plannedAmount!!.kopecks
            // «Должно было пройти к дате»: в текущем месяце — по нынешней дате операции (оплаченное заранее —
            // уже прошло, перенесённое на потом — ещё нет); у бюджета периода — по дню плана, а не по остатку,
            // который переехал на завтра; пропущенное — по плановой дате.
            val due = when {
                asOf == null -> false
                state != MonthState.CURRENT || op.status == OpStatus.SKIPPED -> plannedDate!! <= asOf
                else -> op.planDay <= asOf
            }
            if (due) s.planToDate += plannedAmount.kopecks
        }
        if (fact) s.fact += op.amount.kopecks
        if (unchecked) s.unchecked += op.amount.kopecks
    }

    fun line(id: Long, s: Sums, subs: List<PlanFactLine> = emptyList()) =
        PlanFactLine(id, Money(s.plan), Money(s.planToDate), Money(s.fact), Money(s.unchecked), subs)

    val sections = budget.sections.sortedBy { it.order }.mapNotNull { section ->
        val roots = budget.categories
            .filter { it.sectionId == section.id && it.parentId == null }
            .sortedWith(compareBy({ it.order }, { it.id }))
        val lines = roots.mapNotNull { root ->
            val subs = budget.categories
                .filter { it.parentId == root.id }
                .sortedWith(compareBy({ it.order }, { it.id }))
                .mapNotNull { sub -> byCategory[sub.id]?.takeUnless { it.isEmpty }?.let { line(sub.id, it) } }
            val own = byCategory[root.id] ?: Sums()
            val total = Sums().apply {
                plan = own.plan + subs.sumOf { it.plan.kopecks }
                planToDate = own.planToDate + subs.sumOf { it.planToDate.kopecks }
                fact = own.fact + subs.sumOf { it.fact.kopecks }
                unchecked = own.unchecked + subs.sumOf { it.unchecked.kopecks }
            }
            if (total.isEmpty) null else line(root.id, total, subs)
        }
        if (lines.isEmpty()) return@mapNotNull null
        SectionPlanFact(
            section = section,
            plan = Money(lines.sumOf { it.plan.kopecks }),
            planToDate = Money(lines.sumOf { it.planToDate.kopecks }),
            fact = Money(lines.sumOf { it.fact.kopecks }),
            unchecked = Money(lines.sumOf { it.unchecked.kopecks }),
            lines = lines,
        )
    }
    return MonthReport(monthSummary(month), state, asOf, sections, adjustments)
}

/** Доход или расход раздела отчёта. */
val SectionPlanFact.isIncome: Boolean get() = section.kind == SectionKind.INCOME
