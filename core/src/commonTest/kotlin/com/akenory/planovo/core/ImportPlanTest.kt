package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.edit.APPROXIMATELY
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.FORGOTTEN
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.spreadSpent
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
import com.akenory.planovo.core.statement.ImportQuestion
import com.akenory.planovo.core.statement.ImportReview
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import kotlinx.datetime.DayOfWeek
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Выписка и план (этап 25): покупки берутся из бюджета недели, платёж получает сумму из банка, похожее — вопросом,
 * повторная загрузка ничего не задваивает. Старт — чт 01.10.2026, на картах 50 000 ₽, сегодня вт 27.10.
 */
class ImportPlanTest {
    private val today = d("2026-10-27")
    private val sections = listOf(
        Section(1, "Доходы", SectionKind.INCOME, 0),
        Section(2, "Обязательные", SectionKind.EXPENSE, 1),
        Section(3, "Повседневные", SectionKind.EXPENSE, 2),
        Section(4, "Разовые покупки", SectionKind.EXPENSE, 3),
    )
    private val categories = listOf(
        Category(SALARY, 1, "Зарплата"),
        Category(RENT, 2, "Квартплата"),
        Category(LOAN, 2, "Ипотека"),
        Category(FOOD, 3, "Еда домой"),
        Category(CAFE, 3, "Кафе", parentId = FOOD),
        Category(DOG, 2, "Собака"),
        Category(THINGS, 4, "Вещи"),
    )
    private val salary = Rule(1, SALARY, rub(100_000), Schedule.MonthlyOnDay(10), d("2026-10-10"))
    private val rent = Rule(2, RENT, rub(7_700), Schedule.MonthlyOnDay(12), d("2026-10-12"))
    private val loan = Rule(3, LOAN, rub(30_000), Schedule.MonthlyOnDay(20), d("2026-10-20"))
    /** Еда — по субботам на неделю: 03–09.10, 10–16.10, 17–23.10, 24–30.10. */
    private val food = Rule(4, FOOD, rub(7_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), d("2026-10-03"))
    private val dog = Rule(6, DOG, rub(2_300), Schedule.MonthlyOnDay(14), d("2026-10-14"))

    private fun budget(vararg rules: Rule, oneOffs: List<OneOff> = emptyList()) = Budget(
        account = Account(d("2026-10-01"), rub(50_000), Money.ZERO),
        sections = sections,
        categories = categories,
        rules = rules.toList(),
        oneOffs = oneOffs,
    )

    private fun line(date: String, rubles: Double, text: String) = StatementLine(d(date), Money((rubles * 100).roundToLong()), text)
    private fun card(vararg lines: StatementLine, name: String = "Карта") = Statement(name, lines.toList(), Money.ZERO, Money.ZERO, checked = true)
    private fun Budget.review(vararg statements: Statement): ImportReview = Reconcile.review(this, statements.toList(), today)
    private fun Budget.load(review: ImportReview, answers: Map<Int, ImportAnswer> = emptyMap(), closeRest: Boolean = true): Budget {
        val change = Reconcile.change(this, review, answers, closeRest)
        return with(change)
    }

    /** Правка и «Отменить» после неё возвращает как было. */
    private fun Budget.with(change: Change): Budget {
        val after = apply(change)
        assertEquals(this, after.apply(inverse(change)), "«Отменить» возвращает как было")
        return after
    }

    private fun Budget.ops(): List<Operation> = Forecast(this, today, d("2026-12-31")).operations
    private fun Budget.of(category: Long, day: String): Operation = ops().single { it.categoryId == category && it.nominalDate == d(day) }
    private fun Budget.on(day: String): Money = Forecast(this, today, d("2026-12-31")).balanceOn(d(day))!!
    private fun byHand(id: Long, day: String, rubles: Double, category: Long, note: String = "") =
        OneOff(id, d(day), Money((rubles * 100).roundToLong()), category, OpStatus.FACT, note = note)

    private fun all(review: ImportReview, category: Long) = review.items.associate { it.id to ImportAnswer.Spend(category) }

