package com.akenory.planovo.core

import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.statement.BankNotice
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportDraft
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.ImportOutcome
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import com.akenory.planovo.core.statement.repeatedLines
import kotlinx.datetime.DayOfWeek
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Одна операция в нескольких выписках (этап 25): уведомления банка и его выписка, две выписки одного счёта с общими
 * днями, тот же файл под другим именем — и что остаётся в разборе, когда внесли не всё. Сегодня вт 27.10.2026.
 */
class RepeatsTest {
    private val today = d("2026-10-27")

    /** Еда — по субботам на неделю: 03–09.10, 10–16.10, 17–23.10, 24–30.10. */
    private val food = Rule(4, FOOD, rub(7_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), d("2026-10-03"))

    private fun budget(vararg oneOffs: OneOff) = Budget(
        account = Account(d("2026-10-01"), rub(50_000), Money.ZERO),
        sections = listOf(Section(1, "Доходы", SectionKind.INCOME, 0), Section(3, "Повседневные", SectionKind.EXPENSE, 2)),
        categories = listOf(Category(SALARY, 1, "Зарплата"), Category(FOOD, 3, "Еда домой"), Category(BUS, 3, "Транспорт")),
        rules = listOf(food),
        oneOffs = oneOffs.toList(),
    )

    private fun line(day: String, rubles: Double, text: String) = StatementLine(d(day), Money((rubles * 100).roundToLong()), text)
    private fun card(name: String, vararg lines: StatementLine) = Statement(name, lines.toList(), Money.ZERO, Money.ZERO, checked = true)
    private fun notices(vararg lines: StatementLine) = BankNotice.statement(lines.toList())
    private fun Budget.review(vararg statements: Statement) = Reconcile.review(this, statements.toList(), today)
    private fun Budget.spent() = oneOffs.map { it.amount }

    private val market = line("2026-10-10", -1_234.5, "СУПЕРМАРКЕТ 12")
    private val bakery = line("2026-10-12", -310.0, "ПЕКАРНЯ")

    @Test
    fun noticeAndStatementLineAreOnePurchase() {
        // Уведомление пришло 12-го, банк провёл покупку 14-го.
        val card = card(
            "Карта",
            line("2026-10-10", -1_234.5, "Оплата товаров и услуг СУПЕРМАРКЕТ 12 MOSCOW RUS"),
            line("2026-10-14", -310.0, "Покупка ПЕКАРНЯ 1"),
        )
        for (statements in listOf(listOf(notices(market, bakery), card), listOf(card, notices(market, bakery)))) {
            val review = budget().review(*statements.toTypedArray())
            assertEquals(2, review.repeatedCount)
            // Считаем строку выписки: описание в ней точнее, по нему запомним статью.
            assertTrue(review.group(ImportGroup.REPEATED).all { review.statements[it.statement].name == BankNotice.NAME })
            val answers = review.items.associate { it.id to ImportAnswer.Spend(FOOD) }
            assertEquals(2, review.entering(answers))
            val b = budget()
            assertEquals(listOf(Money(123_450), Money(31_000)), b.apply(Reconcile.change(b, review, answers)).spent())
        }
    }

    @Test
    fun differentPurchaseOnTheSameSumStays() {
        // Та же сумма, но через два дня и в другом месте — это уже другая трата.
        val review = budget().review(notices(line("2026-10-10", -500.0, "АПТЕКА")), card("Карта", line("2026-10-12", -500.0, "Покупка ЦВЕТЫ")))
        assertEquals(0, review.repeatedCount)
        // Два одинаковых уведомления — одна трата, а в выписке их две: вторую не потеряем.
        val ticket = line("2026-10-12", -32.0, "АВТОБУС")
        assertEquals(1, budget().review(notices(ticket), card("Карта", ticket, ticket)).repeatedCount)
    }

