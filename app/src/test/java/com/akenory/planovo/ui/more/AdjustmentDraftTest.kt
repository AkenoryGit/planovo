package com.akenory.planovo.ui.more

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.CardSum
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.checkNow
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

    /** Сверка по картам (этап 25): складывает приложение, долг по кредитке — лимит минус доступно. */
    @Test
    fun cardsAreAddedUp() {
        val first = AdjustmentDraft.now(forecast)
        assertEquals(LocalDate(2026, 10, 8), first.date)
        assertEquals(listOf(CardInput("Карта")), first.cards, "сверок по картам ещё не было — одна пустая карта")
        assertNull(first.actual, "суммы нет — сохранять нечего")

        val d = first.copy(cards = listOf(CardInput("Карта Паши", "12 340"), CardInput("Кредитка", "110 400,50", limit = "300 000")))
        assertEquals(Money(1_234_000 - 18_959_950), d.actual)
        assertEquals(d.actual, d.check?.total)
        assertNull(d.copy(cards = d.cards!!.map { if (it.isCredit) it.copy(limit = "") else it }).actual, "без лимита долг не посчитать")
        assertEquals("Не похоже на сумму", CardInput("Карта", "12 рублей").amountError)
    }

    /** Карты и лимиты помнит прошлая сверка: в следующий раз остаётся ввести суммы; в тот же день стоят и они. */
    @Test
    fun cardsAreRememberedFromTheLastCheck() {
        val note = CheckNote(forecast.today, Money.rub(-71_600), listOf(CardSum("Карта Паши", Money.rub(12_340)), CardSum("Кредитка", Money.rub(216_060), Money.rub(300_000))))
        val checked = budget.apply(forecast.checkNow(note))
        val again = AdjustmentDraft.now(Forecast(checked, today = LocalDate(2026, 10, 8)))
        assertEquals(note.cards, again.cards!!.map { it.sum })
        val later = AdjustmentDraft.now(Forecast(checked, today = LocalDate(2026, 10, 20)))
        assertEquals(listOf("Карта Паши", "Кредитка"), later.cards!!.map { it.name })
        assertTrue(later.cards!!.all { it.amount.isEmpty() }, "суммы вводят заново")
        assertEquals(Money.rub(300_000), Money.parse(later.cards!![1].limit!!), "лимит уже стоит")
    }

    @Test
    fun anotherDayStartsFromYesterday() {
        val past = AdjustmentDraft.past(forecast)
        assertEquals(LocalDate(2026, 10, 7), past.date)
        assertTrue(past.negative, "в долгу по кредиткам — «в минусе»")
        assertNull(past.cards)
        assertNull(past.check, "сверка на другой день — одной суммой, без карт")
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
