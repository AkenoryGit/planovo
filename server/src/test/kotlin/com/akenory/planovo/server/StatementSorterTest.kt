package com.akenory.planovo.server

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Куда ложатся строки выписки. Семья вымышленная ([monthWithoutMarks]): учёт с 28 ноября, сегодня 28 декабря, ничего
 * не отмечено. Планы: продукты 6 500 по субботам, транспорт 1 200 по понедельникам, кафе 2 000 по пятницам, прочее
 * 8 000 первого числа, машина 14 000 пятого, коммунальные 9 500 двенадцатого, ипотека 38 000 двадцатого, зарплаты
 * 95 000 десятого и 70 000 двадцать пятого.
 */
class StatementSorterTest {
    private var today = ASSISTANT_TODAY
    private var budget = monthWithoutMarks()
    private var saved: List<RememberedRow> = emptyList()
    private var action = 0L

    private fun row(day: String, rub: Double, text: String, category: Long? = null) = StatementRow(LocalDate.parse(day), Math.round(rub * 100), text, category)

    private fun part(vararg rows: StatementRow, account: String = "Карта Паши", from: String = "2026-12-01", to: String = "2026-12-28") =
        StatementPart(account, LocalDate.parse(from), LocalDate.parse(to), rows.toList())

    private fun sorter(parts: List<StatementPart>, answers: Map<Int, RowAnswer> = emptyMap(), keepRest: Boolean = true) =
        StatementSorter(budget, today, StatementDraft(parts, answers), saved, keepRest)

    private fun sort(vararg parts: StatementPart, answers: Map<Int, RowAnswer> = emptyMap()) = sorter(parts.toList(), answers).sort()

    /** Записать выписку, как это делает сервер: правка, память о строках, забытое. */
    private fun save(vararg parts: StatementPart, answers: Map<Int, RowAnswer> = emptyMap(), keepRest: Boolean = true): SortedStatement {
        val sorter = sorter(parts.toList(), answers, keepRest)
        val sorted = sorter.sort()
        val change = sorter.change(sorted)
        budget = budget.apply(change.change)
        action++
        saved = saved.filter { it.id !in change.forget } + change.remember.mapIndexed { i, r -> r.copy(id = action * 1000 + i, action = action) }
        return sorted
    }

    private fun op(ref: String): Operation = Forecast(budget, today, LocalDate(2027, 2, 28)).operations.single { it.ref == ref }
    private fun oneOff(text: String): OneOff = budget.oneOffs.single { text in it.note }
    private fun rub(text: String) = Money.parse(text)!!

    private fun SortedStatement.fate(n: Int) = rows[n - 1].fate

    // --- План получает сумму по факту ---

    @Test
    fun loanPaymentConfirmsItsPlan() {
        save(part(row("2026-12-05", -14_000.0, "Погашение кредита")))
        assertEquals(OpStatus.FACT, op("r4-2026-12-05").status)
        assertEquals(rub("14000"), op("r4-2026-12-05").amount)
    }

    @Test
    fun billOfAnotherSumChangesThePlanToWhatWasPaid() {
        val sorted = save(part(row("2026-12-14", -10_240.15, "ЖКУ Водоканал", 301)))
        assertEquals(RowFate.PLAN, sorted.fate(1))
        val bill = op("r5-2026-12-12")
        assertEquals(OpStatus.FACT, bill.status)
        assertEquals(rub("10240.15"), bill.amount)
        assertEquals(rub("9500"), bill.plannedAmount, "план помним: видно, сколько вышло сверх него")
        assertEquals(LocalDate(2026, 12, 14), bill.date, "день — когда заплатили")
        assertTrue(budget.oneOffs.isEmpty(), "второй записи о том же платеже нет")
        assertEquals(rub("9500"), op("r5-2027-01-12").amount, "следующие месяцы не меняются")
    }