    @Test
    fun overlappingStatementsOfOneAccountCountOnce() {
        val first = card(
            "Октябрь.pdf",
            line("2026-10-05", -700.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-10", -1_234.5, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-12", -310.0, "Покупка ПЕКАРНЯ 1"),
        )
        val second = card(
            "Неделя.csv",
            line("2026-10-10", -1_234.5, "СУПЕРМАРКЕТ 12"),
            line("2026-10-12", -310.0, "ПЕКАРНЯ 1"),
            line("2026-10-12", -95.0, "ПЕКАРНЯ 1"),
            line("2026-10-15", -800.0, "СУПЕРМАРКЕТ 12"),
        )
        assertEquals(mapOf(3 to 1, 4 to 2), repeatedLines(listOf(first, second)))
        val review = budget().review(first, second)
        assertEquals(5, review.entering(review.items.associate { it.id to ImportAnswer.Spend(FOOD) }))
        // Тот же файл под другим именем ничего не добавляет.
        val copy = first.copy(name = "Октябрь (1).pdf")
        assertEquals(mapOf(3 to 0, 4 to 1, 5 to 2), repeatedLines(listOf(first, copy)))
        assertEquals(listOf(0, 1, 2, 0, 1, 2), repeatedLines(listOf(first, copy, first.copy(name = "Октябрь (2).pdf"))).entries.sortedBy { it.key }.map { it.value })
    }

    @Test
    fun statementsMeetingOnOneDayCountItOnce() {
        // Первую скачали 12-го утром, вторую — с 12-го: утренний билет есть в обеих, вечерний — только во второй.
        val ticket = line("2026-10-12", -32.0, "АВТОБУС 7")
        val first = card("Начало", line("2026-10-05", -700.0, "СУПЕРМАРКЕТ 12"), ticket)
        val second = card("Конец", ticket, ticket, line("2026-10-12", -310.0, "ПЕКАРНЯ 1"), line("2026-10-15", -800.0, "СУПЕРМАРКЕТ 12"))
        assertEquals(mapOf(2 to 1), repeatedLines(listOf(first, second)))
        assertEquals(mapOf(5 to 0), repeatedLines(listOf(second, first)))
        // Утром купили и то, чего во второй нет, — значит, это другая карта.
        val other = first.copy(lines = first.lines + line("2026-10-12", -90.0, "ПЕКАРНЯ 1"))
        assertEquals(emptyMap(), repeatedLines(listOf(other, second)))
    }

    @Test
    fun equalTicketsOfTwoPeopleAreTwoPurchases() {
        val his = card(
            "Паша",
            line("2026-10-05", -32.0, "АВТОБУС 7"), line("2026-10-06", -900.0, "ЗАПРАВКА"), line("2026-10-07", -250.0, "СТОЛОВАЯ"), line("2026-10-14", -410.0, "АПТЕКА"),
        )
        val hers = card(
            "Аня",
            line("2026-10-05", -32.0, "АВТОБУС 7"), line("2026-10-06", -1_500.0, "СУПЕРМАРКЕТ 12"), line("2026-10-09", -300.0, "ЦВЕТЫ"), line("2026-10-14", -120.0, "ПЕКАРНЯ 1"),
        )
        assertEquals(emptyMap(), repeatedLines(listOf(his, hers)))
        // И когда с карты платят только за автобус, а ездят вместе.
        val days = List(5) { "2026-10-0${it + 5}" }
        val bus = card("Карта на проезд", *days.flatMap { day -> List(2) { line(day, -32.0, "АВТОБУС 7") } }.toTypedArray())
        val daily = card("Паша", *days.flatMap { day -> List(2) { line(day, -32.0, "АВТОБУС 7") } + List(3) { line(day, -100.0 - it, "СТОЛОВАЯ") } }.toTypedArray())
        assertEquals(emptyMap(), repeatedLines(listOf(daily, bus)))
        // Уведомления — с карт этого телефона, а выписка — второй карты: совпал только билет.
        val told = notices(*his.lines.toTypedArray())
        assertEquals(emptyMap(), repeatedLines(listOf(told, hers)))
        assertEquals(4, repeatedLines(listOf(told, hers, his)).size)
    }

