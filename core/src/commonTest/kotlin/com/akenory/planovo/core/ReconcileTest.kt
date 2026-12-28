package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.ImportQuestion
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Сверка выписки (этап 16.2) на выдуманных строках демо-семьи.
class ReconcileTest {
    private val today = d("2026-10-20")

    private fun line(date: String, rubles: Long, text: String) = StatementLine(d(date), rub(rubles), text)

    private fun statement(name: String, vararg lines: StatementLine) = Statement(
        name,
        lines.toList(),
        lines.filter { !it.isExpense }.sumOfMoney { it.amount },
        lines.filter { it.isExpense }.sumOfMoney { it.amount.abs() },
        checked = true,
    )

    private val budget = TestData.budget("2026-10-01", rub(50_000)).copy(
        rules = listOf(
            rule(1, LOAN, rub(12_000), Schedule.MonthlyOnDay(15), "2026-01-15"),
            rule(2, SALARY, rub(80_000), Schedule.MonthlyOnDay(10), "2026-01-10"),
            rule(3, FOOD, rub(5_000), Schedule.Weekly(setOf(DayOfWeek.MONDAY)), "2026-01-05"),
        ),
    )

    @Test
    fun groupsLinesAndEntersInOneChange() {
        val card = statement(
            "Карта",
            line("2026-10-03", -450, "Оплата товаров и услуг ПЕКАРНЯ У ДОМА MCC 5814"),
            line("2026-10-05", -5_000, "Покупка СУПЕРМАРКЕТ ЛЕНТОЧКА"),
            line("2026-10-10", 81_250, "Зачисление заработной платы"),
            line("2026-10-12", -3_000, "Снятие наличных в банкомате"),
            line("2026-10-13", -700, "Перевод клиенту по номеру телефона +7 900 ***-11-22"),
            line("2026-10-14", -20_000, "Перевод на карту другого банка"),
            line("2026-10-15", -12_000, "Погашение кредита"),
        )
        val savings = statement(
            "Накопительный",
            line("2026-10-14", 20_000, "Пополнение со счёта карты"),
        )
        val review = Reconcile.review(budget, listOf(card, savings), today)
        val groups = review.items.associate { it.line.text.take(12) to it.group }
        assertEquals(ImportGroup.NEW, groups["Оплата товар"])
        // Ровно 5 000 в понедельник — но недельный «конверт» продуктов отмечать нельзя.
        assertEquals(ImportGroup.NEW, groups["Покупка СУПЕ"])
        assertEquals(ImportGroup.PLAN, groups["Зачисление з"])
        assertEquals(ImportGroup.QUESTION, groups["Снятие налич"])
        assertEquals(ImportGroup.QUESTION, groups["Перевод клие"])
        assertEquals(ImportGroup.OWN, groups["Перевод на к"])
        assertEquals(ImportGroup.OWN, groups["Пополнение с"])
        assertEquals(ImportGroup.PLAN, groups["Погашение кр"])
        assertEquals(ImportQuestion.CASH, review.items.first { it.group == ImportGroup.QUESTION }.question)
        assertEquals("ПЕКАРНЯ У ДОМА", review.items[0].merchant)

        val answers = mapOf(
            0 to ImportAnswer.Spend(FOOD),
            1 to ImportAnswer.Spend(FOOD),
            3 to ImportAnswer.Skip,
        )
        assertEquals(listOf(4), review.unanswered(answers).flatMap { it.ids })
        assertEquals("Внести 2 траты и отметить\u00A02", review.buttonText(answers))
        val change = Reconcile.change(budget, review, answers)
        val after = budget.apply(change)
        val f = Forecast(after, today)
        val salary = f.operations.first { it.categoryId == SALARY && it.date == d("2026-10-10") }
        assertEquals(OpStatus.FACT, salary.status)
        assertEquals(rub(81_250), salary.amount)
        assertEquals(OpStatus.FACT, f.operations.first { it.categoryId == LOAN && it.date == d("2026-10-15") }.status)
        assertEquals(2, after.oneOffs.size)
        assertTrue(after.oneOffs.all { it.note.startsWith(Reconcile.NOTE_PREFIX) && it.status == OpStatus.FACT })
        // Одна правка — одна отмена.
        assertEquals(budget, after.apply(budget.inverse(change)))

        // Повторная загрузка: всё внесённое и отмеченное — «уже записано», вопросы остаются вопросами.
        val again = Reconcile.review(after, listOf(card, savings), today)
        assertEquals(0, again.newCount)
        assertEquals(0, again.planCount)
        assertEquals(4, again.recordedCount)
        assertEquals(2, again.questionCount)
    }

