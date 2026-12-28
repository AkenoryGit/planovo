package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// Итоги месяца (этап 15а, из 18): «Ноябрь позади» — насколько уменьшились долги, главные статьи трат, сравнение
// с планом и одна мысль на следующий месяц. 1-го — уведомление и карточка на главной 3 дня.

/** Отклонение от плана заметно: от 500 ₽ и от 5 % плана (в отчёте месяца остальное — «как в плане»). */
fun isNotable(difference: Money, plan: Money): Boolean {
    val d = difference.abs()
    return d >= NOTABLE_MIN && d.kopecks * 100 >= plan.abs().kopecks * NOTABLE_PERCENT
}

val NOTABLE_MIN: Money = Money.rub(500)
const val NOTABLE_PERCENT = 5

/** Строка плана и факта заметно отличается от плана к дате. */
val PlanFactLine.notable: Boolean get() = isNotable(difference, planToDate)

/** Статья и сколько на неё ушло. */
data class CategoryTotal(val categoryId: Long, val amount: Money)

/**
 * Статья расходов против плана за прошедший месяц: [actual] — отмеченное «прошло» и неотмеченный план (как в
 * прогнозе: не отмечено — значит, прошло как в плане), [plan] — план месяца.
 */
data class Deviation(val categoryId: Long, val plan: Money, val actual: Money) {
    /** Плюс — потратили больше плана. */
    val difference: Money get() = actual - plan
}

/**
 * Итоги месяца [month]. [income], [expense] — пришло и ушло (отмеченное и неотмеченный план, как в прогнозе);
 * [expensePlan] — расходы по плану; [debtsPaid] — насколько уменьшились долги «Целей» за месяц (null — долги
 * не вписаны); [top] — главные статьи трат (до четырёх, без кредитов); [entered] — сколько трат внесено «прошло»; [over] и [under] — статьи расходов, заметно
 * больше и меньше плана (самые большие отклонения первыми); [thought] — одна мысль на следующий месяц.
 *
 * [unchecked] — сколько из [expense] пока только план без отметки ([uncheckedCount] операций): хвалить месяц, в котором
 * ничего не записано, нельзя. [unexplained] — «не разобрано»: на столько сверки с банком показали меньше денег, чем
 * по записям (минус — больше). Это тоже траты, просто без статьи, — итог месяца с ними верен.
 */
data class MonthResults(
    val month: YearMonth,
    val income: Money,
    val expense: Money,
    val expensePlan: Money,
    val debtsPaid: Money?,
    val top: List<CategoryTotal>,
    val entered: Int,
    /** Из них внесено из выписок банков (этап 16). */
    val fromStatements: Int = 0,
    val over: List<Deviation>,
    val under: List<Deviation>,
    val thought: String,
    val unchecked: Money = Money.ZERO,
    val uncheckedCount: Int = 0,
    val unexplained: Money = Money.ZERO,
) {
    /** Заголовок карточки и уведомления: «Ноябрь позади». */
    val title: String get() = Words.monthName(month.month).replaceFirstChar { it.uppercaseChar() } + " позади"

    /** Ушло всего: по статьям и «не разобрано». */
    val total: Money get() = expense + maxOf(Money.ZERO, unexplained)

    /** Расходы против плана вместе с «не разобрано»: плюс — потратили больше. */
    val expenseDifference: Money get() = total - expensePlan

    /** Больше половины трат месяца — план без отметки: это ещё не итоги. */
    val unconfirmed: Boolean get() = isUnconfirmed(expense, unchecked)

    /** Текст уведомления 1-го числа: одна строка. */
    val notificationText: String
        get() {
            if (unconfirmed) {
                return "Не подтверждено ${unchecked.formatShort()} ₽ из ${expense.formatShort()} ₽: это план, а не факт. " +
                    "Загрузите выписку — и итоги станут настоящими."
            }
            val parts = ArrayList<String>()
            debtsPaid?.takeIf { it > Money.ZERO }?.let { parts += "долги меньше на ${it.formatShort()} ₽" }
            parts += when {
                !isNotable(expenseDifference, expensePlan) -> "траты как в плане"
                expenseDifference > Money.ZERO -> "траты больше плана на ${expenseDifference.formatShort()} ₽"
                else -> "траты меньше плана на ${(-expenseDifference).formatShort()} ₽"
            }
            return parts.joinToString(" · ").replaceFirstChar { it.uppercaseChar() }
        }
}