    @Test
    fun secondCardLoadedLaterKeepsItsPurchases() {
        val his = card("Паша", line("2026-10-10", -500.0, "ЗАПРАВКА"), line("2026-10-11", -640.0, "СТОЛОВАЯ"), line("2026-10-12", -1_234.5, "СУПЕРМАРКЕТ 12"))
        val hers = card("Аня", line("2026-10-11", -500.0, "ЦВЕТЫ"), line("2026-10-11", -870.0, "АПТЕКА"), line("2026-10-12", -90.0, "ПЕКАРНЯ 1"))
        val b = budget().let { b -> b.apply(Reconcile.change(b, b.review(his), mapOf(0 to ImportAnswer.Spend(BUS), 1 to ImportAnswer.Spend(FOOD), 2 to ImportAnswer.Spend(FOOD)))) }
        // Столько же, но это не заправка: у второй карты свои покупки.
        assertEquals(0, b.review(hers).recordedCount)
        // Свою же выписку узнаём и под другими названиями: банк прислал её таблицей.
        val table = his.copy(name = "Паша.csv", lines = his.lines.map { it.copy(text = "Операция ${it.date.dayOfMonth} по категории") })
        assertEquals(3, b.review(table).recordedCount)
    }

    @Test
    fun monthWithoutStatementIsNotClosed() {
        // Записали руками покупку недели 10–16.10, а выписки загрузили только за соседние дни.
        val b = budget(OneOff(100, d("2026-10-12"), rub(1_000), FOOD, OpStatus.FACT))
        val before = card("Начало", line("2026-10-02", -100.0, "ПЕКАРНЯ 1"), line("2026-10-09", -400.0, "ПЕКАРНЯ 1"))
        val after = card("Конец", line("2026-10-20", -200.0, "ПЕКАРНЯ 1"), line("2026-10-26", -300.0, "ПЕКАРНЯ 1"))
        val review = b.review(before, after)
        val weeks = review.budgets(review.items.associate { it.id to ImportAnswer.Spend(FOOD) })
        assertEquals(listOf("2026-10-03" to true, "2026-10-17" to false, "2026-10-24" to false), weeks.map { it.operation.envelope!!.from.toString() to it.covered })
        // Выписки подряд — одно целое: эта неделя в них вся.
        val whole = b.review(before, card("Середина", line("2026-10-10", -50.0, "ПЕКАРНЯ 1"), line("2026-10-19", -60.0, "ПЕКАРНЯ 1")))
        assertTrue(whole.budgets(whole.items.associate { it.id to ImportAnswer.Spend(FOOD) }).single { it.operation.envelope!!.from == d("2026-10-10") }.covered)
    }

    @Test
    fun savedLinesDoNotComeBackAndQuestionsStay() {
        val b = budget()
        val st = card("Карта", line("2026-10-10", -1_234.5, "Покупка СУПЕРМАРКЕТ 12"), line("2026-10-12", -310.0, "Покупка ПЕКАРНЯ 1"))
        val review = b.review(st)
        val answers = mapOf(0 to ImportAnswer.Spend(FOOD))
        assertEquals(2, review.waiting(answers))
        val after = review.afterSaving(answers)
        assertEquals(mapOf<Int, ImportAnswer>(0 to ImportAnswer.Skip), after)
        val saved = b.apply(Reconcile.change(b, review, answers))
        val left = saved.review(st)
        assertEquals(1, left.waiting(after))
        assertEquals(listOf(1), left.unanswered(after).single().ids)
        // Внесённую покупку удалили — разбор её не вернёт.
        val removed = b.review(st)
        assertEquals(ImportOutcome.Aside(), removed.outcomes(after)[0])
        assertEquals(1, removed.waiting(after))
    }

