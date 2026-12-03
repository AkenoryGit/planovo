package com.akenory.planovo.core.model

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calendar.RussianCalendar
import kotlinx.datetime.LocalDate

/** Что заводится при «Начать с нуля» (ТЗ 5.6): 5 разделов, как в таблице, и несколько статей. */
object Defaults {
    val sections: List<Section> = listOf(
        Section(1, "Доходы", SectionKind.INCOME, 0),
        Section(2, "Кредиты и ипотеки", SectionKind.EXPENSE, 1),
        Section(3, "Обязательные", SectionKind.EXPENSE, 2),
        Section(4, "Повседневные", SectionKind.EXPENSE, 3),
        Section(5, "Разовые покупки", SectionKind.EXPENSE, 4),
    )

    val categories: List<Category> = listOf(
        Category(101, 1, "Зарплата", order = 0),
        Category(102, 1, "Прочие доходы", order = 1),
        Category(201, 2, "Кредиты", order = 0),
        Category(301, 3, "Коммунальные и связь", order = 0),
        Category(401, 4, "Продукты", order = 0),
        Category(402, 4, "Транспорт", order = 1),
        Category(403, 4, "Прочее", order = 2),
        Category(501, 5, "Покупки", order = 0),
    )

    /** Новый бюджет: остаток [startBalance] на конец дня [startDate], встроенный календарь РФ. */
    fun newBudget(startDate: LocalDate, startBalance: Money, creditLimit: Money): Budget = Budget(
        account = Account(startDate, startBalance, creditLimit),
        sections = sections,
        categories = categories,
        calendar = RussianCalendar.days,
    )
}

/** Если в данных нет производственного календаря — подставляется встроенный календарь РФ. */
fun Budget.withBuiltInCalendar(): Budget =
    if (calendar.isEmpty()) copy(calendar = RussianCalendar.days) else this

/** Сводка «что в данных» — для подтверждения импорта и восстановления (ТЗ 9). */
data class BudgetStats(
    val startDate: LocalDate,
    val startBalance: Money,
    val sections: Int,
    val categories: Int,
    val rules: Int,
    val edits: Int,
    val operations: Int,
    val purchases: Int,
    val adjustments: Int,
    val lastAdjustment: LocalDate?,
    val calendarDays: Int,
)

val Budget.stats: BudgetStats
    get() = BudgetStats(
        startDate = account.startDate,
        startBalance = account.startBalance,
        sections = sections.size,
        categories = categories.size,
        rules = rules.size,
        edits = edits.size,
        operations = oneOffs.size,
        purchases = purchases.size,
        adjustments = adjustments.size,
        lastAdjustment = adjustments.maxOfOrNull { it.date },
        calendarDays = calendar.size,
    )
