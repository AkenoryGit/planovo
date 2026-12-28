package com.akenory.planovo.core.model

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calendar.RussianCalendar
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth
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

    /**
     * Новый бюджет по ответам первого запуска (этап 20): «сколько приходит» — зарплата 10-го, «есть кредиты» —
     * платёж 15-го, «сколько уходит» (без кредита) — повседневные траты раз в неделю, по понедельникам. Цифры
     * примерные: подсказка «уточните по статьям» — в названии регулярной. Без ответов — пустые статьи, как раньше.
     */
    fun newBudget(startDate: LocalDate, answers: StartAnswers): Budget {
        val base = newBudget(startDate, answers.balance, answers.creditLimit)
        val rules = buildList {
            answers.income?.takeIf { it > Money.ZERO }?.let {
                add(Rule(Ids.next(), 101, it, Schedule.MonthlyOnDay(10), firstOnDay(startDate, 10), title = "Примерно — уточните"))
            }
            val loan = answers.loanPayment?.takeIf { it > Money.ZERO }
            loan?.let { add(Rule(Ids.next(), 201, it, Schedule.MonthlyOnDay(15), firstOnDay(startDate, 15), title = "Платёж по кредитам — уточните")) }
            answers.spend?.takeIf { it > Money.ZERO }?.let { spend ->
                val everyday = spend - (loan ?: Money.ZERO)
                if (everyday > Money.ZERO) {
                    val weekly = Money(everyday.kopecks * 12 / 52 / 100 * 100)
                    add(
                        Rule(
                            Ids.next(), 403, weekly, Schedule.Weekly(setOf(kotlinx.datetime.DayOfWeek.MONDAY)),
                            nextMonday(startDate), title = "Примерно в неделю — разложите по статьям",
                        ),
                    )
                }
            }
        }
        return base.copy(rules = rules)
    }

    /** Название регулярной — подсказка первого запуска, а не имя платежа. */
    fun isHint(title: String): Boolean = title.contains("уточните") || title.contains("разложите")

    /** Первая дата с числом [day] после [after]. */
    private fun firstOnDay(after: LocalDate, day: Int): LocalDate {
        val ym = after.yearMonth
        val here = ym.dayClamped(day)
        return if (here > after) here else ym.plusMonths(1).dayClamped(day)
    }

    private fun nextMonday(after: LocalDate): LocalDate {
        var d = after.plusDays(1)
        while (d.dayOfWeek != kotlinx.datetime.DayOfWeek.MONDAY) d = d.plusDays(1)
        return d
    }
}

/**
 * Ответы первого запуска (этап 20): сумма на старте и лимиты кредиток; по желанию — сколько примерно
 * приходит и уходит в месяц и платёж по кредитам в месяц (null — «нет» или не ответили).
 */
data class StartAnswers(
    val balance: Money,
    val creditLimit: Money = Money.ZERO,
    val income: Money? = null,
    val spend: Money? = null,
    val loanPayment: Money? = null,
)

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
    /** День последней сверки с банком — тот, когда её вводили, а не вечер, на который она записана. */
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
        lastAdjustment = adjustments.maxByOrNull { it.date }?.let { CheckNote.parse(it.note)?.date ?: it.date },
        calendarDays = calendar.size,
    )