/** Итоги прошедшего месяца [month]; [goals] — «Цели» на сегодня (для долгов). */
fun Forecast.monthResults(month: YearMonth, goals: Goals? = null): MonthResults {
    val report = monthReport(month)
    val expenseSections = report.sections.filter { !it.isIncome }
    val lines = expenseSections.flatMap { it.lines }
    val debtCategories = goals?.debts.orEmpty().mapTo(HashSet()) { it.debt.categoryId }
    val creditSections = budget.sections
        .filter { s -> s.kind == SectionKind.EXPENSE && CREDIT_WORDS.any { s.name.contains(it, ignoreCase = true) } }
        .mapTo(HashSet()) { it.id }
    val top = lines
        .filter { it.categoryId !in debtCategories && budget.category(it.categoryId).sectionId !in creditSections }
        .map { CategoryTotal(it.categoryId, it.fact + it.unchecked) }
        .filter { it.amount > Money.ZERO }
        .sortedByDescending { it.amount }
        .take(4)
    val deviations = lines
        .map { Deviation(it.categoryId, it.planToDate, it.fact + it.unchecked) }
        .filter { isNotable(it.difference, it.plan) }
    val over = deviations.filter { it.difference > Money.ZERO }.sortedByDescending { it.difference }
    val under = deviations.filter { it.difference < Money.ZERO }.sortedBy { it.difference }
    val expense = Money(expenseSections.sumOf { it.fact.kopecks + it.unchecked.kopecks })
    val expensePlan = Money(expenseSections.sumOf { it.planToDate.kopecks })
    val income = Money(report.sections.filter { it.isIncome }.sumOf { it.fact.kopecks + it.unchecked.kopecks })
    val debtsPaid = goals?.takeIf { it.debts.isNotEmpty() }?.let { g ->
        val before = month.firstDay.let { LocalDate.fromEpochDays(it.toEpochDays() - 1) }
        Money(g.debts.sumOf { (it.remainingOn(before) - it.remainingOn(month.lastDay)).kopecks })
    }
    val unchecked = Money(expenseSections.sumOf { it.unchecked.kopecks })
    val unexplained = -report.summary.checks
    return MonthResults(
        month = month,
        income = income,
        expense = expense,
        expensePlan = expensePlan,
        debtsPaid = debtsPaid,
        top = top,
        entered = operations.count {
            it.date.yearMonth == month && it.status == com.akenory.planovo.core.model.OpStatus.FACT &&
                it.kind == SectionKind.EXPENSE && it.categoryId != null && it.source != OperationSource.ADJUSTMENT
        },
        fromStatements = operations.count {
            it.date.yearMonth == month && it.status == com.akenory.planovo.core.model.OpStatus.FACT &&
                it.source == OperationSource.ONE_OFF && it.note.startsWith(com.akenory.planovo.core.statement.Reconcile.NOTE_PREFIX)
        },
        over = over,
        under = under,
        thought = thought(expense, expensePlan, over, debtsPaid, unchecked, maxOf(Money.ZERO, unexplained)),
        unchecked = unchecked,
        uncheckedCount = operations.count { it.needsCheck && it.kind == SectionKind.EXPENSE && it.date.yearMonth == month },
        unexplained = unexplained,
    )
}

private fun isUnconfirmed(expense: Money, unchecked: Money): Boolean =
    unchecked > Money.ZERO && unchecked.kopecks * 2 > expense.kopecks

private val CREDIT_WORDS = listOf("кредит", "ипотек", "долг")

/** Одна мысль на следующий месяц — по самому заметному. */
private fun Forecast.thought(
    expense: Money,
    plan: Money,
    over: List<Deviation>,
    debtsPaid: Money?,
    unchecked: Money,
    unexplained: Money,
): String {
    val first = over.firstOrNull()
    val difference = expense + unexplained - plan
    return when {
        isUnconfirmed(expense, unchecked) ->
            "Большая часть трат не подтверждена: это план, а не факт. Загрузите выписку банка или ответьте в «Разборе» — " +
                "тогда итоги будут настоящими."
        // Больше любого перерасхода — значит, искать надо здесь.
        isNotable(unexplained, plan) && unexplained > (first?.difference ?: Money.ZERO) ->
            "${unexplained.formatShort()} ₽ ушли сверх записей. На что — подскажет выписка банка."
        first != null && isNotable(difference, plan) && difference > Money.ZERO ->
            "Больше всего сверх плана — «${budget.category(first.categoryId).name}»: " +
                "на ${first.difference.formatShort()} ₽. Поднять план или ужаться?"
        isNotable(difference, plan) && difference < Money.ZERO ->
            "Траты меньше плана на ${(-difference).formatShort()} ₽ — их можно направить на долг или в подушку."
        first != null ->
            "«${budget.category(first.categoryId).name}» — больше плана на ${first.difference.formatShort()} ₽, " +
                "остальное уложилось. Проверьте план этой статьи."
        // «Как в плане» здесь мало что значит: неотмеченное и есть план.
        unchecked.kopecks * 5 > expense.kopecks -> "Без отметки ${unchecked.formatShort()} ₽, остальное прошло по плану."
        debtsPaid != null && debtsPaid > Money.ZERO -> "Месяц прошёл по плану, долги стали меньше. Так держать."
        else -> "Месяц прошёл по плану. Так держать."
    }
}

/** Карточка итогов на главной: 1–3 числа — за прошлый месяц, если в нём был расчёт; иначе null. */
fun Forecast.monthResultsCard(goals: Goals? = null, days: Int = 3): MonthResults? {
    if (today.dayOfMonth > days) return null
    val previous = today.yearMonth.plusMonths(-1)
    if (previous.lastDay < startDate) return null
    return monthResults(previous, goals)
}
