package com.akenory.planovo

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import com.akenory.planovo.ui.statement.ImportUi
import kotlinx.datetime.LocalDate

/**
 * Разбор выписки на демо-семье (этап 16): две выдуманные выписки — карта и накопительный счёт — на 20.10.2026.
 * Строки придуманы: кафе, магазин, автобус, покупка с возвратом, снятие наличных, перевод человеку, перевод
 * на свой счёт и платёж по кредиту из плана.
 */
object ImportSamples {
    val day: LocalDate = LocalDate(2026, 10, 20)

    private fun line(d: Int, kopecks: Long, text: String) = StatementLine(LocalDate(2026, 10, d), Money(kopecks), text)

    private fun statement(name: String, lines: List<StatementLine>) = Statement(
        name,
        lines,
        Money(lines.filter { !it.isExpense }.sumOf { it.amount.kopecks }),
        Money(lines.filter { it.isExpense }.sumOf { -it.amount.kopecks }),
        checked = true,
    )

    fun ui(budget: Budget, answered: Boolean = true): ImportUi {
        val loan = budget.rules.first { budget.category(it.categoryId).name.startsWith("Кредит наличными") }
        val card = statement(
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
        )
        val savings = statement("Накопительный", listOf(line(12, 2_000_000, "Пополнение со счёта карты")))
        val review = Reconcile.review(budget, listOf(card, savings), day)
        val fresh = review.group(ImportGroup.NEW)
        val byName = { name: String -> budget.categories.single { it.name == name }.id }
        val answers = if (!answered) emptyMap() else buildMap {
            fresh.getOrNull(0)?.let { put(it.id, ImportAnswer.Spend(byName("Обеды и перекусы"))) }
            fresh.getOrNull(1)?.let { put(it.id, ImportAnswer.Spend(byName("Еда домой"))) }
            fresh.getOrNull(2)?.let { put(it.id, ImportAnswer.Spend(byName("Автобус"))) }
        }
        return ImportUi(names = listOf(card.name, savings.name), review = review, answers = answers)
    }
}
