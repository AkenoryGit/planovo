package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.kindFromName
import com.akenory.planovo.core.edit.rateFromName
import com.akenory.planovo.core.isLeapYear
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Cushion
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.schedule.occurrences
import kotlinx.datetime.LocalDate
import kotlin.math.roundToLong

// Экран «Цели» (0.12): лестница уровней семьи (сводка проекта «Финансы», раздел 7), долги по плану
// и подушка. Долг считается вперёд от сверки с банком платежами своей статьи — регулярными и разовыми
// (досрочка — разовой в той же статье), с процентами по дням; так видно, в каком месяце он закроется.

/** Платёж по долгу: вхождение регулярной или разовая операция его статьи. */
data class DebtPayment(val date: LocalDate, val amount: Money)

/**
 * Долг по плану. [now] — остаток на сегодня: сверка минус платежи после неё по сегодня (с процентами
 * между платежами). [payoff] — платёж, которым долг закрывается (сходится с планом с точностью расчёта —
 * последний платёж плана); null — платежей в плане не хватает,
 * после последнего ([lastPayment]) останется [leftAfterPlan]. [extra] — платежи в плане после закрытия:
 * их пора убрать или направить на следующий долг. [interest] — проценты от сверки до закрытия
 * (или до последнего платежа). [points] — остаток после каждого платежа — для графика.
 */
data class DebtPlan(
    val debt: Debt,
    val name: String,
    val now: Money,
    val payoff: LocalDate?,
    val leftAfterPlan: Money,
    val lastPayment: LocalDate?,
    val extra: List<DebtPayment>,
    val interest: Money,
    val next: DebtPayment?,
    val points: List<DebtPayment>,
    /** Платежи плана после сегодня по день закрытия (этап 17: переплата = они минус остаток сейчас). */
    val ahead: Money = Money.ZERO,
) {
    val closed: Boolean get() = now == Money.ZERO

    /** Погашено с первой сверки. */
    val paid: Money get() = maxOf(Money.ZERO, debt.startBalance - now)

    /** Доля погашенного с первой сверки: 0…1. */
    val progress: Float
        get() = if (debt.startBalance <= Money.ZERO) 1f else (paid.kopecks.toDouble() / debt.startBalance.kopecks).toFloat().coerceIn(0f, 1f)
}

/** Статья, похожая на долг, для которой остаток ещё не вписан: карточка «впишите остаток». */
data class DebtSuggestion(val category: Category, val kind: DebtKind, val rate: Int?, val next: DebtPayment?)

/** Ступень лестницы: взята, идём к ней сейчас или потом. */
enum class LevelState { DONE, NOW, LATER }

/**
 * Всё для экрана «Цели» на [today]. Долги — открытые по дате закрытия, потом закрытые.
 * [levelTwo] — месяц, когда по плану закроется последний потребкредит (null — не закрываются планом
 * или их нет); [levelTwoComplete] — все потребкредиты вписаны и все закрываются планом.
 */