    @Test
    fun plansWithoutAStatementLineStayPlans() {
        val sorted = save(part(row("2026-12-05", -14_000.0, "Погашение кредита")))
        assertEquals(OpStatus.PLAN, op("r3-2026-12-20").status, "ипотеки в выписке нет — сама она не отметится")
        assertTrue(sorted.missing.any { it.ref == "r3-2026-12-20" }, "про неё спросят человека")
        assertTrue(sorted.missing.any { it.ref == "r5-2026-12-12" })
        assertTrue(sorted.missing.none { it.ref == "r4-2026-12-05" })
        assertTrue(sorted.missing.none { it.date > today })
    }

    @Test
    fun incomeOfAnotherSumConfirmsTheSalary() {
        save(part(row("2026-12-10", 97_312.4, "Заработная плата", 101)))
        assertEquals(OpStatus.FACT, op("r1-2026-12-10").status)
        assertEquals(rub("97312.40"), op("r1-2026-12-10").amount)
    }

    @Test
    fun plannedOneOffGetsTheActualSum() {
        budget = budget.apply(budget.addOneOff(LocalDate(2026, 12, 18), rub("5000"), 501, "Подарок маме", LocalDate(2026, 12, 1)))
        save(part(row("2026-12-17", -5_490.0, "OZON", 501)))
        val gift = budget.oneOffs.single()
        assertEquals(OpStatus.FACT, gift.status)
        assertEquals(rub("5490"), gift.amount)
        assertEquals(rub("5000"), gift.plannedAmount)
        assertEquals("Подарок маме", gift.note, "своё название остаётся")
    }

    // --- Недельный план — бюджет на период ---

    @Test
    fun purchasesOfTheWeekAddUpInItsPlan() {
        val sorted = save(
            part(
                row("2026-12-12", -2_310.5, "PYATEROCHKA 1234", 401), row("2026-12-14", -1_800.0, "MAGNIT", 401),
                row("2026-12-18", -900.0, "PYATEROCHKA 1234", 401), row("2026-12-19", -4_000.0, "LENTA", 401),
            ),
        )
        assertEquals(listOf("r7-2026-12-12", "r7-2026-12-19"), sorted.plans.map { it.operation.ref })
        val week = op("r7-2026-12-12")
        assertEquals(OpStatus.FACT, week.status)
        assertEquals(rub("5010.50"), week.amount)
        assertEquals(rub("6500"), week.plannedAmount)
        assertTrue(week.note.startsWith("Траты: "), week.note)
        assertEquals(rub("4000"), op("r7-2026-12-19").amount)
        assertTrue(budget.oneOffs.isEmpty(), "закончившаяся неделя остатка не оставляет")
    }

    @Test
    fun weekInProgressKeepsItsRestInThePlan() {
        val before = Forecast(budget, today)
        save(part(row("2026-12-26", -2_000.0, "PYATEROCHKA 1234", 401)))
        assertEquals(rub("2000"), op("r7-2026-12-26").amount)
        val rest = oneOff("Остаток плана")
        assertEquals(OpStatus.PLAN, rest.status)
        assertEquals(rub("4500"), rest.amount)
        assertEquals(LocalDate(2027, 1, 1), rest.date, "последний день этой недели")
        val after = Forecast(budget, today)
        assertEquals(before.balanceOn(LocalDate(2027, 1, 2)), after.balanceOn(LocalDate(2027, 1, 2)), "прогноз не стал лучше оттого, что неделю ещё не потратили")

        // Через неделю — следующая выписка: сумма растёт, остаток исчезает.
        today = LocalDate(2027, 1, 4)
        save(part(row("2026-12-30", -1_500.0, "MAGNIT", 401), from = "2026-12-29", to = "2027-01-04"))
        assertEquals(rub("3500"), op("r7-2026-12-26").amount)
        assertTrue(budget.oneOffs.isEmpty(), "неделя кончилась — остаток плана убран")
    }

    @Test
    fun restCanBeDropped() {
        save(part(row("2026-12-26", -2_000.0, "PYATEROCHKA 1234", 401)), keepRest = false)
        assertEquals(rub("2000"), op("r7-2026-12-26").amount)
        assertTrue(budget.oneOffs.isEmpty())
    }

