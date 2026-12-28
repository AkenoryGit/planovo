package com.akenory.planovo

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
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
        val byName = { name: String -> budget.categories.single { it.name == name }.id }
        // Магазин и автобус знакомы по сентябрьской выписке — статью спрашивать не нужно.
        val taught = listOf("Покупка СУПЕРМАРКЕТ ЛЕНТОЧКА" to "Еда домой", "Покупка ГОРОДСКОЙ ТРАНСПОРТ 12 поездок" to "Автобус").associate { (text, name) ->
            val id = Ids.next()
            id to OneOff(id, LocalDate(2026, 9, 12), Money(100_000), byName(name), OpStatus.FACT, note = Reconcile.bankNote(text))
        }
        val review = Reconcile.review(budget.apply(Change(oneOffs = taught)), listOf(card, savings), day)
        val cafe = review.group(ImportGroup.NEW).first()
        val answers = if (answered) mapOf(cafe.id to ImportAnswer.Spend(byName("Обеды и перекусы"))) else emptyMap()
        return ImportUi(names = listOf(card.name, savings.name), review = review, answers = answers)
    }

    /** После перерыва (этап 25): девять незнакомых мест, в некоторых платили по нескольку раз; ответов ещё нет. */
    fun afterBreak(budget: Budget): ImportUi {
        val places = listOf(
            "АПТЕКА РОМАШКА" to 187_000L, "ПЕКАРНЯ БУЛОЧКА" to 42_000L, "ЗООТОВАРЫ ХВОСТИК" to 236_500L,
            "ТАКСИ ГОРОД" to 61_300L, "КИНОТЕАТР ЛУЧ" to 128_000L, "СТРОЙМАТЕРИАЛЫ МАСТЕР" to 414_900L,
            "ЦВЕТЫ НА УГЛУ" to 250_000L, "КНИЖНАЯ ПОЛКА" to 93_700L, "ХИМЧИСТКА БЛЕСК" to 156_000L,
        )
        val lines = places.flatMapIndexed { i, (name, kopecks) -> List(i % 3 + 1) { k -> line(2 + i + k * 4, -kopecks - k * 1_100L, "Покупка $name") } }
        val review = Reconcile.review(budget, listOf(statement("Карта", lines)), day)
        return ImportUi(names = listOf("Карта"), review = review)
    }
}
