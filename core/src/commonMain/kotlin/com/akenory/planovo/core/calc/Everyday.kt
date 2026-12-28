package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// Сумма на день (этап 15а, решение 03.12): сколько из плана повседневных трат осталось до следующего дохода,
// делённое на дни. Повседневное — статьи раздела «Повседневные» (еда, транспорт и т. п.): без разовых покупок и
// обязательных платежей, а внутри раздела — без ежегодных событий (день рождения) и запланированных разовых.

/** Раздел повседневных трат узнаём по названию: «Повседневные» — в таблице «Финансы по дням» и в новом бюджете. */
fun Budget.everydayCategoryIds(): Set<Long> {
    val sectionIds = sections
        .filter { it.kind == SectionKind.EXPENSE && it.name.contains("повседнев", ignoreCase = true) }
        .mapTo(HashSet()) { it.id }
    if (sectionIds.isEmpty()) return emptySet()
    return categories.filter { it.sectionId in sectionIds }.mapTo(HashSet()) { it.id }
}

/**
 * Что из повседневного входит в сумму на день. Регулярные — конверт плана (кроме ежегодных: это события);
 * отмеченная «прошло» регулярная или трата без плана — потрачено. Запланированная разовая и покупка — не входят.
 */
internal class EverydayFilter(private val forecast: Forecast) {
    private val budget = forecast.budget
    val ids: Set<Long> = budget.everydayCategoryIds()
    private val rules: Map<Long, Rule> = budget.rules.associateBy { it.id }

    val isEmpty: Boolean get() = ids.isEmpty()

    /** Регулярная повседневная — «конверт»: её план — бюджет на трату, сама она не отмечается (решение 03.12). */
    fun isEnvelope(op: Operation): Boolean =
        op.categoryId in ids && op.source == OperationSource.RULE && rules[op.sourceId]?.schedule !is Schedule.Yearly

    /** Входит в план суммы на день: конверт, кроме пропущенного. Сумма — как планировали. */
    fun planOf(op: Operation): Money? =
        if (isEnvelope(op) && op.status != OpStatus.SKIPPED) op.plannedAmount ?: op.amount else null

    /** Потрачено: отмеченный конверт или повседневная трата без плана. */
    fun spentOf(op: Operation): Money? {
        if (op.status != OpStatus.FACT || op.categoryId !in ids) return null
        return when {
            isEnvelope(op) -> op.amount
            op.source == OperationSource.ONE_OFF && op.plannedAmount == null && op.purchaseId == null -> op.amount
            else -> null
        }
    }
}

/** День, к которому относится план: остаток бюджета периода переезжает на завтра, а сам план — нет. */
internal val Operation.planDay: LocalDate get() = envelope?.date ?: date

/** Доход, от которого считается «до зарплаты»: не меньше порога крупной операции и не пропущен. */
internal fun Forecast.isPayday(op: Operation): Boolean =
    op.kind == SectionKind.INCOME && op.categoryId != null && op.status != OpStatus.SKIPPED &&
        op.amount >= budget.settings.largeOperation

/**
 * Сумма на день. Период — от прошлого дохода ([from]) до дня перед следующим ([until]); следующего дохода
 * в ближайшие два месяца нет ([nextIncome] == null) — до конца месяца. [plan] — повседневное по плану на период,
 * [spentBefore] — потрачено в периоде до сегодня, [spentToday] — сегодня.
 *
 * С 05.12.2026 (Дмитрий: «учитывать все запланированные траты») сумма согласована со всем планом:
 * [planDay] — по плану повседневного (остаток плана на начало дня ÷ оставшиеся дни [daysLeft], сегодня тоже);
 * [adjust] — поправка по прогнозу: самый низкий остаток впереди [lowBalance] (на [low]) выше минимума — запас
 * делится на дни до этой точки, но не меньше дней до дохода (плюс); ниже — нехватка делится на дни до неё (минус).
 * [perDay] = [planDay] + [adjust], вниз до 10 ₽; не меньше нуля. Если тратить по [perDay], ремонты, подарки и
 * платежи из плана останутся оплачены, а остаток не опустится ниже минимума.
 */