    @Test
    fun overspentWeekIsShownAsItWas() {
        save(part(row("2026-12-19", -9_120.0, "LENTA", 401)))
        assertEquals(rub("9120"), op("r7-2026-12-19").amount)
        assertTrue(budget.oneOffs.isEmpty())
    }

    @Test
    fun weekClosedByHandWithOwnSumIsNotTouched() {
        budget = budget.apply(budget.setStatus(op("r7-2026-12-19"), OpStatus.FACT))
        budget = budget.apply(budget.setAmount(op("r7-2026-12-19"), rub("5200")))
        val sorted = save(part(row("2026-12-20", -1_000.0, "LENTA", 401)))
        assertEquals(RowFate.KNOWN, sorted.fate(1))
        assertEquals(rub("5200"), op("r7-2026-12-19").amount)
    }

    @Test
    fun weekTickedAsPlannedGetsTheRealSumWhenTheStatementCoversIt() {
        budget = budget.apply(budget.setStatus(op("r7-2026-12-19"), OpStatus.FACT))
        save(part(row("2026-12-20", -1_000.0, "LENTA", 401), row("2026-12-24", -3_300.0, "LENTA", 401)))
        assertEquals(rub("4300"), op("r7-2026-12-19").amount)
    }

    // --- Не по плану ---

    @Test
    fun purchaseOutsideThePlanIsNew() {
        val sorted = save(part(row("2026-12-15", -3_490.0, "OZON", 501)))
        assertEquals(RowFate.NEW, sorted.fate(1))
        val purchase = budget.oneOffs.single()
        assertEquals(OpStatus.FACT, purchase.status)
        assertEquals(rub("3490"), purchase.amount)
        assertEquals("Из выписки: OZON", purchase.note)
        assertNull(purchase.plannedAmount)
    }

    @Test
    fun planOfTheSameSumButAnotherCategoryIsOnlyAHint() {
        val sorted = sort(part(row("2026-12-13", -9_500.0, "DNS", 501)))
        assertEquals(RowFate.NEW, sorted.fate(1))
        assertEquals("r5-2026-12-12", sorted.rows[0].hint?.ref)
        assertTrue(sorted.missing.any { it.ref == "r5-2026-12-12" })
    }

    @Test
    fun unclearLinesAreQuestions() {
        val sorted = sort(
            part(
                row("2026-12-13", -1_500.0, "ИП Иванов"), row("2026-12-14", -3_000.0, "Перевод клиенту банка", 501),
                row("2026-12-15", -5_000.0, "Выдача наличных ATM", 501), row("2026-12-16", 4_000.0, "Перевод от Олег И.", 102),
            ),
        )
        assertEquals(List(4) { RowFate.ASK }, sorted.rows.map { it.fate })
        assertTrue(sorter(listOf(part(row("2026-12-13", -1_500.0, "ИП Иванов")))).let { it.change(it.sort()).change.isEmpty }, "без ответа ничего не пишем")
    }

    @Test
    fun answersDecide() {
        val sorted = save(
            part(row("2026-12-13", -1_500.0, "ИП Иванов"), row("2026-12-21", -37_800.0, "Перевод в банк"), row("2026-12-14", -700.0, "Перевод клиенту")),
            answers = mapOf(1 to RowAnswer(category = 501), 2 to RowAnswer(operation = "r3-2026-12-20"), 3 to RowAnswer(skip = true)),
        )
        assertEquals(listOf(RowFate.NEW, RowFate.PLAN, RowFate.SKIP), sorted.rows.map { it.fate })
        assertEquals(rub("37800"), op("r3-2026-12-20").amount)
        assertEquals(1, budget.oneOffs.size)
    }

    @Test
    fun unplannedAnswerKeepsThePlan() {
        save(part(row("2026-12-14", -9_300.0, "Ремонт крана", 301)), answers = mapOf(1 to RowAnswer(category = 301, unplanned = true)))
        assertEquals(OpStatus.PLAN, op("r5-2026-12-12").status)
        assertEquals(rub("9300"), budget.oneOffs.single().amount)
    }

