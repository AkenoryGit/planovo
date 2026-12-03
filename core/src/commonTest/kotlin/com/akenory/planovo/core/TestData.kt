package com.akenory.planovo.core

import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import kotlinx.datetime.LocalDate

/** «2026-10-10» → дата. */
fun d(text: String): LocalDate = LocalDate.parse(text)

fun rub(rubles: Long) = Money.rub(rubles)

/** Маленький бюджет для тестов: раздел доходов (1) и расходов (2), категории 10 (доход) и 20, 21 (расходы). */
object TestData {
    val sections = listOf(
        Section(1, "Доходы", SectionKind.INCOME, 0),
        Section(2, "Расходы", SectionKind.EXPENSE, 1),
    )
    val categories = listOf(
        Category(10, 1, "Зарплата"),
        Category(20, 2, "Кредит"),
        Category(21, 2, "Еда домой"),
    )
    const val SALARY = 10L
    const val LOAN = 20L
    const val FOOD = 21L

    fun budget(
        start: String,
        balance: Money,
        rules: List<Rule> = emptyList(),
        creditLimit: Money = Money.ZERO,
    ) = Budget(
        account = Account(d(start), balance, creditLimit),
        sections = sections,
        categories = categories,
        rules = rules,
    )

    fun rule(
        id: Long,
        category: Long,
        amount: Money,
        schedule: Schedule,
        start: String,
        end: RuleEnd = RuleEnd.Never,
        lastAmount: Money? = null,
    ) = Rule(id, category, amount, schedule, d(start), end, lastAmount)
}
