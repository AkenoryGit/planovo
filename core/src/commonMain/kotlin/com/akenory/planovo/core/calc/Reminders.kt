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

// Уведомления (ТЗ 8, этапы 15а и 25): когда напомнить и что написать. Расписание и показ — в приложении.
// Этап 25: семьдесят шесть напоминаний в месяц — это шум, их перестают читать. Остались платежи с названиями
// (накануне и наутро) и один разбор в неделю.

/** Вид напоминания; [title] и [hint] — как он называется в настройках Planovo и в каналах Android. */
enum class ReminderKind(val title: String, val hint: String) {
    /** Вечером в 21:00, когда записей нет уже два дня, — один раз, а не каждый вечер. */
    ENTER_SPENDING("Внести траты", "один раз, если записей нет два дня"),

    /** Накануне в 20:00, если завтра крупный платёж или поступление: какие и на сколько. */
    BIG_DAY("Крупный день", "накануне: какие платежи завтра и на сколько"),

    /** В 9:00, если вчера был крупный платёж, а отметки нет: «Прошло» — прямо в уведомлении. */
    UNCHECKED("Вчерашние платежи", "крупный платёж не отмечен: «Прошло» — прямо в уведомлении"),

    /** Когда прогноз впервые уходит ниже «минус лимит» в ближайшие 30 дней. */
    THREAT("Угроза", "когда впервые видно, что в ближайшие 30 дней не хватит даже кредиток"),

    /** Сверки не было 7 дней — если недельный разбор выключен: он спрашивает о том же. */
    CHECK_BANK("Пора сверить", "если сверки с банком не было 7 дней, а недельный разбор выключен"),

    /** Недельный разбор (этап 15а): в воскресенье в 19:00; день и час — в настройках. */
    WEEK_REVIEW("Неделя позади", "раз в неделю: что осталось отметить и сверка с банком"),

    /** Итоги месяца (этап 15а): 1-го числа в 10:00 — «Ноябрь позади». */
    MONTH_RESULTS("Итоги месяца", "1-го числа: как прошёл прошлый месяц"),
}

/**
 * Уведомление: заголовок, текст и дата, на которую открыть ленту (если нужна).
 * [done] — что отметит кнопка «Прошло» прямо в уведомлении; пусто — кнопки нет.
 */
data class Reminder(
    val kind: ReminderKind,
    val title: String,
    val text: String,
    val date: LocalDate? = null,
    val done: List<Operation> = emptyList(),
) {
    /** Надпись на кнопке уведомления. */
    val doneText: String get() = if (done.size > 1) "Всё прошло" else "Прошло"
}

/** «Внесите траты» — один раз, когда записей нет [SILENT_DAYS] дня: [lastChange] — день последней правки данных. */
fun Forecast.enterSpendingReminder(lastChange: LocalDate?): Reminder? =
    if ((lastChange ?: startDate).daysUntil(today) != SILENT_DAYS) null
    else Reminder(
        ReminderKind.ENTER_SPENDING, "Внесите траты",
        "Записей нет ${Words.days(SILENT_DAYS)}. Пара касаний — и прогноз снова точный.",
    )

private const val SILENT_DAYS = 2

/** Накануне крупного дня — что именно завтра: «Ипотека, Квартплата и ещё 12 на 86 044 ₽». */
fun Forecast.bigDayReminder(): Reminder? {
    val tomorrow = today.plusDays(1)
    if (tomorrow !in this) return null
    val day = PaymentDay(tomorrow, payments(tomorrow).filter { it.status == OpStatus.PLAN })
    if (day.operations.none { it.amount >= budget.settings.largeOperation }) return null
    val payments = day.operations.count { it.kind == SectionKind.EXPENSE }
    val title = when {
        payments == 0 -> "Завтра поступление"
        payments < day.operations.size -> "Завтра поступление и платежи"
        payments == 1 -> "Завтра платёж"
        else -> "Завтра платежи"
    }
    return Reminder(ReminderKind.BIG_DAY, title, day.text(budget), tomorrow)
}

/**
 * Вчерашние крупные платежи без отметки: ответить можно прямо в уведомлении. Мелкие и повседневные подождут
 * недельного разбора, а в перерыве (записей нет неделю) молчим: там поможет только «Начать с сегодня».
 */