    @Test
    fun wrongAnswersAreRefused() {
        val lines = part(row("2026-12-13", -1_500.0, "ИП Иванов"))
        assertFailsWith<AssistantRefusal> { sort(lines, answers = mapOf(2 to RowAnswer(skip = true))) }
        assertFailsWith<AssistantRefusal> { sort(lines, answers = mapOf(1 to RowAnswer(operation = "r3-2026-12-21"))) }
        assertFailsWith<AssistantRefusal> { sort(lines, answers = mapOf(1 to RowAnswer(operation = "r1-2026-12-10"))) }
        assertFailsWith<AssistantRefusal> { sort(lines, answers = mapOf(1 to RowAnswer(category = 77))) }
    }

    @Test
    fun linesBeforeTheStartAreNotCounted() {
        val sorted = save(part(row("2026-11-28", -900.0, "LENTA", 401), row("2026-11-20", -14_000.0, "Кредит", 9003), from = "2026-11-20"))
        assertEquals(listOf(RowFate.EARLY, RowFate.EARLY), sorted.rows.map { it.fate })
        assertTrue(saved.isEmpty())
    }

    // --- Та же выписка ещё раз ---

    @Test
    fun sameStatementTwiceAddsNothing() {
        val lines = arrayOf(
            row("2026-12-05", -14_000.0, "Погашение кредита"), row("2026-12-12", -2_310.5, "PYATEROCHKA 1234", 401), row("2026-12-15", -3_490.0, "OZON", 501),
            row("2026-12-15", -3_490.0, "OZON", 501), row("2026-12-27", -700.0, "MAGNIT", 401),
        )
        save(part(*lines))
        val first = budget
        assertEquals(2, first.oneOffs.count { it.categoryId == 501L }, "две одинаковые покупки в один день — это две покупки")
        val again = save(part(*lines, account = "Синий банк, Паша"))
        assertTrue(again.rows.all { it.fate == RowFate.KNOWN }, "${again.rows.map { it.fate }}")
        assertEquals(first, budget)
    }

    @Test
    fun nextStatementOverlapsThePreviousOne() {
        save(part(row("2026-12-19", -4_000.0, "LENTA", 401), row("2026-12-20", -500.0, "LENTA", 401), from = "2026-12-14", to = "2026-12-20"))
        assertEquals(rub("4500"), op("r7-2026-12-19").amount)
        assertEquals(rub("2000"), oneOff("Остаток плана").amount)
        val sorted = save(
            part(row("2026-12-20", -500.0, "LENTA", 401), row("2026-12-20", -650.0, "LENTA", 401), row("2026-12-22", -300.0, "LENTA", 401), from = "2026-12-20"),
        )
        assertEquals(listOf(RowFate.KNOWN, RowFate.PLAN, RowFate.PLAN), sorted.rows.map { it.fate })
        assertEquals(rub("5450"), op("r7-2026-12-19").amount, "4 500 из первой и 950 из второй")
        assertTrue(budget.oneOffs.isEmpty())
    }

    @Test
    fun bankMovedTheDayOfTheSamePurchase() {
        save(part(row("2026-12-15", -3_490.0, "OZON", 501), to = "2026-12-16"))
        val sorted = save(part(row("2026-12-16", -3_490.0, "OZON", 501), from = "2026-12-14"))
        assertEquals(RowFate.KNOWN, sorted.fate(1))
        assertEquals(1, budget.oneOffs.size)
    }

    @Test
    fun sameTicketOnTwoCardsIsTwoTickets() {
        save(part(row("2026-12-15", -32.0, "Автобус", 402), row("2026-12-15", -3_490.0, "OZON", 501), row("2026-12-16", -870.0, "Аптека", 501)))
        val sorted = save(part(row("2026-12-15", -32.0, "Автобус", 402), row("2026-12-17", -1_100.0, "Wildberries", 501), account = "Карта Ани"))
        assertEquals(RowFate.PLAN, sorted.fate(1))
        assertEquals(rub("64"), op("r8-2026-12-14").amount)
    }

