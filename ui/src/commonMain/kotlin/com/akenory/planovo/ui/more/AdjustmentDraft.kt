package com.akenory.planovo.ui.more

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.AmountInput
import kotlinx.datetime.LocalDate

/**
 * Черновик корректировки счёта (ТЗ 4.6, 5.5): на конец какого дня, в плюсе или в минусе и сумма
 * из банка (без знака — знак задаёт [negative]). [id] — правка прежней корректировки.
 */
data class AdjustmentDraft(
    val date: LocalDate,
    val negative: Boolean,
    val amount: String = "",
    val note: String = "",
    val id: Long? = null,
) {
    /** Сумма со знаком; null — не введена или не похожа на сумму. */
    val actual: Money?
        get() = Money.parse(amount)?.let { m -> val abs = if (m.isNegative) -m else m; if (negative) -abs else abs }

    val amountError: String? get() = if (amount.isNotBlank() && Money.parse(amount) == null) "Не похоже на сумму" else null

    companion object {
        /** С какого часа сверка по умолчанию — на сегодня. */
        const val EVENING = 20

        /**
         * Новая. День: вечером (с [EVENING] часов) — сегодня, когда всё за день уже внесено; раньше — вчера:
         * утренняя сумма в банке — это конец вчерашнего дня, а сегодняшние траты лягут после сверки.
         * Знак — как у расчёта (в долгу по кредиткам — «в минусе»).
         */
        fun new(forecast: Forecast, hour: Int = EVENING): AdjustmentDraft {
            val yesterday = forecast.today.plusDays(-1)
            val date = if (hour < EVENING && yesterday >= forecast.startDate) yesterday else maxOf(forecast.today, forecast.startDate)
            val calculated = forecast.calculatedOn(date)
            return AdjustmentDraft(date = date, negative = calculated?.isNegative == true)
        }

        fun of(a: Adjustment): AdjustmentDraft {
            val abs = if (a.actual.isNegative) -a.actual else a.actual
            return AdjustmentDraft(
                date = a.date,
                negative = a.actual.isNegative,
                amount = AmountInput.display(AmountInput.of(abs)),
                note = a.note,
                id = a.id,
            )
        }
    }
}
