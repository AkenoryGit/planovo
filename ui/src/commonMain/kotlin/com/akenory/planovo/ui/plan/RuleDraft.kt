package com.akenory.planovo.ui.plan

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.daysInMonth
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.WeekendShift
import com.akenory.planovo.core.text.AmountInput
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

/** Тип расписания в редакторе (ТЗ 4.2). */
enum class ScheduleType(val title: String) {
    MONTHLY("Каждый месяц"),
    LAST_DAY("Последний день"),
    WEEKLY("По дням недели"),
    DAILY("Каждый день"),
    EVERY_N("Каждые N дней"),
    YEARLY("Раз в год"),
}

enum class EndType(val title: String) { NEVER("Без конца"), DATE("До даты"), COUNT("N раз") }

/** Поля редактора, у которых бывает ошибка. */
enum class Field { CATEGORY, AMOUNT, DAY, WEEKDAYS, EVERY_N, END_DATE, COUNT, LAST_AMOUNT }

/**
 * Черновик редактора регулярной (ТЗ 5.4): поля как их ввели. Живёт в модели экрана,
 * поэтому складывание Fold не теряет введённое. [rule] — правило из черновика или ошибки по полям.
 */
data class RuleDraft(
    /** null — новая регулярная. */
    val ruleId: Long? = null,
    val income: Boolean = false,
    val categoryId: Long? = null,
    val title: String = "",
    val amount: String = "",
    val type: ScheduleType = ScheduleType.MONTHLY,
    val day: String = "",
    val month: Int = 1,
    val weekdays: Set<Int> = emptySet(),
    val everyN: String = "",
    val start: LocalDate,
    val endType: EndType = EndType.NEVER,
    val endDate: LocalDate? = null,
    val count: String = "",
    val lastAmount: String = "",
    val shift: WeekendShift = WeekendShift.NONE,
    val note: String = "",
    /** «Запас на непредвиденное»: прошедшие дни без отметки исчезают сами. */
    val reserve: Boolean = false,
) {
    /** Ошибки по полям (ТЗ 6: подсказка под полем, «Сохранить» неактивна). */
    val errors: Map<Field, String> by lazy { validate() }

    val isValid: Boolean get() = errors.isEmpty()

    private fun number(text: String): Int? = text.trim().toIntOrNull()

    private fun validate(): Map<Field, String> {
        val e = LinkedHashMap<Field, String>()
        if (categoryId == null) e[Field.CATEGORY] = "Выберите статью"
        val sum = Money.parse(amount)
        if (sum == null || sum <= Money.ZERO) e[Field.AMOUNT] = "Сумма больше нуля"
        when (type) {
            ScheduleType.MONTHLY -> if (number(day)?.let { it in 1..31 } != true) e[Field.DAY] = "Число от 1 до 31"
            ScheduleType.YEARLY -> if (number(day)?.let { it in 1..daysInMonth(2000, month) } != true) {
                e[Field.DAY] = "В этом месяце нет такого числа"
            }
            ScheduleType.WEEKLY -> if (weekdays.isEmpty()) e[Field.WEEKDAYS] = "Выберите хотя бы один день"
            ScheduleType.EVERY_N -> if (number(everyN)?.let { it >= 1 } != true) e[Field.EVERY_N] = "Интервал — от 1 дня"
            ScheduleType.LAST_DAY, ScheduleType.DAILY -> Unit
        }
        when (endType) {
            EndType.DATE -> when (val d = endDate) {
                null -> e[Field.END_DATE] = "Выберите дату конца"
                else -> if (d < start) e[Field.END_DATE] = "Конец раньше начала"
            }
            EndType.COUNT -> if (number(count)?.let { it >= 1 } != true) e[Field.COUNT] = "Сколько раз — от 1"
            EndType.NEVER -> Unit
        }
        if (endType != EndType.NEVER && lastAmount.isNotBlank()) {
            val last = Money.parse(lastAmount)
            if (last == null || last <= Money.ZERO) e[Field.LAST_AMOUNT] = "Не похоже на сумму"
        }
        return e
    }

    /** Правило из черновика; null — есть ошибки. Номер — [ruleId] (у новой 0, его даст ядро). */
    fun toRule(): Rule? {
        if (!isValid) return null
        val schedule = when (type) {
            ScheduleType.MONTHLY -> Schedule.MonthlyOnDay(number(day)!!)
            ScheduleType.LAST_DAY -> Schedule.LastDayOfMonth
            ScheduleType.WEEKLY -> Schedule.Weekly(weekdays.map { DayOfWeek(it) }.toSet())
            ScheduleType.DAILY -> Schedule.Daily
            ScheduleType.EVERY_N -> Schedule.EveryNDays(number(everyN)!!)
            ScheduleType.YEARLY -> Schedule.Yearly(month, number(day)!!)
        }
        val end = when (endType) {
            EndType.NEVER -> RuleEnd.Never
            EndType.DATE -> RuleEnd.OnDate(endDate!!)
            EndType.COUNT -> RuleEnd.AfterCount(number(count)!!)
        }
        return Rule(
            id = ruleId ?: 0,
            categoryId = categoryId!!,
            amount = Money.parse(amount)!!,
            schedule = schedule,
            start = start,
            end = end,
            lastAmount = if (endType == EndType.NEVER) null else lastAmount.takeIf { it.isNotBlank() }?.let { Money.parse(it) },
            weekendShift = shift,
            title = title.trim(),
            note = note.trim(),
            reserve = reserve,
        )
    }

    companion object {
        /** Новая регулярная: каждый месяц в сегодняшнее число, с сегодня, без конца. */
        fun new(today: LocalDate, income: Boolean = false) = RuleDraft(
            income = income,
            day = today.dayOfMonth.toString(),
            month = today.monthNumber,
            weekdays = setOf(today.dayOfWeek.isoDayNumber),
            start = today,
        )

        /** Черновик существующей регулярной. */
        fun of(rule: Rule, budget: Budget): RuleDraft {
            val s = rule.schedule
            val e = rule.end
            return RuleDraft(
                ruleId = rule.id,
                income = budget.kindOf(rule.categoryId) == SectionKind.INCOME,
                categoryId = rule.categoryId,
                title = rule.title,
                amount = AmountInput.display(AmountInput.of(rule.amount)),
                type = when (s) {
                    is Schedule.MonthlyOnDay -> ScheduleType.MONTHLY
                    Schedule.LastDayOfMonth -> ScheduleType.LAST_DAY
                    is Schedule.Weekly -> ScheduleType.WEEKLY
                    Schedule.Daily -> ScheduleType.DAILY
                    is Schedule.EveryNDays -> ScheduleType.EVERY_N
                    is Schedule.Yearly -> ScheduleType.YEARLY
                },
                day = when (s) {
                    is Schedule.MonthlyOnDay -> s.day.toString()
                    is Schedule.Yearly -> s.day.toString()
                    else -> rule.start.dayOfMonth.toString()
                },
                month = (s as? Schedule.Yearly)?.month ?: rule.start.monthNumber,
                weekdays = (s as? Schedule.Weekly)?.days?.map { it.isoDayNumber }?.toSet() ?: setOf(rule.start.dayOfWeek.isoDayNumber),
                everyN = (s as? Schedule.EveryNDays)?.n?.toString() ?: "",
                start = rule.start,
                endType = when (e) {
                    RuleEnd.Never -> EndType.NEVER
                    is RuleEnd.OnDate -> EndType.DATE
                    is RuleEnd.AfterCount -> EndType.COUNT
                },
                endDate = (e as? RuleEnd.OnDate)?.date,
                count = (e as? RuleEnd.AfterCount)?.count?.toString() ?: "",
                lastAmount = rule.lastAmount?.let { AmountInput.display(AmountInput.of(it)) } ?: "",
                shift = rule.weekendShift,
                note = rule.note,
                reserve = rule.reserve,
            )
        }
    }
}
