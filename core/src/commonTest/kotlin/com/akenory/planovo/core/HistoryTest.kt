package com.akenory.planovo.core

import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.sync.History
import com.akenory.planovo.core.sync.snapshot
import kotlin.test.Test
import kotlin.test.assertEquals

/** «История изменений» (шаг 11.3): что сделала правка — по-русски, коротко. */
class HistoryTest {
    private val loan = TestData.rule(5, TestData.LOAN, rub(12_500), Schedule.MonthlyOnDay(15), "2026-01-15")
    private val budget = TestData.budget("2026-10-01", rub(100_000), rules = listOf(loan.copy(title = "Ипотека")))
    private val money = { m: Money -> m.format().replace(Money.NBSP, " ") }
    private fun text(change: Change) = History.items(change, budget, money)

    @Test
    fun operations() {
        val food = OneOff(10, d("2026-10-12"), rub(1_200), TestData.FOOD, OpStatus.FACT, note = "Пятёрочка")
        val salary = OneOff(11, d("2026-10-15"), rub(90_000), TestData.SALARY)
        assertEquals(
            listOf("Трата 1 200 ₽ · Еда домой · 12.10 «Пятёрочка»", "Доход 90 000 ₽ · Зарплата · 15.10"),
            text(Change(oneOffs = mapOf(10L to food, 11L to salary))),
        )
        assertEquals(listOf("Трата 300 ₽ · Еда домой · 12.10 — пропущена"), text(Change(oneOffs = mapOf(12L to food.copy(id = 12, amount = rub(300), note = "", status = OpStatus.SKIPPED)))))
        assertEquals(listOf("Удалена разовая операция"), text(Change(oneOffs = mapOf(10L to null))))
    }

    @Test
    fun regularAndMarks() {
        val key = EditKey(5, d("2026-10-15"))
        assertEquals(listOf("Ипотека 15.10: прошло"), text(Change(edits = mapOf(key to OccurrenceEdit(5, key.originalDate, status = OpStatus.FACT)))))
        assertEquals(
            listOf("Ипотека 15.10: перенос на 16.10, сумма 13 000 ₽"),
            text(Change(edits = mapOf(key to OccurrenceEdit(5, key.originalDate, newDate = d("2026-10-16"), newAmount = rub(13_000))))),
        )
        assertEquals(listOf("Ипотека 15.10: как по плану"), text(Change(edits = mapOf(key to null))))
        assertEquals(listOf("Регулярная «Ипотека» 12 500 ₽"), text(Change(rules = mapOf(5L to loan.copy(title = "Ипотека")))))
        // Без названия — по статье; удалённая из бюджета — просто «регулярная».
        assertEquals(listOf("Регулярная «Кредит» 12 500 ₽"), text(Change(rules = mapOf(6L to loan.copy(id = 6)))))
        assertEquals(listOf("регулярная 01.11: прошло"), text(Change(edits = mapOf(EditKey(99, d("2026-11-01")) to OccurrenceEdit(99, d("2026-11-01"), status = OpStatus.FACT)))))
        assertEquals(listOf("Удалена регулярная"), text(Change(rules = mapOf(5L to null))))
    }

    @Test
    fun otherRecords() {
        assertEquals(
            listOf("Покупка «Диван» 45 000 ₽ — в плане", "Сверка с банком на 12.10: −232 594 ₽", "Подкатегория «Кофе»", "Настройки расчёта"),
            text(
                Change(
                    purchases = mapOf(1L to Purchase(1, "Диван", rub(45_000), TestData.FOOD, status = PurchaseStatus.PLANNED)),
                    adjustments = mapOf(2L to Adjustment(2, d("2026-10-12"), rub(-232_594), rub(-200_000))),
                    categories = mapOf(30L to Category(30, 2, "Кофе", parentId = TestData.FOOD)),
                    settings = budget.settings.copy(horizonMonths = 36),
                ),
            ),
        )
        assertEquals(listOf("Статья «Кредит» — в архиве"), text(Change(categories = mapOf(TestData.LOAN to budget.categories[1].copy(archived = true)))))
    }

    @Test
    fun summaryAndWholeBudget() {
        val ops = (1L..5L).associateWith { OneOff(it, d("2026-10-12"), rub(100 * it), TestData.FOOD) }
        assertEquals("Трата 100 ₽ · Еда домой · 12.10; Трата 200 ₽ · Еда домой · 12.10 и ещё 3", History.summary(Change(oneOffs = ops), budget, money))
        assertEquals("Без изменений", History.summary(Change(), budget, money))
        // Снимок бюджета (создание семьи) — одной строкой, а не сотней.
        val big = budget.copy(categories = budget.categories + (100L..150L).map { Category(it, 2, "Статья $it") })
        assertEquals("Данные целиком: 57 записей", History.summary(big.snapshot(), big, money))
        // Суммы при «глазе» — как скажет приложение.
        assertEquals(listOf("Регулярная «Ипотека» •••"), History.items(Change(rules = mapOf(5L to loan.copy(title = "Ипотека"))), budget) { "•••" })
    }
}