    @Test
    fun learnsCategoryFromPreviousStatements() {
        val first = statement("Карта", line("2026-10-03", -450, "Оплата товаров и услуг ПЕКАРНЯ У ДОМА MCC 5814"))
        val r1 = Reconcile.review(budget, listOf(first), today)
        assertNull(r1.items[0].categoryId)
        val after = budget.apply(Reconcile.change(budget, r1, mapOf(0 to ImportAnswer.Spend(FOOD))))
        val second = statement("Карта", line("2026-10-17", -380, "Покупка ПЕКАРНЯ У ДОМА 4410"))
        val r2 = Reconcile.review(after, listOf(second), today)
        assertEquals(FOOD, r2.items[0].categoryId)
        assertEquals("Внести 1 трату", r2.buttonText(emptyMap()))
        assertEquals(1, Reconcile.fromStatements(after, d("2026-10-01"), d("2026-10-31")))
    }

    @Test
    fun refundMergesWithPurchase() {
        val st = statement(
            "Карта",
            line("2026-10-02", -25_000, "Покупка ЭЛЕКТРОНИКА ПЛЮС"),
            line("2026-10-06", 4_401, "Возврат покупки ЭЛЕКТРОНИКА ПЛЮС"),
        )
        val review = Reconcile.review(budget, listOf(st), today)
        assertEquals(ImportGroup.NEW, review.items[0].group)
        assertEquals(rub(20_599), review.items[0].amount)
        assertEquals(rub(4_401), review.items[0].refund)
        assertEquals(ImportGroup.MERGED, review.items[1].group)
    }

    @Test
    fun ownKeysAndWordsAreNotSpends() {
        val st = statement(
            "Карта",
            line("2026-10-04", -1_000, "Перевод между своими счетами"),
            line("2026-10-05", -2_000, "Перевод клиенту по номеру телефона +7 900 ***-33-44 Анна П."),
        )
        val key = Reconcile.merchantKey(st.lines[1].text)
        val review = Reconcile.review(budget, listOf(st), today, ownKeys = setOf(key))
        assertTrue(review.items.all { it.group == ImportGroup.OWN })
    }

    @Test
    fun nameWithAnInitialIsAPerson() {
        val people = listOf("Перевод Сергей К.", "Сергей К.", "Перевод Сергей Петрович К. Сообщение: за пиццу", "Перевод С. Иван")
        val others = listOf("Перевод в банк", "Кафе у дома", "Оплата ЖКУ за дек.", "ИП Иванов И.И.", "PYATEROCHKA 1234", "Комиссия за перевод")
        assertEquals(people, (people + others).filter(Reconcile::isPersonTransfer))
        val st = statement("Карта", *(people + others).map { line("2026-10-04", -1_000, it) }.toTypedArray())
        val review = Reconcile.review(budget, listOf(st), today)
        // Кому и за что перевели, знает только хозяин — о переводе в банк спросим так же, как о переводе человеку.
        assertEquals(people + "Перевод в банк", review.items.filter { it.question == ImportQuestion.PERSON }.map { it.line.text })
        assertEquals(others - "Перевод в банк", review.items.filter { it.group == ImportGroup.NEW }.map { it.line.text })
    }

    @Test
    fun differentPeopleAreRememberedSeparately() {
        fun key(text: String) = Reconcile.merchantKey(text)
        assertEquals(key("Сергей К."), key("Перевод Сергей К."))
        assertEquals(key("Сергей К."), key("Перевод от Сергей К."))
        assertNotEquals(key("Перевод Сергей К."), key("Перевод Сергей П."))
        assertNotEquals(key("Перевод Сергей К."), key("Перевод Сергей В."), "«в» здесь не предлог, а фамилия")
        assertNotEquals(key("Внутренний перевод на договор 5012345678"), key("Внутренний перевод на договор 5098765432"))
        assertEquals(key("PYATEROCHKA 1234"), key("PYATEROCHKA 98765432101"), "у магазина номер ничего не значит")
    }
}