    @Test
    fun deletedInTheAppIsNotEnteredAgain() {
        save(part(row("2026-12-15", -3_490.0, "OZON", 501)))
        budget = budget.copy(oneOffs = emptyList())
        val sorted = save(part(row("2026-12-15", -3_490.0, "OZON", 501)))
        assertEquals(RowFate.KNOWN, sorted.fate(1))
        assertTrue(budget.oneOffs.isEmpty())
    }

    @Test
    fun returnedToPlanIsSortedAnew() {
        save(part(row("2026-12-14", -10_240.15, "ЖКУ Водоканал", 301)))
        budget = budget.apply(budget.setStatus(op("r5-2026-12-12"), OpStatus.PLAN))
        val sorted = save(part(row("2026-12-14", -10_240.15, "ЖКУ Водоканал", 301)))
        assertEquals(RowFate.PLAN, sorted.fate(1))
        assertEquals(OpStatus.FACT, op("r5-2026-12-12").status)
        assertEquals(rub("10240.15"), op("r5-2026-12-12").amount)
        assertEquals(1, saved.size, "старая память о строке заменена")
    }

    // --- Уже записано ---

    @Test
    fun enteredByHandIsNotDoubled() {
        budget = budget.apply(budget.addOneOff(LocalDate(2026, 12, 15), rub("3490"), 501, "Наушники", today))
        val sorted = save(part(row("2026-12-16", -3_490.0, "OZON", 501)))
        assertEquals(RowFate.KNOWN, sorted.fate(1))
        assertEquals("Наушники", budget.oneOffs.single().note)
    }

    @Test
    fun almostTheSameHandEntryIsAQuestion() {
        budget = budget.apply(budget.addOneOff(LocalDate(2026, 12, 15), rub("3500"), 501, "Наушники", today))
        val sorted = sort(part(row("2026-12-15", -3_490.0, "OZON", 501)))
        assertEquals(RowFate.ASK, sorted.fate(1))
        val ref = sorted.rows[0].hint!!.ref
        save(part(row("2026-12-15", -3_490.0, "OZON", 501)), answers = mapOf(1 to RowAnswer(operation = ref)))
        assertEquals(rub("3490"), budget.oneOffs.single().amount, "сумма — из выписки")
    }

    @Test
    fun saidInTheChatAndThenInTheStatement() {
        val said = StatementPart(MANUAL, LocalDate(2026, 12, 27), LocalDate(2026, 12, 27), listOf(StatementRow(LocalDate(2026, 12, 27), -320_000, "")))
        save(said, answers = mapOf(1 to RowAnswer(category = 401)))
        assertEquals(rub("3200"), op("r7-2026-12-26").amount)
        val sorted = save(part(row("2026-12-28", -3_200.0, "PYATEROCHKA 1234", 401), row("2026-12-26", -800.0, "MAGNIT", 401)))
        assertEquals(listOf(RowFate.KNOWN, RowFate.PLAN), sorted.rows.map { it.fate })
        assertEquals(rub("4000"), op("r7-2026-12-26").amount)
        assertEquals(rub("2500"), oneOff("Остаток плана").amount)
    }

    // --- Возвраты и свои счета ---

    @Test
    fun refundReducesThePurchase() {
        val sorted = save(part(row("2026-12-15", -3_490.0, "OZON", 501), row("2026-12-18", 1_490.0, "OZON", 501)))
        assertEquals(listOf(RowFate.NEW, RowFate.REFUND), sorted.rows.map { it.fate })
        assertEquals(rub("2000"), budget.oneOffs.single().amount)
    }

