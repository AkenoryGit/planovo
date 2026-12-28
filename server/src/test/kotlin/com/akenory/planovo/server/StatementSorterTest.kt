package com.akenory.planovo.server

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setNote
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportReview
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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

    private fun sorter(parts: List<StatementPart>, answers: Map<Int, RowAnswer> = emptyMap(), keepRest: Boolean? = null) =
        StatementSorter(budget, today, StatementDraft(parts, answers), saved, keepRest)

    private fun sort(vararg parts: StatementPart, answers: Map<Int, RowAnswer> = emptyMap()) = sorter(parts.toList(), answers).sort()

    /** Записать выписку, как это делает сервер: правка, память о строках, забытое. */
    private fun save(vararg parts: StatementPart, answers: Map<Int, RowAnswer> = emptyMap(), keepRest: Boolean? = null): SortedStatement {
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

    /** Сколько ушло за период бюджета: покупки и сама отметка. */
    private fun spent(ref: String): Money = op(ref).let { it.envelope!!.spent + if (it.status == OpStatus.FACT) it.amount else Money.ZERO }

    /** Расходы статьи по прогнозу — то, что вычтется из остатка. */
    private fun food(from: String, to: String): Money =
        Money(-Forecast(budget, today).operations.filter { it.categoryId == 401L && it.date in LocalDate.parse(from)..LocalDate.parse(to) }.sumOf { it.effect.kopecks })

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
        assertEquals("Подарок маме; Из выписки: OZON", gift.note, "своё название остаётся")
    }

    // --- Недельный план — бюджет на период ---

    @Test
    fun purchasesAreTakenFromTheBudgetOfTheirWeek() {
        val sorted = save(
            part(
                row("2026-12-12", -2_310.5, "PYATEROCHKA 1234", 401), row("2026-12-14", -1_800.0, "MAGNIT", 401),
                row("2026-12-18", -900.0, "PYATEROCHKA 1234", 401), row("2026-12-19", -4_000.0, "LENTA", 401),
            ),
        )
        assertTrue(sorted.plans.isEmpty() && sorted.unplanned.isEmpty())
        assertEquals(listOf("r7-2026-12-12", "r7-2026-12-19"), sorted.budgets.map { it.operation.ref })
        assertEquals(listOf(rub("5010.50"), rub("4000")), sorted.budgets.map { it.spent })
        assertTrue(sorted.budgets.all { it.planned == rub("6500") && it.closes && it.left == Money.ZERO })
        assertEquals(4, budget.oneOffs.size, "каждая покупка записана сама — потом видно, где и сколько")
        assertEquals(rub("5010.50"), spent("r7-2026-12-12"))
        assertEquals(rub("9010.50"), food("2026-12-12", "2026-12-25"), "ни дважды, ни сверх: ровно то, что ушло")
        assertFalse(op("r7-2026-12-12").needsCheck, "закончившаяся неделя больше ни о чём не спрашивает")
        assertTrue(sorted.missing.none { it.ref in listOf("r7-2026-12-12", "r7-2026-12-19") })
    }

    @Test
    fun weekInProgressKeepsItsRestInThePlan() {
        val before = Forecast(budget, today)
        val sorted = save(part(row("2026-12-26", -2_000.0, "PYATEROCHKA 1234", 401)))
        assertEquals(rub("2000") to rub("4500"), sorted.budgets.single().let { it.spent to it.left })
        assertEquals(OpStatus.PLAN to rub("4500"), op("r7-2026-12-26").let { it.status to it.amount })
        assertEquals(1, budget.oneOffs.size, "отдельной записи «остаток» нет: он считается сам")
        val after = Forecast(budget, today)
        assertEquals(before.balanceOn(LocalDate(2027, 1, 2)), after.balanceOn(LocalDate(2027, 1, 2)), "прогноз не стал лучше оттого, что неделю ещё не потратили")

        // Через неделю — следующая выписка: потраченное растёт, остаток закрывается, хотя начало недели — в прошлой выписке.
        today = LocalDate(2027, 1, 4)
        val next = save(part(row("2026-12-30", -1_500.0, "MAGNIT", 401), from = "2026-12-29", to = "2027-01-04"))
        assertEquals(rub("3500") to true, next.budgets.single().let { it.spent to it.closes })
        assertEquals(rub("3500"), spent("r7-2026-12-26"))
        assertEquals(OpStatus.FACT to Money.ZERO, op("r7-2026-12-26").let { it.status to it.amount })
    }

    @Test
    fun restIsClosedOrKeptAsThePersonSays() {
        val now = part(row("2026-12-26", -2_000.0, "PYATEROCHKA 1234", 401))
        val past = part(row("2026-12-12", -2_000.0, "PYATEROCHKA 1234", 401))
        val clean = budget
        save(now, keepRest = false)
        assertEquals(OpStatus.FACT to Money.ZERO, op("r7-2026-12-26").let { it.status to it.amount }, "больше тратить не будут")
        assertEquals(rub("2000"), spent("r7-2026-12-26"))
        budget = clean
        saved = emptyList()
        save(past, keepRest = true)
        assertEquals(OpStatus.PLAN to rub("4500"), op("r7-2026-12-12").let { it.status to it.amount }, "остальное платили наличными — спросят потом")
    }

    @Test
    fun overspentWeekIsShownAsItWas() {
        save(part(row("2026-12-19", -9_120.0, "LENTA", 401)))
        assertEquals(rub("9120"), spent("r7-2026-12-19"))
        assertEquals(rub("9120"), food("2026-12-19", "2026-12-25"))
        assertFalse(op("r7-2026-12-19").needsCheck)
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
        val clean = budget
        save(part(row("2026-12-20", -1_000.0, "LENTA", 401), row("2026-12-24", -3_300.0, "LENTA", 401)))
        assertEquals(rub("4300"), food("2026-12-19", "2026-12-25"))
        assertEquals(rub("4300"), spent("r7-2026-12-19"))

        // Видна только половина недели: остальное остаётся, как отметили.
        budget = clean
        saved = emptyList()
        val half = save(part(row("2026-12-24", -3_300.0, "LENTA", 401), from = "2026-12-22"))
        assertTrue(half.budgets.single().gap)
        assertEquals(rub("6500"), half.budgets.single().spent)
        assertEquals(rub("6500"), food("2026-12-19", "2026-12-25"))
    }

    @Test
    fun approximateSumGivesWayToTheStatement() {
        budget = budget.apply(budget.setStatus(op("r7-2026-12-19"), OpStatus.FACT))
        budget = budget.apply(budget.setAmount(op("r7-2026-12-19"), rub("5000")))
        budget = budget.apply(budget.setNote(op("r7-2026-12-19"), "примерно"))
        save(part(row("2026-12-20", -1_000.0, "LENTA", 401), row("2026-12-24", -4_870.0, "LENTA", 401)))
        assertEquals(rub("5870"), food("2026-12-19", "2026-12-25"), "по памяти было 5 000 — выписка знает точнее")
    }

    @Test
    fun secondCardAddsToAWeekThatIsAlreadyClosed() {
        save(part(row("2026-12-14", -1_800.0, "MAGNIT", 401)))
        assertEquals(OpStatus.FACT to Money.ZERO, op("r7-2026-12-12").let { it.status to it.amount })
        val sorted = save(part(row("2026-12-15", -700.0, "LENTA", 401), account = "Карта Ани"))
        assertEquals(rub("2500") to rub("6500"), sorted.budgets.single().let { it.spent to it.planned })
        assertTrue(sorted.unplanned.isEmpty(), "это покупка той же недели, а не трата не по плану")
        assertEquals(rub("2500"), food("2026-12-12", "2026-12-18"))
    }

    /** Сервер 0.7.0 складывал покупки в сумму самой отметки, а остаток недели записывал отдельным планом. */
    @Test
    fun weekWrittenByThePreviousServerIsContinued() {
        val week = op("r7-2026-12-26")
        budget = budget.apply(budget.setStatus(week, OpStatus.FACT))
        budget = budget.apply(budget.setAmount(week, rub("2000")))
        budget = budget.apply(budget.addOneOff(LocalDate(2027, 1, 1), rub("4500"), 401, "Остаток плана 26.12", today))
        budget = budget.copy(oneOffs = budget.oneOffs.map { it.copy(plannedAmount = null) })
        saved = listOf(RememberedRow("Карта Паши", LocalDate(2026, 12, 26), -200_000, "PYATEROCHKA 1234", 401, "r7-2026-12-26", id = 1, action = 1))
        val sorted = save(part(row("2026-12-26", -2_000.0, "PYATEROCHKA 1234", 401), row("2026-12-28", -800.0, "MAGNIT", 401)))
        assertEquals(listOf(RowFate.KNOWN, RowFate.NEW), sorted.rows.map { it.fate })
        assertEquals(rub("2800") to rub("3700"), sorted.budgets.single().let { it.spent to it.left })
        assertEquals(rub("3700"), oneOff("Остаток плана").amount, "остаток уменьшился на новую покупку")
        assertEquals(rub("2800"), spent("r7-2026-12-26"))

        today = LocalDate(2027, 1, 4)
        save(part(row("2026-12-30", -1_500.0, "LENTA", 401), from = "2026-12-29", to = "2027-01-04"))
        assertTrue(budget.oneOffs.none { "Остаток плана" in it.note }, "неделя кончилась — остатка больше нет")
        assertEquals(rub("4300"), spent("r7-2026-12-26"))
        assertEquals(rub("4300"), food("2026-12-26", "2027-01-01"))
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
    fun anotherPurchaseKeepsThePlan() {
        val leak = part(row("2026-12-14", -9_300.0, "Ремонт крана", 301))
        assertEquals(RowFate.PLAN, sort(leak).fate(1), "похоже на квартплату")
        save(leak, answers = mapOf(1 to RowAnswer(category = 301, another = true)))
        assertEquals(OpStatus.PLAN, op("r5-2026-12-12").status)
        assertEquals(rub("9300"), budget.oneOffs.single().amount)
        assertEquals(rub("6500"), op("r7-2026-12-26").amount)
    }

    @Test
    fun purchaseBesideTheBudgetLeavesItWhole() {
        val sorted = save(part(row("2026-12-26", -7_000.0, "METRO", 401)), answers = mapOf(1 to RowAnswer(category = 401, unplanned = true)))
        assertTrue(sorted.budgets.isEmpty() && sorted.rows[0].apart)
        assertEquals(OpStatus.PLAN to rub("6500"), op("r7-2026-12-26").let { it.status to it.amount })
        assertEquals(rub("7000"), budget.oneOffs.single().plannedAmount, "своя сумма — значит, из бюджета не берётся")
    }

    @Test
    fun forgottenPurchaseIsASeparateLine() {
        val rows = part(row("2026-12-13", -1_500.0, "ИП Иванов"), row("2026-12-14", -900.0, "ИП Петров"), to = "2026-12-15")
        val sorted = save(rows, answers = mapOf(1 to RowAnswer(forgot = true), 2 to RowAnswer(forgot = true)))
        assertEquals(listOf(RowFate.NEW, RowFate.NEW), sorted.rows.map { it.fate })
        val name = budget.categories.single { it.name == "Не помню, на что" }
        assertEquals(listOf(name.id, name.id), budget.oneOffs.map { it.categoryId }, "деньги ушли — итог месяца верен")
        val next = sort(part(row("2026-12-18", -1_500.0, "ИП Иванов"), from = "2026-12-16"))
        assertEquals(RowFate.ASK, next.fate(1), "«не помню» — не ответ на будущее")
        assertTrue(sort(rows).rows.all { it.fate == RowFate.KNOWN }, "та же выписка о них больше не спросит")
        assertFailsWith<AssistantRefusal> { sort(part(row("2026-12-16", 4_000.0, "Перевод от Олег И.")), answers = mapOf(1 to RowAnswer(forgot = true))) }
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
        assertEquals(OpStatus.PLAN to rub("2000"), op("r7-2026-12-19").let { it.status to it.amount })
        val sorted = save(
            part(row("2026-12-20", -500.0, "LENTA", 401), row("2026-12-20", -650.0, "LENTA", 401), row("2026-12-22", -300.0, "LENTA", 401), from = "2026-12-20"),
        )
        assertEquals(listOf(RowFate.KNOWN, RowFate.NEW, RowFate.NEW), sorted.rows.map { it.fate })
        assertEquals(rub("5450"), spent("r7-2026-12-19"), "4 500 из первой и 950 из второй")
        assertEquals(rub("5450"), food("2026-12-19", "2026-12-25"))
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
        assertEquals(RowFate.NEW, sorted.fate(1), "у каждой карты свой билет — спрашивать не о чем")
        assertEquals(rub("64"), spent("r8-2026-12-14"))
    }

    // --- Один счёт прислали дважды в одном разборе ---

    @Test
    fun oneAccountUnderTwoNamesIsCountedOnce() {
        val month = part(
            row("2026-12-12", -2_310.5, "Оплата товаров и услуг PYATEROCHKA 1234 MOSCOW RUS", 401), row("2026-12-14", -1_800.0, "MAGNIT", 401),
            row("2026-12-15", -3_490.0, "OZON", 501), row("2026-12-18", -900.0, "PYATEROCHKA 1234", 401),
        )
        val week = part(
            row("2026-12-12", -2_310.5, "PYATEROCHKA 1234", 401), row("2026-12-14", -1_800.0, "MAGNIT", 401), row("2026-12-15", -3_490.0, "OZON", 501),
            account = "Синий банк *1234", from = "2026-12-12", to = "2026-12-15",
        )
        val sorted = save(month, week)
        assertEquals(listOf(5 to 1, 6 to 2, 7 to 3), sorted.of(RowFate.REPEAT).map { it.n to it.pair })
        assertEquals(4, budget.oneOffs.size)
        assertEquals(rub("5010.50"), spent("r7-2026-12-12"))
        assertEquals(4, saved.size, "помним операцию один раз")
        // Повтор — не решение «не учитывать»: следующая покупка там же записывается как обычно.
        val next = save(part(row("2026-12-22", -450.0, "PYATEROCHKA 1234"), from = "2026-12-19", to = "2026-12-22"))
        assertEquals(RowFate.NEW, next.fate(1))
        // И второй раз та же выписка — под любым из названий — ничего не добавляет.
        val again = save(week)
        assertTrue(again.rows.all { it.fate == RowFate.KNOWN })
        assertEquals(5, budget.oneOffs.size)
    }

    @Test
    fun monthAndItsWeekOfOneAccountAreCountedOnce() {
        val sorted = save(
            part(row("2026-12-12", -2_310.5, "PYATEROCHKA 1234", 401), row("2026-12-14", -1_800.0, "MAGNIT", 401), row("2026-12-18", -900.0, "MAGNIT", 401)),
            part(row("2026-12-14", -1_800.0, "MAGNIT", 401), row("2026-12-18", -900.0, "MAGNIT", 401), row("2026-12-19", -4_000.0, "LENTA", 401), from = "2026-12-14", to = "2026-12-20"),
        )
        assertEquals(listOf(4, 5), sorted.of(RowFate.REPEAT).map { it.n })
        assertEquals(4, budget.oneOffs.size)
    }

    @Test
    fun partsOfALongStatementKeepEqualTickets() {
        // Помощник разрезал выписку посреди дня: утренний билет — в первой части, вечерний — во второй.
        val sorted = save(
            part(row("2026-12-14", -870.0, "Аптека", 501), row("2026-12-15", -32.0, "Автобус", 402)),
            part(row("2026-12-15", -32.0, "Автобус", 402), row("2026-12-16", -1_100.0, "Wildberries", 501)),
        )
        assertTrue(sorted.of(RowFate.REPEAT).isEmpty())
        assertEquals(rub("64"), spent("r8-2026-12-14"))
    }

    @Test
    fun repeatedRowCanBeAnotherPurchase() {
        val parts = arrayOf(part(row("2026-12-15", -3_490.0, "OZON", 501)), part(row("2026-12-15", -3_490.0, "OZON", 501), account = "Карта Ани"))
        assertEquals(RowFate.REPEAT, sort(*parts).fate(2))
        // Ответ о повторе не нужен: операцию считаем по первой строке. А «это разные покупки» — внесёт обе.
        assertEquals(RowFate.REPEAT, sort(*parts, answers = mapOf(2 to RowAnswer(category = 501))).fate(2))
        assertEquals(listOf(RowFate.NEW, RowFate.NEW), sort(*parts, answers = mapOf(2 to RowAnswer(category = 501, another = true))).rows.map { it.fate })
    }

    @Test
    fun questionIsAskedOnceForARepeatedRow() {
        val parts = arrayOf(part(row("2026-12-15", -3_490.0, "IP IVANOV")), part(row("2026-12-15", -3_490.0, "IP IVANOV"), account = "Синий банк"))
        assertEquals(listOf(RowFate.ASK, RowFate.REPEAT), save(*parts).rows.map { it.fate })
        assertTrue(saved.isEmpty(), "пока не ответили, ничего не запоминаем")
        save(*parts, answers = mapOf(1 to RowAnswer(category = 501)))
        assertEquals(1, budget.oneOffs.size)
    }

    @Test
    fun monthWithoutAStatementIsNotClosed() {
        // Выписки за начало декабря и за конец, а недели 12–18-го в них нет.
        budget = budget.apply(budget.addOneOff(LocalDate(2026, 12, 14), rub("1000"), 401, "", today).let { c -> c.copy(oneOffs = c.oneOffs.mapValues { (_, o) -> o!!.copy(status = OpStatus.FACT) }) })
        val sorted = sort(
            part(row("2026-12-05", -700.0, "MAGNIT", 401), row("2026-12-09", -300.0, "MAGNIT", 401), to = "2026-12-11"),
            part(row("2026-12-19", -800.0, "MAGNIT", 401), row("2026-12-26", -200.0, "MAGNIT", 401), from = "2026-12-19"),
        )
        assertEquals(listOf("r7-2026-12-05" to true, "r7-2026-12-19" to true, "r7-2026-12-26" to false), sorted.budgets.map { it.operation.ref to it.closes })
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

    // --- Одна выписка в приложении и в чате ---

    /** Платёж, зарплата, продукты, две одинаковые покупки в один день, перевод человеку; статья — что ответил бы человек. */
    private val month = arrayOf(
        row("2026-12-05", -14_000.0, "Погашение кредита"), row("2026-12-10", 95_000.0, "Зарплата"),
        row("2026-12-12", -2_310.5, "PYATEROCHKA 1234", 401), row("2026-12-14", -700.0, "MAGNIT", 401),
        row("2026-12-15", -3_490.0, "OZON", 501), row("2026-12-15", -3_490.0, "OZON", 501),
        row("2026-12-18", -1_500.0, "Перевод Сергей К.", 501), row("2026-12-27", -640.0, "LENTA", 401),
    )

    private fun inTheApp(vararg rows: StatementRow): ImportReview =
        Reconcile.review(budget, listOf(Statement("Карта", rows.map { StatementLine(it.day, it.amount, it.text) }, Money.ZERO, Money.ZERO, checked = true)), today)

    /** Загрузить в приложении: на вопросы — те же ответы, что в чате. */
    private fun saveInTheApp(vararg rows: StatementRow): ImportReview {
        val review = inTheApp(*rows)
        val answers = review.items.mapNotNull { item -> rows[item.id].guess?.let { item.id to ImportAnswer.Spend(it) } }.toMap()
        assertTrue(review.unanswered(answers).isEmpty(), "${review.unanswered(answers)}")
        budget = budget.apply(Reconcile.change(budget, review, answers))
        return review
    }

    /** Программа читает PDF по-своему: названия — по-русски. */
    private fun retold(rows: Array<StatementRow>) = rows.map { r ->
        r.copy(text = r.text.replace("PYATEROCHKA 1234", "Пятёрочка").replace("MAGNIT", "Магнит").replace("LENTA", "Лента"))
    }.toTypedArray()

    @Test
    fun loadedInTheAppAndThenInTheChat() {
        saveInTheApp(*month)
        val first = budget
        assertEquals(6, first.oneOffs.size)
        for (rows in listOf(month, retold(month))) {
            val sorted = sort(part(*rows))
            assertEquals(List(rows.size) { RowFate.KNOWN }, sorted.rows.map { it.fate }, "${sorted.rows.map { it.row.text to it.fate }}")
        }
        save(part(*retold(month)))
        assertEquals(first, budget)
        // Следующая выписка чата продолжает: новое — только новое.
        val next = save(part(*month, row("2026-12-28", -910.0, "MAGNIT", 401)))
        assertEquals(1, next.of(RowFate.NEW).size)
        assertEquals(7, budget.oneOffs.size)
    }

    @Test
    fun loadedInTheChatAndThenInTheApp() {
        val answers = mapOf(7 to RowAnswer(category = 501))
        save(part(*month), answers = answers)
        val first = budget
        assertEquals(6, first.oneOffs.size)
        for (rows in listOf(month, retold(month))) {
            val review = inTheApp(*rows)
            assertTrue(review.unanswered(emptyMap()).isEmpty(), "${review.unanswered(emptyMap()).map { it.question to it.items.first().line.text }}")
            assertEquals(first, budget.apply(Reconcile.change(budget, review, emptyMap())))
        }
        // На телефоне загрузили день позже: внесётся он один.
        saveInTheApp(*month, row("2026-12-28", -910.0, "MAGNIT", 401))
        assertEquals(7, budget.oneOffs.size)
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
        assertEquals(rub("3200"), spent("r7-2026-12-26"))
        assertEquals("", budget.oneOffs.single().note, "это слова человека, а не выписка")
        val sorted = save(part(row("2026-12-28", -3_200.0, "PYATEROCHKA 1234", 401), row("2026-12-26", -800.0, "MAGNIT", 401)))
        assertEquals(listOf(RowFate.KNOWN, RowFate.NEW), sorted.rows.map { it.fate })
        assertEquals(rub("4000"), spent("r7-2026-12-26"))
        assertEquals(rub("2500"), op("r7-2026-12-26").amount)
    }

    @Test
    fun roundSumFromTheChatGetsTheBankOne() {
        val said = StatementPart(MANUAL, LocalDate(2026, 12, 27), LocalDate(2026, 12, 27), listOf(StatementRow(LocalDate(2026, 12, 27), -320_000, "продукты")))
        save(said, answers = mapOf(1 to RowAnswer(category = 401)))
        val rows = part(row("2026-12-27", -3_187.4, "PYATEROCHKA 1234", 401))
        val asked = sort(rows).rows[0]
        assertEquals(RowFate.ASK, asked.fate, "3 200 и 3 187,40 — та же покупка или ещё одна?")
        save(rows, answers = mapOf(1 to RowAnswer(operation = asked.hint!!.ref)))
        assertEquals(rub("3187.40"), budget.oneOffs.single().amount)
        assertEquals(1, saved.size, "о словах из чата больше не помним: теперь это строка банка")
        assertEquals(RowFate.KNOWN, sort(rows).fate(1))
    }

    @Test
    fun weekMarkedInTheAppAndASpendingFromTheChat() {
        budget = budget.apply(budget.setStatus(op("r7-2026-12-19"), OpStatus.FACT))
        val said = StatementPart(MANUAL, LocalDate(2026, 12, 20), LocalDate(2026, 12, 20), listOf(StatementRow(LocalDate(2026, 12, 20), -90_000, "")))
        assertEquals(RowFate.KNOWN, sort(said, answers = mapOf(1 to RowAnswer(category = 401))).fate(1), "входит в отмеченное или сверх — спросим")
        val sorted = save(said, answers = mapOf(1 to RowAnswer(category = 401, another = true)))
        assertTrue(sorted.budgets.isEmpty())
        assertEquals(rub("6500"), op("r7-2026-12-19").amount, "отметка не меняется")
        assertEquals(rub("7400"), food("2026-12-19", "2026-12-25"))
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
        assertEquals(rub("3400"), spent("r7-2026-12-19"))
    }

    @Test
    fun refundUnderAnotherNameFindsItsPurchase() {
        val rows = part(row("2026-12-15", -3_490.0, "OZON", 501), row("2026-12-18", 1_490.0, "Возврат по операции 15.12", 501))
        assertEquals(listOf(RowFate.NEW, RowFate.ASK), sort(rows).rows.map { it.fate }, "деньги пришли — что это, скажет человек")
        val sorted = save(rows, answers = mapOf(2 to RowAnswer(category = 501)))
        assertEquals(listOf(RowFate.NEW, RowFate.REFUND), sorted.rows.map { it.fate })
        assertEquals(1, sorted.rows[1].pair)
        assertEquals(rub("2000"), budget.oneOffs.single().amount)
        assertTrue(sort(rows).rows.all { it.fate == RowFate.KNOWN })
    }

    @Test
    fun refundFromTheNextStatementReducesTheSameWeek() {
        save(part(row("2026-12-19", -4_000.0, "LENTA", 401), to = "2026-12-20"))
        val refund = part(row("2026-12-22", 600.0, "Возврат товара", 401), from = "2026-12-21")
        assertEquals(RowFate.ASK, sort(refund).fate(1), "деньги пришли — что это, скажет человек")
        save(refund, answers = mapOf(1 to RowAnswer(category = 401)))
        assertEquals(rub("3400"), spent("r7-2026-12-19"))
        assertEquals(RowFate.KNOWN, sort(refund).fate(1))
    }

    @Test
    fun refundForAnOlderPurchase() {
        save(part(row("2026-12-15", -3_490.0, "OZON", 501), to = "2026-12-16"))
        val ref = "o${budget.oneOffs.single().id}"
        val known = part(row("2026-12-20", 1_000.0, "Возврат OZON", 501), from = "2026-12-17")
        assertEquals(RowFate.PLAN to ref, sort(known).rows[0].let { it.fate to it.operation?.ref }, "место знакомое — покупку находим сами")
        save(known)
        assertEquals(rub("2490"), budget.oneOffs.single().amount)
        val other = part(row("2026-12-23", 90.0, "Зачисление", 501), from = "2026-12-21")
        assertEquals(RowFate.ASK, sort(other).fate(1))
        save(other, answers = mapOf(1 to RowAnswer(operation = ref)))
        assertEquals(rub("2400"), budget.oneOffs.single().amount)
    }

    @Test
    fun refundWithoutAPurchaseStaysAQuestion() {
        val rows = part(row("2026-12-20", 1_000.0, "Возврат DNS", 501))
        val sorted = sort(rows, answers = mapOf(1 to RowAnswer(category = 501)))
        assertEquals(RowFate.ASK, sorted.fate(1), "покупки на такую сумму нет — спросим, за что вернули")
        assertTrue("За какую покупку" in sorted.rows[0].why)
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