data class Goals(
    val today: LocalDate,
    val debts: List<DebtPlan>,
    val suggestions: List<DebtSuggestion>,
    val cushion: Cushion,
    val levels: List<LevelState>,
    /** Нормы подушки (этап 20): от трат, свои суммы — не ниже. */
    val norms: Norms = Norms.LEGACY,
) {
    val loans: List<DebtPlan> get() = debts.filter { it.debt.kind == DebtKind.LOAN || it.debt.kind == DebtKind.CARD }
    val mortgages: List<DebtPlan> get() = debts.filter { it.debt.kind == DebtKind.MORTGAGE }
    val family: List<DebtPlan> get() = debts.filter { it.debt.kind == DebtKind.FAMILY }

    /** Потребкредиты: осталось на сегодня и было при первой сверке (у закрытых тоже). */
    val loansLeft: Money get() = Money(loans.sumOf { it.now.kopecks })
    val loansStart: Money get() = Money(loans.sumOf { it.debt.startBalance.kopecks })
    val loansProgress: Float
        get() = if (loansStart <= Money.ZERO) 1f else ((loansStart - loansLeft).kopecks.toDouble() / loansStart.kopecks).toFloat().coerceIn(0f, 1f)

    val loanSuggestions: List<DebtSuggestion> get() = suggestions.filter { it.kind == DebtKind.LOAN }

    val levelTwo: LocalDate?
        get() {
            val open = loans.filter { !it.closed }
            if (open.isEmpty() || open.any { it.payoff == null }) return null
            return open.maxOf { it.payoff!! }
        }

    val levelTwoComplete: Boolean get() = loanSuggestions.isEmpty() && loans.none { !it.closed && it.payoff == null }

    /** Номер ступени, к которой идём (1…10). */
    val current: Int get() = levels.indexOf(LevelState.NOW).let { if (it < 0) levels.size else it + 1 }

    /** Есть ли что показать: вписан хоть один долг или подушка. */
    val started: Boolean get() = debts.isNotEmpty() || cushion.date != null

    /** Ступень подушки, к которой идём: полмесяца трат, затем 3 месяца, затем 6 (этап 20; раньше — 100 тыс, 550 тыс, 1,1 млн). */
    val cushionTarget: Money
        get() = norms.cushionSteps.firstOrNull { cushion.amount < it } ?: norms.cushionSteps.last()

    companion object {
        /** Прежние нормы на всех (до этапа 20): уровень 1 — 100 тыс; уровень 3 — 550 тыс, затем 1,1 млн. Сейчас — [Norms]. */
        val LEVEL_ONE_CUSHION = Money.rub(100_000)
        val LEVEL_THREE_FIRST = Money.rub(550_000)
        val LEVEL_THREE_CUSHION = Money.rub(1_100_000)
        val CUSHION_STEPS = listOf(LEVEL_ONE_CUSHION, LEVEL_THREE_FIRST, LEVEL_THREE_CUSHION)

        /** Ступеней в лестнице семьи. */
        const val LEVELS = 10
    }
}

/** Насколько далеко вперёд искать платежи долга (ипотеки — до 30 лет). */
private const val YEARS_AHEAD = 50

fun Budget.goals(today: LocalDate): Goals {
    val editsByRule: Map<Long, Map<LocalDate, OccurrenceEdit>> =
        edits.groupBy { it.ruleId }.mapValues { (_, list) -> list.associateBy { it.originalDate } }
    val plans = debts.mapNotNull { d -> categoryOrNull(d.categoryId)?.let { debtPlan(d, it, today, editsByRule) } }
        .sortedWith(
            compareBy<DebtPlan>({ it.closed }, { it.payoff ?: LocalDate(9999, 12, 31) })
                .thenBy { it.debt.kind }.thenBy { it.name },
        )
    val withDebt = debts.mapTo(HashSet()) { it.categoryId }
    val suggestions = categories
        .filter { !it.archived && it.parentId == null && it.id !in withDebt && looksLikeDebt(it) }
        .mapNotNull { c ->
            val next = payments(c.id, today, today.plusDays(366 * YEARS_AHEAD), editsByRule).firstOrNull() ?: return@mapNotNull null
            DebtSuggestion(c, kindFromName(c.name), rateFromName(c.name), next)
        }
        .sortedBy { it.category.order }

    val loans = plans.filter { it.debt.kind == DebtKind.LOAN || it.debt.kind == DebtKind.CARD }
    // Подушка сейчас — последняя сверка и движения после неё (этап 15б: «Взять» и «Вернуть»).
    val cushion = com.akenory.planovo.core.model.Cushion(cushionOn(today), cushion.date)
    val norms = norms(today)
    val one = cushion.amount >= norms.one
    val two = loans.all { it.closed } && suggestions.none { it.kind == DebtKind.LOAN }
    val three = cushion.amount >= norms.three
    val done = listOf(one, two, three)
    val now = done.indexOfFirst { !it }.let { if (it < 0) 3 else it }
    val levels = List(Goals.LEVELS) { i ->
        when {
            i < 3 && done[i] -> LevelState.DONE
            i == now -> LevelState.NOW
            else -> LevelState.LATER
        }
    }
    return Goals(today, plans, suggestions, cushion, levels, norms)
}

private fun Budget.categoryOrNull(id: Long): Category? = categories.firstOrNull { it.id == id }

/** Статья похожа на долг: раздел «Кредиты и ипотеки» (или с «долг» в названии) или название с «кредит», «ипотека», «рассрочка», «заём». */
private fun Budget.looksLikeDebt(c: Category): Boolean {
    val section = sections.firstOrNull { it.id == c.sectionId } ?: return false
    if (section.kind != SectionKind.EXPENSE) return false
    val words = listOf("кредит", "ипотек", "долг", "рассрочк", "займ", "заём")
    return words.any { section.name.contains(it, ignoreCase = true) } ||
        words.any { c.name.contains(it, ignoreCase = true) }
}

