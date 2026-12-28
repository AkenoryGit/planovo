package com.akenory.planovo.ui.more

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.CardSum
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.lastCards
import com.akenory.planovo.core.calc.lastCheck
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.ui.edit.OpRef
import kotlinx.datetime.LocalDate

/** Карта на странице сверки, как её вводят. [limit] — у кредитки (может быть ещё пуст), null — обычная карта. */
data class CardInput(val name: String, val amount: String = "", val limit: String? = null) {
    val isCredit: Boolean get() = limit != null

    /** Что введено; null — чего-то не хватает или не похоже на сумму. */
    val sum: CardSum?
        get() {
            val money = Money.parse(amount) ?: return null
            if (limit == null) return CardSum(name, money)
            return Money.parse(limit)?.let { CardSum(name, money, it) }
        }

    val amountError: String? get() = notMoney(amount)
    val limitError: String? get() = limit?.let(::notMoney)

    companion object {
        /** Карта прошлой сверки: имя и лимит те же, сумму вводят заново; [withAmount] — оставить и её. */
        fun of(card: CardSum, withAmount: Boolean): CardInput =
            CardInput(card.name, if (withAmount) shown(card.amount) else "", card.limit?.let(::shown))
    }
}

/**
 * Черновик сверки с банком (ТЗ 4.6, этап 25). [cards] — сверка «сейчас»: сколько на каждой карте в эту минуту,
 * [passed] — сегодняшние платежи из плана, которые уже прошли. [cards] null — на конец другого дня [date] одной суммой
 * [amount] без знака (его задаёт [negative]): так же правят прежние сверки, [id] — какую.
 */
data class AdjustmentDraft(
    val date: LocalDate,
    val negative: Boolean = false,
    val amount: String = "",
    val note: String = "",
    val id: Long? = null,
    val cards: List<CardInput>? = null,
    val passed: Set<OpRef> = emptySet(),
) {
    /** Сумма со знаком; null — введено не всё или не похоже на сумму. */
    val actual: Money?
        get() {
            if (cards != null) {
                val sums = cards.map { it.sum ?: return null }
                return if (sums.isEmpty()) null else sums.sumOfMoney { it.net }
            }
            return Money.parse(amount)?.let { m -> val abs = if (m.isNegative) -m else m; if (negative) -abs else abs }
        }

    val amountError: String? get() = notMoney(amount)

    /** Что записать в сверку «сейчас»; null — рано. */
    val check: CheckNote?
        get() = actual?.let { total -> cards?.let { list -> CheckNote(date, total, list.mapNotNull { it.sum }, note) } }

    companion object {
        /** Сверка «сейчас»: карты прошлой сверки уже стоят, ввести осталось суммы. Сегодня уже сверяли — стоят и они. */
        fun now(forecast: Forecast): AdjustmentDraft {
            val check = forecast.lastCheck()
            val again = check.isAdjustment && check.date == forecast.today
            val cards = forecast.lastCards().map { CardInput.of(it, withAmount = again) }.ifEmpty { listOf(CardInput("Карта")) }
            return AdjustmentDraft(date = forecast.today, cards = cards)
        }

        /** На конец другого дня: сначала — вчера; знак — как у расчёта. */
        fun past(forecast: Forecast): AdjustmentDraft {
            val date = maxOf(forecast.today.plusDays(-1), forecast.startDate)
            return AdjustmentDraft(date = date, negative = forecast.calculatedOn(date)?.isNegative == true)
        }

        fun of(a: Adjustment): AdjustmentDraft =
            AdjustmentDraft(date = a.date, negative = a.actual.isNegative, amount = shown(a.actual.abs()), note = a.note, id = a.id)
    }
}

private fun notMoney(text: String): String? = if (text.isNotBlank() && Money.parse(text) == null) "Не похоже на сумму" else null

private fun shown(m: Money): String = (if (m.isNegative) "−" else "") + AmountInput.display(AmountInput.of(m))
