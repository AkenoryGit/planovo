package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.isoDayNumber

// Уведомления (ТЗ 8 и этап 15а): когда напомнить и что написать. Расписание и показ — в приложении.

enum class ReminderKind {
    /** Ежедневно в 21:00, если за день ничего не внесено и не отмечено. */
    ENTER_SPENDING,

    /** Накануне в 20:00, если завтра есть крупные операции. */
    BIG_DAY,

    /** В 9:00, если вчерашний план не отмечен. */
    UNCHECKED,

    /** Когда прогноз впервые уходит ниже «минус лимит» в ближайшие 30 дней. */
    THREAT,

    /** Если корректировки не было 7 дней. */
    CHECK_BANK,

    /** Недельный разбор (этап 15а): в воскресенье в 19:00; день и час — в настройках. */
    WEEK_REVIEW,

    /** Итоги месяца (этап 15а): 1-го числа в 10:00 — «Ноябрь позади». */
    MONTH_RESULTS,
}

/** Уведомление: заголовок, текст и дата, на которую открыть ленту (если нужна). */
data class Reminder(val kind: ReminderKind, val title: String, val text: String, val date: LocalDate? = null)

/** «Внесите траты»: [lastChange] — день последней правки данных; сегодня правок не было — напомнить. */
fun Forecast.enterSpendingReminder(lastChange: LocalDate?): Reminder? =
    if (lastChange != null && lastChange >= today) null
    else Reminder(ReminderKind.ENTER_SPENDING, "Внесите траты за сегодня", "Пара касаний — и прогноз снова точный.")

/** «Крупный день» накануне: «Завтра: придёт +139 100 ₽, уйдёт −87 420 ₽». */
fun Forecast.bigDayReminder(): Reminder? {
    val tomorrow = today.plusDays(1)
    if (tomorrow !in this) return null
    val ops = operationsOn(tomorrow).filter { it.categoryId != null && it.status != OpStatus.SKIPPED }
    val large = budget.settings.largeOperation
    if (ops.none { it.amount.abs() >= large }) return null
    val income = Money(ops.filter { it.kind == SectionKind.INCOME }.sumOf { it.amount.kopecks })
    val expense = Money(ops.filter { it.kind != SectionKind.INCOME }.sumOf { it.amount.kopecks })
    val parts = listOfNotNull(
        income.takeIf { it != Money.ZERO }?.let { "придёт ${it.format(showPlus = true)}" },
        expense.takeIf { it != Money.ZERO }?.let { "уйдёт ${(-it).format()}" },
    )
    return Reminder(ReminderKind.BIG_DAY, "Завтра крупный день", "Завтра: ${parts.joinToString(", ")}", tomorrow)
}

/** «Не отмечено»: вчерашние операции по плану без отметки. */
fun Forecast.uncheckedReminder(): Reminder? {
    val yesterday = today.plusDays(-1)
    val n = operations.count { it.needsCheck && it.date == yesterday }
    if (n == 0) return null
    return Reminder(ReminderKind.UNCHECKED, "Не отмечено", "Вчера ${Words.operations(n)} по плану без отметки")
}

/** Первый день ниже «минус лимит» в ближайшие [days] дней; null — такого нет. */
fun Forecast.threatWithin(days: Int = 30): BalancePoint? =
    firstBelowLimit()?.takeIf { today.daysUntil(it.date) <= days }

/**
 * «Угроза»: напомнить, только когда угроза появилась впервые — раньше её не было ([previous] == null).
 * Пока она остаётся, повторно не напоминаем.
 */
fun Forecast.threatReminder(previous: LocalDate?): Reminder? {
    val p = threatWithin() ?: return null
    if (previous != null) return null
    val days = today.daysUntil(p.date)
    val text = "${Words.inDays(days).replaceFirstChar { it.uppercaseChar() }} не хватит даже кредитных лимитов: " +
        "${p.balance.format()} на ${Words.short(p.date)}"
    return Reminder(ReminderKind.THREAT, "Не хватит даже лимитов", text, p.date)
}

/** «Пора сверить»: корректировки не было 7 дней — напоминаем на 7-й, 14-й, 21-й… день. */
fun Forecast.checkBankReminder(): Reminder? {
    val last = budget.adjustments.filter { it.date <= today }.maxOfOrNull { it.date } ?: startDate
    val days = last.daysUntil(today)
    if (days < 7 || days % 7 != 0) return null
    return Reminder(ReminderKind.CHECK_BANK, "Пора сверить остаток с банком", "Последняя сверка — ${Words.daysAgo(days)}")
}

