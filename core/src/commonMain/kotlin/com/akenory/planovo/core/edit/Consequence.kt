package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.BalancePoint
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.bottom
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

/**
 * Что изменит правка (ТЗ 5.3, 6: «последствия видны»): остаток на конец месяца, где правка,
 * и дно — было и станет.
 */
data class Consequence(
    /** Конец месяца правки (или конец горизонта, если он раньше). */
    val date: LocalDate,
    val before: Money?,
    val after: Money?,
    val bottomBefore: BalancePoint?,
    val bottomAfter: BalancePoint?,
) {
    val balanceChanged: Boolean get() = before != after
    val bottomChanged: Boolean get() = bottomBefore != bottomAfter

    /**
     * Коротко для подсказки после правки (ТЗ 6): «дно −213 783 ₽ → −222 783 ₽», если дно сдвинулось,
     * иначе «остаток 31.10: было → стало»; null — ничего не изменилось.
     */
    fun short(): String? {
        val b0 = bottomBefore
        val b1 = bottomAfter
        return when {
            bottomChanged && b0 != null && b1 != null -> "дно ${b0.balance.format()} → ${b1.balance.format()}"
            balanceChanged && before != null && after != null -> "остаток ${Words.short(date)}: ${before.format()} → ${after.format()}"
            else -> null
        }
    }

    /** «Остаток 31.10: −157 933 ₽ → −153 313 ₽ · дно без изменений». */
    fun text(): String {
        val balance = if (balanceChanged && before != null && after != null) {
            "Остаток ${Words.short(date)}: ${before.format()} → ${after.format()}"
        } else {
            "Остаток ${Words.short(date)} без изменений"
        }
        val b0 = bottomBefore
        val b1 = bottomAfter
        val bottom = when {
            !bottomChanged || b0 == null || b1 == null -> "дно без изменений"
            b0.date == b1.date -> "дно ${b0.balance.format()} → ${b1.balance.format()}"
            else -> "дно ${b0.balance.format()} (${Words.short(b0.date)}) → ${b1.balance.format()} (${Words.short(b1.date)})"
        }
        return "$balance · $bottom"
    }
}

/** Последствие [change] для прогноза; [at] — дата, вокруг которой правка (месяц для остатка). */
fun Forecast.consequence(change: Change, at: LocalDate): Consequence {
    val after = Forecast(budget.apply(change), today, horizonEnd)
    val monthEnd = minOf(at.yearMonth.lastDay, horizonEnd)
    return Consequence(monthEnd, balanceOn(monthEnd), after.balanceOn(monthEnd), bottom(), after.bottom())
}