data class DailyAllowance(
    val today: LocalDate,
    val from: LocalDate,
    val until: LocalDate,
    val nextIncome: LocalDate?,
    val daysLeft: Int,
    val plan: Money,
    val spentBefore: Money,
    val spentToday: Money,
    val perDay: Money,
    val planDay: Money = perDay,
    val adjust: Money = Money.ZERO,
    val low: LocalDate? = null,
    val lowBalance: Money? = null,
    /** Минимум из настроек — от него считается запас или нехватка. */
    val minimum: Money = Money.ZERO,
) {
    /** Самый низкий день ниже минимума — сумма урезана, чтобы до него дотянуть. */
    val short: Boolean get() = adjust < Money.ZERO

    /** Запас или нехватка у самого низкого дня ([lowBalance] − [minimum]). */
    val reserve: Money? get() = lowBalance?.let { it - minimum }

    /** Осталось на повседневное до конца периода с учётом сегодняшних трат (минус — потрачено больше плана). */
    val left: Money get() = plan - spentBefore - spentToday

    /** Сегодня ещё можно; минус — сегодня уже больше на столько. */
    val todayLeft: Money get() = perDay - spentToday

    /** Сегодня потрачено больше суммы на день. */
    val overToday: Boolean get() = spentToday > perDay

    /** Ещё до сегодняшнего дня потрачено больше всего плана на период. */
    val overPlan: Boolean get() = plan - spentBefore < Money.ZERO

    /** На завтра и дальше, если сегодня больше не тратить; null — сегодня последний день периода. */
    val tomorrow: Money?
        get() = if (daysLeft <= 1) null else floorTen(maxOf(Money.ZERO, maxOf(Money.ZERO, left).dividedBy(daysLeft - 1) + adjust))

    /** Дней до дохода (с сегодня); null — дохода в ближайшие два месяца нет. */
    val daysToIncome: Int? get() = nextIncome?.let { today.daysUntil(it) }
}

/** Вниз до 10 ₽: сумма на день без лишних цифр. */
internal fun floorTen(m: Money): Money = Money(m.kopecks - m.kopecks.mod(1_000L))

/** Сколько дней искать прошлый и следующий доход. */
private const val PAYDAY_WINDOW = 62

/** Сумма на день на сегодня; null — нет раздела повседневных трат или расчёта на сегодня. */
fun Forecast.dailyAllowance(): DailyAllowance? {
    val filter = EverydayFilter(this)
    if (filter.isEmpty || today !in this) return null
    val windowStart = today.plusDays(-PAYDAY_WINDOW)
    val windowEnd = today.plusDays(PAYDAY_WINDOW)
    var lastIncome: LocalDate? = null
    var nextIncome: LocalDate? = null
    for (op in operations) {
        if (op.date < windowStart) continue
        if (op.date > windowEnd) break
        if (!isPayday(op)) continue
        if (op.date <= today) lastIncome = op.date
        else if (nextIncome == null) nextIncome = op.date
    }
    val payday = lastIncome ?: today.yearMonth.firstDay
    val until = nextIncome?.plusDays(-1) ?: today.yearMonth.lastDay
    // После перерыва: с дохода до сверки трат не записывали. Что ушло, уже в остатке, — план считаем со дня сверки.
    val check = budget.adjustments.filter { it.date < today }.maxOfOrNull { it.date }?.takeIf { it >= payday }
    val fresh = check != null && operations.none { it.date in payday..check && filter.spentOf(it) != null }
    val from = if (fresh) check!!.plusDays(1) else payday
    var plan = 0L
    var before = 0L
    var todaySpent = 0L
    var todayUnplanned = 0L
    for (op in operations) {
        filter.planOf(op)?.let {
            val running = op.envelope
            when {
                op.planDay in from..until -> plan += it.kopecks
                fresh && running != null && running.partial && op.planDay < from -> plan += running.planned.kopecks
            }
        }
        if (op.date !in from..today) continue
        filter.spentOf(op)?.let {
            if (op.date == today) {
                todaySpent += it.kopecks
                if (!filter.isEnvelope(op)) todayUnplanned += (it - op.fromPlan).kopecks
            } else {
                before += it.kopecks
            }
        }
    }
    val daysLeft = today.daysUntil(until) + 1
    val planDay = maxOf(Money.ZERO, Money(plan - before).dividedBy(daysLeft))
    // Поправка по самому низкому дню впереди. Сегодняшние траты сверх плана уже вычтены из прогноза, а из суммы на
    // день они вычитаются отдельно («потрачено X из Y») — возвращаем их, чтобы не вычесть дважды. Взятое из бюджета
    // периода прогноз не меняет — его не возвращаем.
    val minimum = budget.settings.minimum
    val bottom = bottom()
    var adjust = Money.ZERO
    if (bottom != null) {
        val reserve = bottom.balance + Money(todayUnplanned) - minimum
        val toLow = today.daysUntil(bottom.date) + 1
        val days = if (reserve >= Money.ZERO) maxOf(toLow, daysLeft) else toLow
        adjust = reserve.dividedBy(maxOf(1, days))
    }
    val perDay = floorTen(maxOf(Money.ZERO, planDay + adjust))
    return DailyAllowance(
        today, from, until, nextIncome, daysLeft, Money(plan), Money(before), Money(todaySpent), perDay,
        planDay = floorTen(planDay), adjust = adjust, low = bottom?.date, lowBalance = bottom?.balance, minimum = minimum,
    )
}
