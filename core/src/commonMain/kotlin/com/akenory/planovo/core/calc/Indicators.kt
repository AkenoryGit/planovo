package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.plusDays
import kotlinx.datetime.LocalDate

// Показатели ТЗ 4.5: дно, первая дата ниже минимума и лимита, «можно сверх плана», «можно купить с».

/** Остаток на конец дня [date]. */
data class BalancePoint(val date: LocalDate, val balance: Money)

/** Первый день, с которого считаются показатели: не раньше даты старта. */
private fun Forecast.fromIndex(from: LocalDate): Int = maxOf(0, indexOf(from))

/** Дно — наименьший остаток от [from] до конца горизонта и его дата (первая, если таких несколько). */
fun Forecast.bottom(from: LocalDate = today): BalancePoint? {
    val b = balanceArray()
    val start = fromIndex(from)
    if (start >= b.size) return null
    var best = start
    for (i in start + 1 until b.size) if (b[i] < b[best]) best = i
    return BalancePoint(dateAt(best), Money(b[best]))
}

/** Первая дата от [from], когда остаток ниже [threshold]; null — такого не будет. */
fun Forecast.firstBelow(threshold: Money, from: LocalDate = today): BalancePoint? {
    val b = balanceArray()
    for (i in fromIndex(from) until b.size) {
        if (b[i] < threshold.kopecks) return BalancePoint(dateAt(i), Money(b[i]))
    }
    return null
}

/** Первая дата ниже минимума из настроек. */
fun Forecast.firstBelowMinimum(from: LocalDate = today): BalancePoint? =
    firstBelow(budget.settings.minimum, from)

/** Первая дата ниже «минус лимит кредиток» — денег нет даже в долг. */
fun Forecast.firstBelowLimit(from: LocalDate = today): BalancePoint? =
    firstBelow(-budget.account.creditLimit, from)

/**
 * «Можно сверх плана»: сколько потратить сегодня, чтобы остаток нигде впереди
 * не опустился ниже минимума. Отрицательная сумма — сверх плана тратить нельзя.
 */
data class ExtraSpending(val amount: Money, val bottom: BalancePoint) {
    val allowed: Boolean get() = amount.kopecks > 0
}

fun Forecast.extraSpending(from: LocalDate = today): ExtraSpending? {
    val bottom = bottom(from) ?: return null
    return ExtraSpending(bottom.balance - budget.settings.minimum, bottom)
}

/** Ответ на «когда можно купить». */
sealed interface PurchaseAvailability {
    /** Можно с даты [date]: с неё и до конца горизонта остаток не ниже минимума. */
    data class From(val date: LocalDate) : PurchaseAvailability

    /** До конца горизонта не хватает [shortfall]. */
    data class NotEnough(val shortfall: Money) : PurchaseAvailability
}

/**
 * «Можно купить с»: первая дата X не раньше желаемой (и не раньше [today]), такая что
 * если поставить покупку [amount] на X, остаток от X до конца горизонта не опустится ниже минимума.
 * Покупка считается отдельно от других «Хочу» — их в прогнозе нет.
 */
fun Forecast.purchaseAvailability(amount: Money, desired: LocalDate? = null): PurchaseAvailability {
    val b = balanceArray()
    val minimum = budget.settings.minimum.kopecks
    // В дату старта операция на остаток не влияет — покупку можно поставить только после неё.
    var earliest = if (desired != null && desired > today) desired else today
    if (earliest <= startDate) earliest = startDate.plusDays(1)
    val start = indexOf(earliest)
    if (b.isEmpty() || start >= b.size) {
        // Желаемая дата за горизонтом: прогноза там нет — судим по остатку на конец горизонта.
        val last = if (b.isEmpty()) budget.account.startBalance.kopecks else b.last()
        val shortfall = minimum + amount.kopecks - last
        return if (shortfall <= 0) PurchaseAvailability.From(earliest) else PurchaseAvailability.NotEnough(Money(shortfall))
    }
    // Минимум остатка от дня i до конца горизонта.
    val suffixMin = LongArray(b.size)
    suffixMin[b.size - 1] = b[b.size - 1]
    for (i in b.size - 2 downTo 0) suffixMin[i] = minOf(b[i], suffixMin[i + 1])
    for (i in start until b.size) {
        if (suffixMin[i] - amount.kopecks >= minimum) return PurchaseAvailability.From(dateAt(i))
    }
    return PurchaseAvailability.NotEnough(Money(minimum + amount.kopecks - b.last()))
}