/** Платежи статьи [categoryId] и её подкатегорий после [after] (не включая) по [until], по дате, без пропущенных. */
private fun Budget.payments(
    categoryId: Long,
    after: LocalDate,
    until: LocalDate,
    editsByRule: Map<Long, Map<LocalDate, OccurrenceEdit>>,
): List<DebtPayment> {
    val ids = setOf(categoryId) + categories.filter { it.parentId == categoryId }.map { it.id }
    val out = ArrayList<DebtPayment>()
    for (rule in rules) {
        if (rule.categoryId !in ids) continue
        for (occ in rule.occurrences(until, editsByRule[rule.id].orEmpty(), workCalendar)) {
            if (occ.status == OpStatus.SKIPPED || occ.date <= after || occ.date > until) continue
            out += DebtPayment(occ.date, occ.amount)
        }
    }
    for (op in oneOffs) {
        if (op.categoryId !in ids || op.status == OpStatus.SKIPPED || op.date <= after || op.date > until) continue
        out += DebtPayment(op.date, op.amount)
    }
    // Платежи одного дня — одним.
    return out.groupBy { it.date }.map { (date, list) -> DebtPayment(date, Money(list.sumOf { it.amount.kopecks })) }.sortedBy { it.date }
}

private fun Budget.debtPlan(
    debt: Debt,
    category: Category,
    today: LocalDate,
    editsByRule: Map<Long, Map<LocalDate, OccurrenceEdit>>,
): DebtPlan {
    val payments = payments(debt.categoryId, debt.date, debt.date.plusDays(366 * YEARS_AHEAD), editsByRule)
    var balance = debt.balance.kopecks
    var last = debt.date
    var interest = 0L
    var now = balance
    var payoff: LocalDate? = if (balance == 0L) debt.date else null
    val extra = ArrayList<DebtPayment>()
    val points = arrayListOf(DebtPayment(debt.date, debt.balance))
    for (p in payments) {
        if (payoff != null) {
            extra += p
            continue
        }
        val accrued = accrued(balance, debt.rate, last, p.date)
        interest += accrued
        balance = balance + accrued - p.amount.kopecks
        last = p.date
        if (balance <= 0L) {
            balance = 0L
            payoff = p.date
        }
        points += DebtPayment(p.date, Money(balance))
        if (p.date <= today) now = balance
    }
    // Расчёт и график банка расходятся на копейки процентов: сходится с точностью расчёта — верим плану
    // (концу регулярной, как в графике банка), а не своему месяцу. Не хватает меньше половины последнего
    // платежа — его хватит; лишних платежей не больше 2 % (и не больше одного у короткого кредита) — они не лишние.
    val final = payments.lastOrNull()
    if (payoff == null && final != null && balance <= final.amount.kopecks / 2) {
        payoff = final.date
        balance = 0L
        points[points.lastIndex] = DebtPayment(final.date, Money.ZERO)
        if (final.date <= today) now = 0L
    } else if (payoff != null && extra.isNotEmpty() && extra.size <= maxOf(1, (payments.size - extra.size) / 50)) {
        payoff = extra.last().date
        extra.clear()
    }
    return DebtPlan(
        debt = debt,
        name = category.name,
        now = Money(now),
        payoff = payoff,
        leftAfterPlan = if (payoff == null) Money(balance) else Money.ZERO,
        lastPayment = payments.lastOrNull()?.date,
        extra = extra,
        interest = Money(interest),
        next = payments.firstOrNull { it.date > today && (payoff == null || it.date <= payoff) },
        points = points,
        ahead = Money(payments.filter { it.date > today && (payoff == null || it.date <= payoff) }.sumOf { it.amount.kopecks }),
    )
}

/** Проценты по дням с [from] (не включая) по [to] включительно: ставка годовых на дни своего года. */
private fun accrued(balance: Long, rate: Int?, from: LocalDate, to: LocalDate): Long {
    if (rate == null || rate == 0 || balance <= 0 || to <= from) return 0
    var total = 0.0
    var start = from
    while (start < to) {
        // Дни start+1 … end — в одном году: году первого из них.
        val year = start.plusDays(1).year
        val yearEnd = LocalDate(year, 12, 31)
        val end = if (to < yearEnd) to else yearEnd
        val days = end.toEpochDays() - start.toEpochDays()
        total += balance.toDouble() * rate / 10_000.0 * days / (if (isLeapYear(year)) 366 else 365)
        start = end
    }
    return total.roundToLong()
}