    @Test
    fun answerAboutAPurchaseKeepsItsRefund() {
        val rows = part(row("2026-12-13", -25_000.0, "DNS"), row("2026-12-16", 4_401.0, "Возврат DNS"))
        val asked = sort(rows)
        assertEquals(listOf(RowFate.ASK, RowFate.REFUND), asked.rows.map { it.fate })
        assertEquals(rub("20599"), asked.rows[0].amount)
        assertEquals(listOf(RowFate.SKIP, RowFate.SKIP), sort(rows, answers = mapOf(1 to RowAnswer(skip = true))).rows.map { it.fate })
        assertEquals(rub("20599"), sort(rows, answers = mapOf(1 to RowAnswer(operation = "r5-2026-12-12"))).plans.single().total)

        val saved = save(rows, answers = mapOf(1 to RowAnswer(category = 501)))
        assertEquals(listOf(RowFate.NEW, RowFate.REFUND), saved.rows.map { it.fate })
        assertEquals(rub("20599"), budget.oneOffs.single().amount)
        assertEquals(listOf(RowFate.KNOWN, RowFate.KNOWN), sort(rows).rows.map { it.fate }, "та же выписка второй раз ничего не добавит")
    }

    @Test
    fun answerAboutAFullyReturnedPurchaseAddsNothing() {
        val rows = part(row("2026-12-13", -3_000.0, "DNS"), row("2026-12-16", 3_000.0, "Возврат DNS"))
        assertEquals(List(2) { RowFate.REFUND }, save(rows, answers = mapOf(1 to RowAnswer(category = 501))).rows.map { it.fate })
        assertTrue(budget.oneOffs.isEmpty())
    }

    @Test
    fun refundInsideTheWeekReducesTheWeek() {
        save(part(row("2026-12-19", -4_000.0, "LENTA", 401), row("2026-12-21", 600.0, "Возврат LENTA", 401)))
        assertEquals(rub("3400"), op("r7-2026-12-19").amount)
    }

    @Test
    fun refundFromTheNextStatementReducesTheSameWeek() {
        save(part(row("2026-12-19", -4_000.0, "LENTA", 401), to = "2026-12-20"))
        val refund = part(row("2026-12-22", 600.0, "Возврат товара", 401), from = "2026-12-21")
        assertEquals(RowFate.ASK, sort(refund).fate(1), "деньги пришли — что это, скажет человек")
        save(refund, answers = mapOf(1 to RowAnswer(category = 401)))
        assertEquals(rub("3400"), op("r7-2026-12-19").amount)
    }

    @Test
    fun refundForAnOlderPurchase() {
        save(part(row("2026-12-15", -3_490.0, "OZON", 501), to = "2026-12-16"))
        val ref = "o${budget.oneOffs.single().id}"
        val refund = part(row("2026-12-20", 1_000.0, "Возврат OZON", 501), from = "2026-12-17")
        assertEquals(RowFate.ASK, sort(refund).fate(1))
        save(refund, answers = mapOf(1 to RowAnswer(operation = ref)))
        assertEquals(rub("2490"), budget.oneOffs.single().amount)
    }

    @Test
    fun transferBetweenOwnCardsIsNotSpending() {
        val sorted = save(
            part(row("2026-12-11", -20_000.0, "Перевод на карту")),
            part(row("2026-12-11", 20_000.0, "Пополнение"), row("2026-12-12", -1_200.0, "OZON", 501), account = "Карта Ани"),
        )
        assertEquals(listOf(RowFate.OWN, RowFate.OWN, RowFate.NEW), sorted.rows.map { it.fate })
        assertEquals(1, budget.oneOffs.size)
    }

    @Test
    fun mortgagePaidThroughAnotherOwnCard() {
        val sorted = save(
            part(row("2026-12-19", -38_000.0, "Перевод на карту")),
            part(row("2026-12-19", 38_000.0, "Пополнение"), row("2026-12-20", -38_000.0, "Платеж по ипотеке", 9002), account = "Счёт для ипотеки"),
        )
        assertEquals(listOf(RowFate.OWN, RowFate.OWN, RowFate.PLAN), sorted.rows.map { it.fate })
        assertEquals(OpStatus.FACT, op("r3-2026-12-20").status)
        assertEquals(LocalDate(2026, 12, 20), op("r3-2026-12-20").date)
    }

    // --- Память о местах ---

