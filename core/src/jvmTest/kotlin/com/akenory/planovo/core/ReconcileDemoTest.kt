package com.akenory.planovo.core

import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

// Разбор выписки на демо-семье — те же выдуманные строки, что в снимке экрана «Разбор выписки» (ImportSamples).
class ReconcileDemoTest {
    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")).readText(),
    ).withBuiltInCalendar()

    private fun line(d: Int, kopecks: Long, text: String) = StatementLine(LocalDate(2026, 10, d), Money(kopecks), text)

    @Test
    fun demoStatementsFallIntoGroups() {
        val loan = budget.rules.first { budget.category(it.categoryId).name.startsWith("Кредит наличными") }
        val card = Statement(
            "Карта",
            listOf(
                line(13, -14_500, "Оплата товаров и услуг КОФЕЙНЯ НА УГЛУ MCC 5814"),
                line(14, -393_251, "Покупка СУПЕРМАРКЕТ ЛЕНТОЧКА"),
                line(15, -47_600, "Покупка ГОРОДСКОЙ ТРАНСПОРТ 12 поездок"),
                line(16, -2_500_000, "Покупка ЭЛЕКТРОНИКА ПЛЮС"),
                line(18, 440_100, "Возврат покупки ЭЛЕКТРОНИКА ПЛЮС"),
                line(17, -300_000, "Снятие наличных в банкомате"),
                line(17, -114_800, "Перевод клиенту по номеру телефона +7 900 ***-11-22"),
                line(12, -2_000_000, "Перевод на карту другого банка"),
                line(10, -loan.amount.kopecks, "Погашение кредита по договору"),
            ),
            Money.ZERO, Money.ZERO, checked = true,
        )
        val savings = Statement("Накопительный", listOf(line(12, 2_000_000, "Пополнение со счёта карты")), Money.ZERO, Money.ZERO, true)
        val review = Reconcile.review(budget, listOf(card, savings), LocalDate(2026, 10, 20))
        val groups = review.items.map { it.group }
        assertEquals(
            listOf(
                ImportGroup.NEW, ImportGroup.NEW, ImportGroup.NEW, ImportGroup.NEW, ImportGroup.MERGED,
                ImportGroup.QUESTION, ImportGroup.QUESTION, ImportGroup.OWN, ImportGroup.PLAN, ImportGroup.OWN,
            ),
            groups,
        )
        assertEquals("КОФЕЙНЯ НА УГЛУ", review.items[0].merchant)
        assertEquals(Money(2_059_900), review.items[3].amount)
    }
}