    @Test
    fun purchasesComeOutOfTheWeekAndTheRestIsClosed() {
        val before = budget(food)
        val st = card(
            line("2026-10-10", -1_200.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-13", -900.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-19", -3_000.0, "Покупка СУПЕРМАРКЕТ 12"),
        )
        val review = before.review(st)
        // Одно место — один вопрос.
        val card = review.cards(emptyMap()).single()
        assertEquals(ImportQuestion.PLACE, card.question)
        assertEquals(rub(5_100), card.total)
        val answers = all(review, FOOD)
        assertTrue(review.unanswered(answers).isEmpty())
        // Выписка с 10 по 19 октября: целиком в ней только неделя 10–16.
        val uses = review.budgets(answers)
        assertEquals(listOf(true, false), uses.map { it.covered })
        assertEquals(rub(4_900), review.leftInBudgets(answers))

        val after = before.load(review, answers)
        assertEquals(3, after.oneOffs.size)
        val week = after.of(FOOD, "2026-10-10")
        assertEquals(OpStatus.FACT to Money.ZERO, week.status to week.amount, "остальное не потратили")
        val next = after.of(FOOD, "2026-10-17")
        assertEquals(OpStatus.PLAN to rub(4_000), next.status to next.amount, "неделя в выписке не до конца — остаток ждёт")

        // «Остальное не потратили» выключили — остаток недели ждёт ответа.
        val waiting = before.load(review, answers, closeRest = false).of(FOOD, "2026-10-10")
        assertEquals(OpStatus.PLAN to rub(4_900), waiting.status to waiting.amount)
    }