    @Test
    fun categoryIsRememberedFromThePreviousStatement() {
        save(part(row("2026-12-03", -1_500.0, "ИП Иванов"), to = "2026-12-04"), answers = mapOf(1 to RowAnswer(category = 501)))
        val sorted = save(part(row("2026-12-13", -1_800.0, "ИП Иванов"), from = "2026-12-05"))
        assertEquals(RowFate.NEW, sorted.fate(1))
        assertEquals(501, sorted.rows[0].category)
        assertTrue(sorted.rows[0].learned)
    }

    @Test
    fun skippedTransferIsNotAskedAgain() {
        save(part(row("2026-12-03", -5_000.0, "Перевод клиенту Анна П."), to = "2026-12-04"), answers = mapOf(1 to RowAnswer(skip = true)))
        val sorted = sort(part(row("2026-12-13", -7_000.0, "Перевод клиенту Анна П."), from = "2026-12-05"))
        assertEquals(RowFate.OWN, sorted.fate(1))
    }

    @Test
    fun transferIsAlwaysAskedWhateverTheAssistantThinks() {
        val texts = listOf("Перевод Сергей К.", "Сергей К.", "Внутренний перевод на договор 5012345678", "PEREVOD P2P", "Комиссия за перевод")
        val sorted = sort(part(*texts.map { row("2026-12-13", -3_000.0, it, 501) }.toTypedArray()))
        assertEquals(List(4) { RowFate.ASK } + RowFate.NEW, sorted.rows.map { it.fate })
        assertTrue(sorted.of(RowFate.ASK).all { "перевод" in it.why.lowercase() && it.category == 501L }, "статья помощника остаётся подсказкой")
        // Столько же стоит план другой статьи — это подсказка к вопросу, а не ответ.
        val sameSum = sort(part(row("2026-12-13", -9_500.0, "Сергей К.", 501))).rows[0]
        assertEquals(RowFate.ASK, sameSum.fate)
        assertEquals("r5-2026-12-12", sameSum.hint?.ref)
    }

    @Test
    fun answerAboutOnePersonIsNotForAnother() {
        save(part(row("2026-12-03", -3_000.0, "Перевод Сергей К."), to = "2026-12-04"), answers = mapOf(1 to RowAnswer(category = 501)))
        val sorted = sort(part(row("2026-12-13", -2_000.0, "Перевод Сергей К."), row("2026-12-14", -2_000.0, "Перевод Сергей В.", 501), from = "2026-12-05"))
        assertEquals(listOf(RowFate.NEW, RowFate.ASK), sorted.rows.map { it.fate })
    }

    @Test
    fun returnedMoneyDoesNotHideALaterTransfer() {
        save(part(row("2026-12-03", 1_000.0, "Олег И."), to = "2026-12-04"), answers = mapOf(1 to RowAnswer(skip = true)))
        val sorted = sort(part(row("2026-12-12", 1_500.0, "Олег И."), row("2026-12-13", -10_000.0, "Олег И.", 501), from = "2026-12-05"))
        assertEquals(RowFate.OWN, sorted.fate(1))
        assertEquals(RowFate.ASK, sorted.fate(2), "10 000 — трата, о которой ещё не говорили")
        // Перевод между своими банк назвал сам: здесь направление не важно.
        save(part(row("2026-12-05", 5_000.0, "Перевод между своими счетами"), from = "2026-12-05", to = "2026-12-06"))
        assertEquals(RowFate.OWN, sort(part(row("2026-12-15", -7_000.0, "Перевод между своими счетами"), from = "2026-12-07")).fate(1))
    }

    @Test
    fun whatWasShownIsWhatIsSaved() {
        val parts = listOf(part(row("2026-12-26", -2_000.0, "PYATEROCHKA 1234", 401), row("2026-12-14", -10_240.15, "ЖКУ", 301)))
        val shown = sorter(parts).sort().print
        assertEquals(shown, sorter(parts).sort().print)
        budget = budget.apply(budget.setStatus(op("r5-2026-12-12"), OpStatus.SKIPPED))
        assertTrue(shown != sorter(parts).sort().print, "бюджет изменился — разбор уже не тот")
    }
}
