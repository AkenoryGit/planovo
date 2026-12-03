package com.akenory.planovo.ui.more

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.ui.plan.PurchaseDraft
import kotlinx.datetime.LocalDate
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Черновики корректировки и покупки (без Android). */
class AdjustmentDraftTest {
    private val budget = PlanovoFile.decode(requireNotNull(javaClass.getResource("/golden/demo.planovo.json")).readText())
    private val forecast = Forecast(budget, today = LocalDate(2026, 10, 8))

    @Test
    fun morningIsYesterdayEveningIsToday() {
        val morning = AdjustmentDraft.new(forecast, hour = 9)
        assertEquals(LocalDate(2026, 10, 7), morning.date)
        assertTrue(morning.negative, "в долгу по кредиткам — «в минусе»")
        assertEquals(LocalDate(2026, 10, 8), AdjustmentDraft.new(forecast, hour = 21).date)
    }

    @Test
    fun signComesFromSwitch() {
        val d = AdjustmentDraft(LocalDate(2026, 10, 8), negative = true, amount = "143 210,50")
        assertEquals(Money(-14_321_050), d.actual)
        assertEquals(Money(14_321_050), d.copy(negative = false).actual)
        assertNull(d.copy(amount = "abc").actual)
        assertEquals("Не похоже на сумму", d.copy(amount = "abc").amountError)
        val back = AdjustmentDraft.of(Adjustment(3, LocalDate(2026, 10, 7), Money(-14_321_050), Money(-15_000_000)))
        assertEquals(Money(-14_321_050), back.actual)
        assertEquals(3L, back.id)
    }

    @Test
    fun purchaseDraftDefaultsAndRoundTrip() {
        val d = PurchaseDraft.new(budget)
        val category = budget.category(requireNotNull(d.categoryId))
        assertEquals("Разовые покупки", budget.section(category.sectionId).name)
        val p = Purchase(5, "Зимняя резина", Money.rub(30_000), category.id, priority = 2, desiredDate = LocalDate(2026, 11, 1), note = "R16")
        assertEquals(p, PurchaseDraft.of(p).toPurchase(p))
        assertNull(d.toPurchase(null), "без названия и суммы — нечего сохранять")
        assertEquals("Сумма больше нуля", d.copy(amount = "0").amountError)
    }
}