fun Forecast.uncheckedReminder(): Reminder? {
    val yesterday = today.plusDays(-1)
    val large = budget.settings.largeOperation
    val ops = payments(yesterday).filter { it.needsCheck && !it.beforeCheck && it.amount >= large }
    if (ops.isEmpty() || pause() != null) return null
    val text = PaymentDay(yesterday, ops).text(budget) + if (ops.size == 1) ". Прошло?" else ". Всё прошло?"
    return Reminder(ReminderKind.UNCHECKED, "Вчера по плану", text, yesterday, done = ops)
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

/**
 * «Пора сверить»: сверки не было 7 дней — напоминаем на 7-й, 14-й, 21-й… день. Включён недельный разбор ([weekly]) —
 * молчим: сверка в нём есть.
 */
fun Forecast.checkBankReminder(weekly: Boolean = false): Reminder? {
    val days = lastCheck().daysAgo
    if (weekly || days < 7 || days % 7 != 0) return null
    return Reminder(ReminderKind.CHECK_BANK, "Пора сверить остаток с банком", "Последняя сверка — ${Words.daysAgo(days)}")
}

/**
 * «Неделя позади» в день разбора [weekDay] (1 — понедельник … 7 — воскресенье): сколько вопросов и сверка. После
 * перерыва — не гора вопросов, а «Начать с сегодня». Отвечать не на что и сверялись только что — молчим.
 * В другие дни — null (напоминание проверяется каждый день в своё время).
 */
fun Forecast.weekReviewReminder(weekDay: Int): Reminder? {
    if (today.dayOfWeek.isoDayNumber != weekDay) return null
    pause()?.let {
        return Reminder(
            ReminderKind.WEEK_REVIEW, "Начать с сегодня",
            "Записей нет ${Words.days(it.days)}. Впишите, сколько сейчас на картах, — и прогноз снова верный. Прошлое разбирать не обязательно.",
        )
    }
    val questions = waiting().questions
    if (questions == 0 && lastCheck().daysAgo < FRESH_CHECK) return null
    val text = if (questions == 0) "Всё отмечено. Сверьте остаток с банком — и неделя закрыта."
    else "Осталось ответить на $questions ${Words.plural(questions, "вопрос", "вопроса", "вопросов")} и сверить остаток с банком. Пара минут."
    return Reminder(ReminderKind.WEEK_REVIEW, "Неделя позади", text)
}

/** Сверка моложе — напоминать о ней рано. */
private const val FRESH_CHECK = 3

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
 *
 * Полтора месяца, а не неделя (этап 25): приложение не открывали неделю — и iPhone замолкал как раз тогда, когда
 * напомнить нужнее всего. Система держит не больше 64 уведомлений — берём ближайшие [limit].
 */
fun planReminders(
    budget: Budget,
    now: LocalDateTime,
    enabled: Set<ReminderKind>,
    minutes: (ReminderKind) -> Int,
    lastEdit: LocalDate?,
    days: Int = 45,
    weekDay: Int = 7,
    limit: Int = 60,
): List<PlannedReminder> {
    val kinds = TIMED_REMINDERS.filter { it in enabled }
    if (kinds.isEmpty()) return emptyList()
    val out = ArrayList<PlannedReminder>()
    for (i in 0 until days) {
        val day = now.date.plusDays(i)
        // Короткий горизонт: напоминаниям хватает ближайших дней, а прогнозов нужно по одному на каждый день.
        val f = runCatching { Forecast(budget, day, day.plusDays(PLAN_HORIZON)) }.getOrNull() ?: continue
        for (kind in kinds) {
            val m = minutes(kind)
            val at = LocalDateTime(day.year, day.monthNumber, day.dayOfMonth, m / 60, m % 60)
            if (at <= now) continue
            val reminder = when (kind) {
                ReminderKind.ENTER_SPENDING -> f.enterSpendingReminder(lastEdit)
                ReminderKind.BIG_DAY -> f.bigDayReminder()
                ReminderKind.UNCHECKED -> f.uncheckedReminder()
                ReminderKind.CHECK_BANK -> f.checkBankReminder(weekly = ReminderKind.WEEK_REVIEW in enabled)
                ReminderKind.WEEK_REVIEW -> f.weekReviewReminder(weekDay)
                ReminderKind.MONTH_RESULTS -> if (day.dayOfMonth == 1) f.monthResultsReminder(budget.goals(day)) else null
                ReminderKind.THREAT -> null
            } ?: continue
            out += PlannedReminder(at, reminder)
        }
    }
    return out.sortedBy { it.at }.take(limit)
}

private const val PLAN_HORIZON = 14