    @Test
    fun balanceIsTheSameAsInTheBank() {
        val before = budget(salary, rent, food)
        val st = card(
            line("2026-10-02", -500.0, "Покупка КАФЕ УЮТ"),
            line("2026-10-05", -2_000.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-10", 100_000.0, "Зачисление заработной платы"),
            line("2026-10-12", -8_140.0, "Оплата услуг КВАРТПЛАТА за сентябрь"),
            line("2026-10-14", -4_000.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-16", -300.0, "Покупка КАФЕ УЮТ"),
            line("2026-10-23", -1_000.0, "Покупка СУПЕРМАРКЕТ 12"),
        )
        val review = before.review(st)
        assertEquals(ImportGroup.PLAN, review.items[2].group)
        val answers = mapOf(
            0 to ImportAnswer.Spend(CAFE), 1 to ImportAnswer.Spend(FOOD), 3 to ImportAnswer.Spend(RENT),
            4 to ImportAnswer.Spend(FOOD), 5 to ImportAnswer.Spend(CAFE), 6 to ImportAnswer.Spend(FOOD),
        )
        val after = before.load(review, answers)
        val bank = rub(50_000) + st.lines.sumOfMoney { it.amount }
        assertEquals(bank, after.on("2026-10-23"), "все недели закрыты, лишнего в прогнозе нет")
        val paid = after.of(RENT, "2026-10-12")
        assertEquals(OpStatus.FACT to rub(8_140), paid.status to paid.amount)
        assertEquals(6, after.oneOffs.size + 1, "квартплата — в плане, а не ещё одной тратой")
    }

    @Test
    fun paymentTakesTheSumFromTheBankAndIsKnownNextTime() {
        val before = budget(rent)
        val review = before.review(card(line("2026-10-11", -8_140.35, "Оплата услуг ТСЖ УЮТ договор 77")))
        assertEquals(ImportGroup.NEW, review.items[0].group, "ТСЖ раньше не видели — спросим статью")
        val answers = all(review, RENT)
        assertEquals("Отметить 1 операцию «прошло»", review.buttonText(answers))
        val after = before.load(review, answers)
        val paid = after.of(RENT, "2026-10-12")
        assertEquals(d("2026-10-11"), paid.date)
        assertEquals(Money(814_035), paid.amount)
        assertTrue(after.oneOffs.isEmpty())
        // Описание запомнили у самого платежа: в следующий раз он узнаётся без вопроса и с другой суммой.
        val next = Reconcile.review(after, listOf(card(line("2026-11-12", -8_390.0, "Оплата услуг ТСЖ УЮТ договор 77"))), d("2026-11-20"))
        assertEquals(ImportGroup.PLAN, next.items[0].group)
        assertEquals("Отметить 1 операцию «прошло»", next.buttonText(emptyMap()))
        // Та же выписка ещё раз — уже записано.
        assertEquals(1, after.review(card(line("2026-10-11", -8_140.35, "Оплата услуг ТСЖ УЮТ договор 77"))).recordedCount)
    }

    @Test
    fun sameRoundSumIsAskedNotGuessed() {
        val before = budget(dog, food)
        val st = card(line("2026-10-13", -2_300.0, "Покупка СУПЕРМАРКЕТ 12"))
        val review = before.review(st)
        val card = review.cards(emptyMap()).single()
        assertEquals(ImportQuestion.PLAN, card.question)
        assertEquals(DOG, card.operation!!.categoryId)
        assertEquals("Готово", review.buttonText(emptyMap()), "без ответа ничего не отмечаем")

        // «Да, это она».
        val yes = before.load(review, mapOf(0 to ImportAnswer.Same()))
        assertEquals(OpStatus.FACT, yes.of(DOG, "2026-10-14").status)
        assertTrue(yes.oneOffs.isEmpty())

        // «Нет, это еда»: берётся из недели, а «Собака» ждёт дальше.
        val answers = all(review, FOOD)
        assertTrue(review.unanswered(answers).isEmpty())
        val no = before.load(review, answers, closeRest = false)
        assertEquals(OpStatus.PLAN, no.of(DOG, "2026-10-14").status)
        assertEquals(rub(4_700), no.of(FOOD, "2026-10-10").amount)
    }

    @Test
    fun paymentIsRecognizedByNameOrExactSum() {
        val before = budget(loan, dog.copy(amount = Money(230_047)))
        val review = before.review(card(
            line("2026-10-19", -30_000.0, "Погашение ипотечного кредита"),
            line("2026-10-14", -2_300.47, "ZOOMAG 24"),
        ))
        assertEquals(listOf(ImportGroup.PLAN, ImportGroup.PLAN), review.items.map { it.group })
    }

    @Test
    fun knownPlaceIsNotTakenForThePayment() {
        // Супермаркет уже знаем: 2 300 ₽ в нём — еда, а не «Собака», но подсказку оставляем.
        val before = budget(dog, food, oneOffs = listOf(byHand(1, "2026-10-04", 800.0, FOOD, "Из выписки: СУПЕРМАРКЕТ 12")))
        val review = before.review(card(line("2026-10-13", -2_300.0, "Покупка СУПЕРМАРКЕТ 12")))
        val item = review.items.single()
        assertEquals(ImportGroup.NEW, item.group)
        assertEquals(FOOD, item.categoryId)
        assertEquals(DOG, item.hint!!.categoryId)
        assertEquals(FOOD, item.budget!!.categoryId)
        assertEquals(FOOD, review.places(emptyMap()).single().categoryId)
    }

    @Test
    fun loanThroughAnotherCardIsMarkedOnce() {
        val main = card(line("2026-10-19", -30_000.0, "Перевод на карту другого банка"))
        val other = card(line("2026-10-19", 30_000.0, "Пополнение"), line("2026-10-20", -30_000.0, "Платеж по ипотеке"), name = "Другой банк")
        val review = budget(loan).review(main, other)
        assertEquals(listOf(ImportGroup.OWN, ImportGroup.OWN, ImportGroup.PLAN), review.items.map { it.group })
        // Второй выписки нет: перевод на ту же сумму — вопросом.
        val alone = budget(loan).review(main)
        assertEquals(ImportQuestion.PLAN, alone.cards(emptyMap()).single().question)
    }

    @Test
    fun handRecordOfAnotherSumIsAsked() {
        val before = budget(food, oneOffs = listOf(byHand(1, "2026-10-13", 560.0, FOOD, "магазин")))
        val review = before.review(card(line("2026-10-14", -559.9, "Покупка СУПЕРМАРКЕТ 12"), line("2026-10-15", -575.0, "Покупка СУПЕРМАРКЕТ 12")))
        assertEquals(ImportGroup.RECORDED, review.items[0].group, "559,90 и 560 — одно и то же")
        val answers = mapOf(1 to ImportAnswer.Spend(FOOD))
        assertTrue(review.unanswered(answers).isEmpty(), "запись уже занята первой строкой")

        // Сумма отличается заметнее — спрашиваем, та ли это трата.
        val other = before.review(card(line("2026-10-14", -575.0, "Покупка СУПЕРМАРКЕТ 12")))
        val follow = other.unanswered(mapOf(0 to ImportAnswer.Spend(FOOD))).single()
        assertEquals(ImportQuestion.SAME, follow.question)
        assertEquals(FOOD, follow.categoryId)
        val same = before.load(other, mapOf(0 to ImportAnswer.Same(FOOD)))
        assertEquals(rub(575), same.oneOffs.single().amount)
        assertEquals(d("2026-10-13"), same.oneOffs.single().date, "день — как записал человек")
        assertEquals(1, same.review(card(line("2026-10-14", -575.0, "Покупка СУПЕРМАРКЕТ 12"))).recordedCount)
        val another = before.load(other, mapOf(0 to ImportAnswer.Spend(FOOD, another = true)))
        assertEquals(listOf(rub(560), rub(575)), another.oneOffs.map { it.amount })
    }

    @Test
    fun exactHandRecordTeachesTheCategory() {
        val before = budget(food, oneOffs = listOf(byHand(1, "2026-10-13", 1_234.5, FOOD, "магазин")))
        val review = before.review(card(line("2026-10-13", -1_234.5, "Покупка СУПЕРМАРКЕТ 12"), line("2026-10-21", -940.0, "Покупка СУПЕРМАРКЕТ 12")))
        assertEquals(listOf(ImportGroup.RECORDED, ImportGroup.NEW), review.items.map { it.group })
        assertEquals(FOOD, review.items[1].categoryId)
        assertEquals("Внести 1 трату", review.buttonText(emptyMap()))
    }

    @Test
    fun markedWeekGivesWayToRealPurchases() {
        // Неделю отметили «как в плане» на 7 000 ₽, а потом пришла выписка с покупками на 5 000 ₽.
        val marked = budget(food).let { it.apply(it.setStatus(it.of(FOOD, "2026-10-10"), OpStatus.FACT)) }
        val full = card(
            line("2026-10-10", -2_000.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-16", -3_000.0, "Покупка СУПЕРМАРКЕТ 12"),
        )
        val review = marked.review(full)
        val after = marked.load(review, all(review, FOOD))
        assertEquals(rub(5_000), spentOn(after, "2026-10-10", "2026-10-16"))

        // В выписке только часть недели: остальное из отметки остаётся.
        val part = marked.review(card(line("2026-10-12", -2_000.0, "Покупка СУПЕРМАРКЕТ 12")))
        val half = marked.load(part, all(part, FOOD))
        assertEquals(rub(7_000), spentOn(half, "2026-10-10", "2026-10-16"))
        assertEquals(rub(5_000), half.of(FOOD, "2026-10-10").amount)
    }

    @Test
    fun ownSumOfTheWeekIsNotTouched() {
        // «За неделю 6 200» вписали рукой: покупки уже в ней.
        val before = budget(food).let { b ->
            val done = b.apply(b.setStatus(b.of(FOOD, "2026-10-10"), OpStatus.FACT))
            done.apply(done.setAmount(done.of(FOOD, "2026-10-10"), rub(6_200)))
        }
        val review = before.review(card(line("2026-10-12", -2_000.0, "Покупка СУПЕРМАРКЕТ 12")))
        val answers = all(review, FOOD)
        assertEquals(FOOD, (review.outcomes(answers)[0] as ImportOutcome.Aside).counted!!.categoryId)
        assertEquals("Готово", review.buttonText(answers))
        assertTrue(before.load(review, answers).oneOffs.isEmpty())
        // Всё-таки отдельная — внесём.
        assertEquals(1, before.load(review, mapOf(0 to ImportAnswer.Spend(FOOD, another = true))).oneOffs.size)
    }

    @Test
    fun approximateSumIsReplacedByTheStatement() {
        val before = budget(food).let { b ->
            b.apply(b.spreadSpent(listOf(b.of(FOOD, "2026-10-03"), b.of(FOOD, "2026-10-10")), rub(10_000)))
        }
        assertEquals(APPROXIMATELY, before.of(FOOD, "2026-10-10").note)
        val review = before.review(card(
            line("2026-10-03", -1_000.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-11", -2_500.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-16", -700.0, "Покупка СУПЕРМАРКЕТ 12"),
        ))
        val after = before.load(review, all(review, FOOD))
        assertEquals(rub(4_200), spentOn(after, "2026-10-03", "2026-10-16"))
    }

    private fun spentOn(b: Budget, from: String, to: String): Money =
        b.ops().filter { it.date in d(from)..d(to) && it.status == OpStatus.FACT }.sumOfMoney { it.amount }

    @Test
    fun forgottenKeepsTheTotalAndIsAskedAgain() {
        val before = budget(food)
        val st = card(line("2026-10-12", -1_990.0, "SP PLATEZH 0091"))
        val review = before.review(st)
        val answers = mapOf(0 to ImportAnswer.Forgot)
        assertTrue(review.unanswered(answers).isEmpty())
        val after = before.load(review, answers)
        val spent = after.oneOffs.single()
        assertEquals(FORGOTTEN, after.category(spent.categoryId).name)
        assertEquals(rub(1_990), spent.amount)
        // Вторая загрузка: статья уже есть, строка — уже записана.
        assertEquals(1, after.review(st).recordedCount)
        // «Не помню» — не ответ на будущее.
        val next = after.review(card(line("2026-10-20", -1_500.0, "SP PLATEZH 0091")))
        assertNull(next.items.single().categoryId)
        assertEquals(ImportQuestion.PLACE, next.cards(emptyMap()).single().question)
    }

    @Test
    fun oneCardPerPlaceAndAllCashTogether() {
        val review = budget(food).review(card(
            line("2026-10-04", -300.0, "Покупка ПЕКАРНЯ 1"),
            line("2026-10-05", -3_000.0, "Снятие наличных в банкомате"),
            line("2026-10-06", -310.0, "Покупка ПЕКАРНЯ 1"),
            line("2026-10-08", -2_000.0, "Снятие наличных в банкомате"),
            line("2026-10-09", -900.0, "Перевод Сергей К."),
            line("2026-10-10", 700.0, "Перевод от Анна П."),
        ))
        val cards = review.cards(emptyMap())
        assertEquals(
            listOf(ImportQuestion.CASH to listOf(1, 3), ImportQuestion.PERSON to listOf(4), ImportQuestion.INCOME to listOf(5), ImportQuestion.PLACE to listOf(0, 2)),
            cards.map { it.question to it.ids },
        )
        // Отвеченный вопрос остаётся на своём месте, но больше не ждёт.
        val answers = mapOf(1 to ImportAnswer.Forgot, 3 to ImportAnswer.Forgot)
        assertEquals(cards, review.cards(answers))
        assertEquals(cards.drop(1), review.unanswered(answers))
    }

    @Test
    fun secondLoadOfTheSameStatementAddsNothing() {
        // Жена загрузила ту же выписку раньше: сверка идёт по свежему бюджету, ответы те же.
        val before = budget(salary, rent, food)
        val st = card(
            line("2026-10-05", -2_000.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-05", -2_000.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-10", 100_000.0, "Зачисление заработной платы"),
            line("2026-10-12", -7_700.0, "Оплата КВАРТПЛАТА"),
        )
        val review = before.review(st)
        val answers = mapOf(0 to ImportAnswer.Spend(FOOD), 1 to ImportAnswer.Spend(FOOD))
        val after = before.load(review, answers)
        val again = after.review(st)
        assertEquals(4, again.recordedCount)
        // Ответ на строку, которая уже записана, второй раз её не вносит.
        assertEquals(after, after.apply(Reconcile.change(after, again, again.stillAsked(answers))))
    }

    @Test
    fun noticesDoNotCloseTheWeek() {
        val lines = listOf(line("2026-10-10", -1_000.0, "СУПЕРМАРКЕТ 12"), line("2026-10-16", -500.0, "СУПЕРМАРКЕТ 12"))
        val review = budget(food).review(BankNotice.statement(lines))
        assertFalse(review.budgets(all(review, FOOD)).single().covered, "в уведомлениях может быть не всё")
    }

    @Test
    fun openQuestionKeepsTheWeekOpen() {
        val review = budget(food).review(card(
            line("2026-10-10", -1_000.0, "Покупка СУПЕРМАРКЕТ 12"),
            line("2026-10-14", -650.0, "Покупка НЕПОНЯТНО"),
            line("2026-10-16", -500.0, "Покупка СУПЕРМАРКЕТ 12"),
        ))
        val answers = mapOf(0 to ImportAnswer.Spend(FOOD), 2 to ImportAnswer.Spend(FOOD))
        assertFalse(review.budgets(answers).single().covered)
        assertTrue(review.budgets(answers + (1 to ImportAnswer.Forgot)).single().covered)
    }

    @Test
    fun draftKeepsNewAnswersAndReadsOldOnes() {
        val st = card(line("2026-10-10", -1_000.0, "Покупка"))
        val answers = mapOf(
            0 to ImportAnswer.Spend(FOOD), 1 to ImportAnswer.Spend(FOOD, another = true), 2 to ImportAnswer.Same(),
            3 to ImportAnswer.Same(FOOD), 4 to ImportAnswer.Forgot, 5 to ImportAnswer.Skip,
        )
        assertEquals(listOf(st) to answers, ImportDraft.decode(ImportDraft.encode(listOf(st), answers)))
        val old = """{"statements":[],"answers":[{"id":0,"category":4},{"id":1}]}"""
        assertEquals(mapOf(0 to ImportAnswer.Spend(4), 1 to ImportAnswer.Skip), ImportDraft.decode(old)!!.second)
    }

    private companion object {
        const val SALARY = 10L
        const val RENT = 20L
        const val LOAN = 21L
        const val FOOD = 30L
        const val CAFE = 31L
        const val DOG = 33L
        const val THINGS = 40L
    }
}