    @Test
    fun answerPassesFromNoticeToStatementLine() {
        val list = listOf(notices(market), card("Карта", line("2026-10-10", -1_234.5, "Покупка СУПЕРМАРКЕТ 12 MOSCOW")))
        val review = budget().review(*list.toTypedArray())
        assertEquals(mapOf<Int, ImportAnswer>(1 to ImportAnswer.Spend(BUS)), review.carried(mapOf(0 to ImportAnswer.Spend(BUS))))
        // Свой ответ у строки выписки уже есть — он и остаётся.
        assertEquals(mapOf<Int, ImportAnswer>(1 to ImportAnswer.Skip), review.carried(mapOf(0 to ImportAnswer.Spend(BUS), 1 to ImportAnswer.Skip)))
    }

    @Test
    fun answersStayWithTheirLinesWhenMoreArrives() {
        val card = card("Карта", line("2026-10-11", -100.0, "АПТЕКА"), line("2026-10-11", -100.0, "АПТЕКА"))
        val before = listOf(notices(market), card)
        val answers = mapOf(0 to ImportAnswer.Spend(FOOD), 2 to ImportAnswer.Forgot)
        // Новое уведомление старше прежнего: встаёт первым, и все номера сдвигаются.
        val older = line("2026-10-08", -75.0, "ЦВЕТЫ")
        val now = ImportDraft.added(before, listOf(notices(older)))
        assertEquals(listOf(listOf(older, market), card.lines), now.map { it.lines })
        assertEquals(mapOf(1 to ImportAnswer.Spend(FOOD), 3 to ImportAnswer.Forgot), ImportDraft.moved(answers, before, now))
        // Ту же выписку второй раз не берём; выписку этой карты за другие дни — берём.
        assertEquals(now, ImportDraft.added(now, listOf(card)))
        assertEquals(3, ImportDraft.added(now, listOf(card.copy(lines = listOf(bakery)))).size)
    }

    @Test
    fun undoReturnsTheReviewTogetherWithNewLines() {
        val card = card("Карта", line("2026-10-11", -100.0, "АПТЕКА"))
        val answers = mapOf(0 to ImportAnswer.Spend(FOOD))
        // Разбор внесли и закрыли, потом пришло уведомление, на него ответили — и нажали «Отменить».
        val (all, back) = ImportDraft.returned(listOf(card), answers, now = listOf(notices(market)), since = mapOf(0 to ImportAnswer.Skip))
        assertEquals(listOf("Карта", BankNotice.NAME), all.map { it.name })
        assertEquals(mapOf(0 to ImportAnswer.Spend(FOOD), 1 to ImportAnswer.Skip), back)
        // Часть вопросов осталась: внесённые строки снова ждут, а не считаются пропущенными.
        val (same, answersBack) = ImportDraft.returned(listOf(card), answers, now = listOf(card), since = mapOf(0 to ImportAnswer.Skip))
        assertEquals(listOf(card), same)
        assertEquals(answers, answersBack.filterKeys { it == 0 })
        assertEquals(1, answersBack.size)
    }

    @Test
    fun wordsAgreeWithNumbers() {
        fun review(vararg lines: StatementLine) = budget().review(card("Карта", *lines))
        val one = review(market)
        val food = mapOf(0 to ImportAnswer.Spend(FOOD))
        assertEquals("Внести 1 трату", one.buttonText(food))
        assertEquals("Внесена 1 трата", one.savedText(food))
        val two = review(market, bakery)
        assertEquals("Внесены 2 траты", two.savedText(food + (1 to ImportAnswer.Forgot)))
        val five = review(*List(5) { line("2026-10-1$it", -100.0 - it, "ПЕКАРНЯ 1") }.toTypedArray())
        assertEquals("Внесено 5 трат", five.savedText(List(5) { it to ImportAnswer.Spend(FOOD) }.toMap()))
        // Вместе с поступлением — «операции».
        val income = review(market, line("2026-10-12", 700.0, "Перевод от Анна П."))
        assertEquals("Внести 2 операции", income.buttonText(food + (1 to ImportAnswer.Spend(SALARY))))
        assertEquals("Готово", one.buttonText(mapOf(0 to ImportAnswer.Skip)))
    }

    private companion object {
        const val SALARY = 10L
        const val FOOD = 30L
        const val BUS = 32L
    }
}
