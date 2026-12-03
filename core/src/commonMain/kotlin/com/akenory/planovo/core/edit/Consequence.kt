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
 * и самый низкий остаток впереди — было и станет.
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

    /** Насколько сдвинулся самый низкий остаток впереди (плюс — выше); null — не сдвинулся. */
    val bottomShift: Money?
        get() {
            val b0 = bottomBefore ?: return null
            val b1 = bottomAfter ?: return null
            return (b1.balance - b0.balance).takeIf { it != Money.ZERO }
        }

    /** Насколько изменится остаток на [date] (плюс — больше); null — не изменится или не считается. */
    val monthShift: Money?
        get() {
            val b = before ?: return null
            val a = after ?: return null
            return (a - b).takeIf { it != Money.ZERO }
        }

    /**
     * Коротко для подсказки после правки (этап 15а — без «дна»): «самый низкий остаток — на 9 000 ₽ ниже», если он
     * сдвинулся, иначе «к концу октября — на 4 620 ₽ больше»; null — ничего не изменилось.
     */
    fun short(): String? {
        bottomShift?.let { return "самый низкий остаток — ${shift(it, "выше", "ниже")}" }
        monthShift?.let { return "${monthEnd()} — ${shift(it, "больше", "меньше")}" }
        return null
    }

    /**
     * Последствие одной фразой (этап 15а): «К концу октября — на 4 620 ₽ меньше, самый низкий остаток — на 9 000 ₽
     * ниже.»; ничего не меняется — «Прогноз не изменится.»
     */
    fun text(): String {
        val month = monthShift?.let { "${monthEnd()} — ${shift(it, "больше", "меньше")}" }
        val bottom = bottomShift?.let { "самый низкий остаток — ${shift(it, "выше", "ниже")}" }
        val parts = listOfNotNull(month, bottom)
        if (parts.isEmpty()) return "Прогноз не изменится."
        return parts.joinToString(", ").replaceFirstChar { it.uppercaseChar() } + "."
    }

    /** «к концу октября» или «к 15.03» (если горизонт кончается раньше конца месяца). */
    private fun monthEnd(): String =
        if (date == date.yearMonth.lastDay) "к концу ${Words.monthGenitive(date.monthNumber)}" else "к ${Words.short(date)}"

    private fun shift(m: Money, up: String, down: String): String =
        "на ${m.abs().format()} " + if (m > Money.ZERO) up else down
}

/** Последствие [change] для прогноза; [at] — дата, вокруг которой правка (месяц для остатка). */
fun Forecast.consequence(change: Change, at: LocalDate): Consequence {
    val after = Forecast(budget.apply(change), today, horizonEnd)
    val monthEnd = minOf(at.yearMonth.lastDay, horizonEnd)
    return Consequence(monthEnd, balanceOn(monthEnd), after.balanceOn(monthEnd), bottom(), after.bottom())
}