/**
 * «Неделя позади» в день разбора [weekDay] (1 — понедельник … 7 — воскресенье): что отметить и проверить.
 * В другие дни — null (напоминание проверяется каждый день в своё время).
 */
fun Forecast.weekReviewReminder(weekDay: Int): Reminder? {
    if (today.dayOfWeek.isoDayNumber != weekDay) return null
    val w = weekReview()
    val parts = listOfNotNull(
        w.asPlanned.size.takeIf { it > 0 }?.let { "как в плане — ${Words.operations(it)}" },
        (w.envelopes.size + w.different.size).takeIf { it > 0 }?.let { "проверить — $it" },
    )
    val text = if (parts.isEmpty()) "Всё отмечено. Сверьте остаток с банком — и неделя закрыта."
    else parts.joinToString(", ").replaceFirstChar { it.uppercaseChar() } + ". Пара минут — и прогноз снова точный."
    return Reminder(ReminderKind.WEEK_REVIEW, "Неделя позади", text)
}

/** Итоги месяца 1-го числа: «Ноябрь позади» и одна строка; [goals] — для долгов. В другие дни — null. */
fun Forecast.monthResultsReminder(goals: Goals? = null): Reminder? {
    if (today.dayOfMonth != 1) return null
    val r = monthResultsCard(goals, days = 1) ?: return null
    return Reminder(ReminderKind.MONTH_RESULTS, r.title, r.notificationText)
}

/** Напоминания по часам; «Угроза» приходит после правок, а не по часам. */
val TIMED_REMINDERS = listOf(
    ReminderKind.ENTER_SPENDING, ReminderKind.BIG_DAY, ReminderKind.UNCHECKED, ReminderKind.CHECK_BANK,
    ReminderKind.WEEK_REVIEW, ReminderKind.MONTH_RESULTS,
)

/** Напоминание по расписанию: когда показать ([at] — время телефона) и что. */
data class PlannedReminder(val at: LocalDateTime, val reminder: Reminder)

/**
 * Напоминания на [days] дней вперёд — для iPhone: там приложение не просыпается само в 21:00, поэтому
 * система показывает заранее поставленные уведомления, а приложение пересоставляет их при каждой правке
 * и при каждом открытии (шаг 12.3). Каждый день считается так, как Android посчитал бы его в момент
 * напоминания: прогноз на тот день, последняя правка — [lastEdit] (позже правок ещё не было; будет правка —
 * список составят заново). Включённые виды — [enabled], время — [minutes] (минуты от полуночи);
 * сроки не позже [now] пропускаются. [weekDay] — день недельного разбора (1 — понедельник … 7 — воскресенье).
 */
fun planReminders(
    budget: Budget,
    now: LocalDateTime,
    enabled: Set<ReminderKind>,
    minutes: (ReminderKind) -> Int,
    lastEdit: LocalDate?,
    days: Int = 7,
    weekDay: Int = 7,
): List<PlannedReminder> {
    val kinds = TIMED_REMINDERS.filter { it in enabled }
    if (kinds.isEmpty()) return emptyList()
    val out = ArrayList<PlannedReminder>()
    for (i in 0 until days) {
        val day = now.date.plusDays(i)
        val f = runCatching { Forecast(budget, day) }.getOrNull() ?: continue
        for (kind in kinds) {
            val m = minutes(kind)
            val at = LocalDateTime(day.year, day.monthNumber, day.dayOfMonth, m / 60, m % 60)
            if (at <= now) continue
            val reminder = when (kind) {
                ReminderKind.ENTER_SPENDING -> f.enterSpendingReminder(lastEdit)
                ReminderKind.BIG_DAY -> f.bigDayReminder()
                ReminderKind.UNCHECKED -> f.uncheckedReminder()
                ReminderKind.CHECK_BANK -> f.checkBankReminder()
                ReminderKind.WEEK_REVIEW -> f.weekReviewReminder(weekDay)
                ReminderKind.MONTH_RESULTS -> if (day.dayOfMonth == 1) f.monthResultsReminder(budget.goals(day)) else null
                ReminderKind.THREAT -> null
            } ?: continue
            out += PlannedReminder(at, reminder)
        }
    }
    return out.sortedBy { it.at }
}

