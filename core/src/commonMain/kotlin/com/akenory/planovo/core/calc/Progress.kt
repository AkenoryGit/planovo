package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// Новая главная (этап 15а): «Деньги» — на картах сейчас, лучше или хуже, чем месяц назад, и трудный день с
// действием вместо «дна» (принципы 2 и 3 плана: вперёд, а не вниз; проблема → действие).

/**
 * Насколько лучше, чем месяц назад ([since] — тот же день прошлого месяца): изменение денег на картах ([cards])
 * и сколько погашено долгов «Целей» ([debts], тело; без вписанных долгов — 0). Платёж по кредиту уменьшает
 * деньги на картах, но и долг — поэтому смотрим на оба: [total] плюс — лучше, минус — хуже.
 */
data class MonthChange(val since: LocalDate, val cards: Money, val debts: Money) {
    val total: Money get() = cards + debts
    val better: Boolean get() = total > Money.ZERO
}

/** Тот же день месяцем раньше (31 марта → 28 или 29 февраля). */
fun LocalDate.monthAgo(): LocalDate = yearMonth.plusMonths(-1).dayClamped(dayOfMonth)

/**
 * Лучше ли, чем месяц назад; null — месяц назад расчёта ещё не было (раньше даты старта) или нет расчёта сегодня.
 * [goals] — «Цели» на сегодня (долги по плану); без них считаются только деньги на картах.
 */
fun Forecast.monthChange(goals: Goals? = null): MonthChange? {
    val since = today.monthAgo()
    val now = balanceOn(today) ?: return null
    val then = balanceOn(since) ?: return null
    val debts = goals?.debts.orEmpty().sumOf { plan ->
        (plan.remainingOn(since) - plan.remainingOn(today)).kopecks
    }
    return MonthChange(since, now - then, Money(debts))
}

/**
 * Остаток долга на конец дня [date] по плану: последняя точка не позже даты. До сверки — остаток сверки
 * (раньше неё ход долга неизвестен, изменение не считается).
 */
fun DebtPlan.remainingOn(date: LocalDate): Money =
    (points.lastOrNull { it.date <= date } ?: points.first()).amount

/**
 * Трудный день вместо «дна» (принцип 3): день с самым низким остатком впереди, если там меньше минимума.
 * [shortfall] — сколько не хватает до минимума; [belowLimitBy] — не хватит даже кредиток (null — в пределах их).
 * [months] — месяцы, в которые откладывать (с текущего по месяц перед трудным днём; трудный день в этом месяце — только
 * этот); [setAside] — сколько откладывать в каждый из них, чтобы трудный день прошёл без нехватки (до лимитов
 * кредиток, если не хватит даже их, иначе до минимума), вверх до 100 ₽: «отложите по 30 000 ₽ в декабре и январе». [movable] — самая крупная запланированная покупка или разовая трата до трудного дня: её можно перенести;
 * [movingFixes] — перенос на после трудного дня снимает нехватку.
 */
data class HardDay(
    val date: LocalDate,
    val balance: Money,
    val zone: Zone,
    val daysUntil: Int,
    val shortfall: Money,
    val belowLimitBy: Money?,
    val months: List<YearMonth>,
    val setAside: Money,
    val movable: Operation?,
    val movingFixes: Boolean,
) {
    /** Денег нет даже в долг — единственный случай для красного. */
    val critical: Boolean get() = belowLimitBy != null
}

/** Вверх до 100 ₽: «отложите по 30 000». */
internal fun ceilHundred(m: Money): Money {
    val r = m.kopecks.mod(10_000L)
    return if (r == 0L) m else Money(m.kopecks - r + 10_000L)
}

/** Трудный день впереди (с сегодня до конца горизонта); null — остаток нигде не ниже минимума. */
fun Forecast.hardDay(): HardDay? {
    val bottom = bottom() ?: return null
    val minimum = budget.settings.minimum
    if (bottom.balance >= minimum) return null
    val limit = -budget.account.creditLimit
    val belowLimit = if (bottom.balance < limit) limit - bottom.balance else null
    val need = belowLimit ?: (minimum - bottom.balance)
    val months = ArrayList<YearMonth>()
    var month = today.yearMonth
    while (month < bottom.date.yearMonth) {
        months += month
        month = month.plusMonths(1)
    }
    if (months.isEmpty()) months += today.yearMonth
    val setAside = ceilHundred(need.dividedBy(months.size))
    val movable = operations
        .filter {
            it.date > today && it.date <= bottom.date && it.source == OperationSource.ONE_OFF &&
                it.status == OpStatus.PLAN && it.kind == SectionKind.EXPENSE && isMovable(it)
        }
        .maxByOrNull { it.amount }
    return HardDay(
        date = bottom.date,
        balance = bottom.balance,
        zone = budget.zoneOf(bottom.balance),
        daysUntil = today.daysUntil(bottom.date),
        shortfall = minimum - bottom.balance,
        belowLimitBy = belowLimit,
        months = months,
        setAside = setAside,
        movable = movable,
        movingFixes = movable != null && movable.amount >= need,
    )
}

/** Перенести можно покупку или разовую трату раздела разовых покупок, а не платёж по кредиту или квартплату. */
private fun Forecast.isMovable(op: Operation): Boolean {
    if (op.purchaseId != null) return true
    val categoryId = op.categoryId ?: return false
    return budget.sectionOf(categoryId).name.contains("разов", ignoreCase = true)
}
