package com.akenory.planovo.core

import com.akenory.planovo.core.calc.CardSum
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.PlanMatchKind
import com.akenory.planovo.core.calc.dailyAllowance
import com.akenory.planovo.core.calc.dayOperations
import com.akenory.planovo.core.calc.editedAmount
import com.akenory.planovo.core.calc.frequentCategories
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.calc.isUsedUp
import com.akenory.planovo.core.calc.lastCards
import com.akenory.planovo.core.calc.lastCheck
import com.akenory.planovo.core.calc.monthResults
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.calc.nextPayments
import com.akenory.planovo.core.calc.onCards
import com.akenory.planovo.core.calc.pause
import com.akenory.planovo.core.calc.planMatch
import com.akenory.planovo.core.calc.unchecked
import com.akenory.planovo.core.calc.uncheckedReminder
import com.akenory.planovo.core.calc.unverified
import com.akenory.planovo.core.calc.waiting
import com.akenory.planovo.core.calc.weekReviewReminder
import com.akenory.planovo.core.edit.APPROXIMATELY
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.FORGOTTEN
import com.akenory.planovo.core.edit.addSpending
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.checkNow
import com.akenory.planovo.core.edit.closeRest
import com.akenory.planovo.core.edit.doneOn
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.expectedNow
import com.akenory.planovo.core.edit.forgottenCategory
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.putToCushion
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
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * После перерыва (этап 25): бюджеты периодов, «это по плану?», сверка по картам, «не проверено» вместо горы
 * неотмеченного, ближайшие платежи словами. Старт — чт 01.10.2026, на картах 50 000 ₽.
 */
class Stage25Test {
    private val sections = listOf(
        Section(1, "Доходы", SectionKind.INCOME, 0),
        Section(2, "Обязательные", SectionKind.EXPENSE, 1),
        Section(3, "Повседневные", SectionKind.EXPENSE, 2),
        Section(4, "Разовые покупки", SectionKind.EXPENSE, 3),
    )
    private val categories = listOf(
        Category(SALARY, 1, "Зарплата"),
        Category(RENT, 2, "Квартплата"),
        Category(NET, 2, "Интернет"),
        Category(FOOD, 3, "Еда домой"),
        Category(CAFE, 3, "Кафе", parentId = FOOD),
        Category(BUS, 3, "Автобус"),
        Category(DOG, 3, "Собака"),
        Category(THINGS, 4, "Вещи"),
    )
    private val salary = Rule(1, SALARY, rub(100_000), Schedule.MonthlyOnDay(10), d("2026-10-10"))
    private val rent = Rule(2, RENT, rub(7_700), Schedule.MonthlyOnDay(12), d("2026-10-12"))
    private val net = Rule(3, NET, rub(600), Schedule.MonthlyOnDay(12), d("2026-10-12"))
    /** Еда — по субботам на неделю: 03–09.10, 10–16.10… */
    private val food = Rule(4, FOOD, rub(7_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), d("2026-10-03"))
    private val bus = Rule(5, BUS, rub(100), Schedule.Daily, d("2026-10-02"))
    private val dog = Rule(6, DOG, rub(2_300), Schedule.MonthlyOnDay(14), d("2026-10-14"))

    private fun budget(rules: List<Rule>, oneOffs: List<OneOff> = emptyList()) = Budget(
        account = Account(d("2026-10-01"), rub(50_000), rub(30_000)),
        sections = sections,
        categories = categories,
        rules = rules,
        edits = emptyList(),
        oneOffs = oneOffs,
        adjustments = emptyList(),
    )

    private fun Budget.on(day: String) = Forecast(this, d(day), d("2026-12-31"))
    private fun spent(id: Long, day: String, amount: Long, category: Long = FOOD) = OneOff(id, d(day), rub(amount), category, OpStatus.FACT)

    /** Правка и «Отменить» после неё возвращает как было. */
    private fun Budget.with(change: Change): Budget {
        val after = apply(change)
        assertEquals(this, after.apply(inverse(change)), "«Отменить» возвращает как было")
        return after
    }

    private fun Forecast.of(category: Long, day: String): Operation =
        operations.single { it.categoryId == category && it.nominalDate == d(day) }

    // ——— Бюджет на период ———

    @Test
    fun purchaseComesFromWeekBudget() {
        val plain = budget(listOf(food)).on("2026-10-12")
        val f = budget(listOf(food), listOf(spent(1, "2026-10-11", 1_200))).on("2026-10-12")
        val week = f.of(FOOD, "2026-10-10")
        assertEquals(rub(5_800), week.amount, "7 000 − 1 200")
        assertEquals(d("2026-10-13"), week.date, "остаток ещё на картах — он впереди")
        assertEquals(rub(7_000), week.editedAmount)
        assertTrue(week.isRunning)
        assertEquals(rub(1_200), f.operations.single { it.source == OperationSource.ONE_OFF }.fromPlan)
        // Главное: внесённая покупка не вычитается второй раз — к концу недели остаток тот же.
        assertEquals(plain.balanceOn(d("2026-10-16")), f.balanceOn(d("2026-10-16")))
        assertEquals(plain.balanceOn(d("2026-12-31")), f.balanceOn(d("2026-12-31")))
        // Раньше стояло «не отмечено» с субботы — теперь неделя просто идёт.
        assertFalse(week.needsCheck)
    }

    @Test
    fun usedUpWeekDisappearsAndOverspendingCounts() {
        val f = budget(listOf(food), listOf(spent(1, "2026-10-11", 5_000), spent(2, "2026-10-12", 3_500, CAFE))).on("2026-10-12")
        val week = f.of(FOOD, "2026-10-10")
        assertTrue(week.isUsedUp)
        assertEquals(rub(1_500), week.envelope!!.over)
        assertTrue(f.dayOperations(d("2026-10-13")).none { it.categoryId == FOOD })
        // Сверх плана 1 500 — это уже минус к прогнозу.
        val plain = budget(listOf(food)).on("2026-10-12")
        assertEquals(plain.balanceOn(d("2026-10-16"))!! - rub(1_500), f.balanceOn(d("2026-10-16")))
    }

    @Test
    fun weekWithoutPurchasesIsAskedWhenItEnds() {
        val b = budget(listOf(food))
        // Суббота: неделя стоит своим днём. Дальше деньги ещё на картах — остаток впереди, и ничего не «не отмечено».
        assertEquals(d("2026-10-10"), b.on("2026-10-10").of(FOOD, "2026-10-10").date)
        assertEquals(d("2026-10-13"), b.on("2026-10-12").of(FOOD, "2026-10-10").date)
        assertEquals(b.on("2026-10-10").onCards(), b.on("2026-10-15").onCards())
        assertEquals(d("2026-10-16"), b.on("2026-10-16").of(FOOD, "2026-10-10").date, "последний день недели")
        assertTrue(b.on("2026-10-16").waiting().budgets.single().operations.none { it.nominalDate == d("2026-10-10") })
        // Неделя кончилась — вопрос.
        val over = b.on("2026-10-17").of(FOOD, "2026-10-10")
        assertTrue(over.needsCheck)
        assertEquals(d("2026-10-10"), over.date)
        // Кружок по средам — не бюджет: платёж своего дня, спрашиваем сразу и видим среди ближайших.
        val club = Rule(8, NET, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.WEDNESDAY)), d("2026-10-07"))
        val c = budget(listOf(club))
        assertTrue(c.on("2026-10-08").of(NET, "2026-10-07").needsCheck)
        assertEquals(d("2026-10-14"), c.on("2026-10-08").nextPayments()!!.date)
    }

    @Test
    fun runningWeekIsClosedWithWhatIsLeft() {
        val b = budget(listOf(food), listOf(spent(1, "2026-10-11", 1_200)))
        val f = b.on("2026-10-12")
        val week = f.of(FOOD, "2026-10-10")
        // «Потратили»: остаток записан тратой, вместе с покупкой — 7 000.
        val done = b.with(b.doneOn(week, d("2026-10-12"))).on("2026-10-12")
        assertEquals(rub(5_800), done.of(FOOD, "2026-10-10").amount)
        assertEquals(OpStatus.FACT, done.of(FOOD, "2026-10-10").status)
        // «Не потратили»: остаётся только покупка.
        val closed = b.with(b.closeRest(week)).on("2026-10-12")
        assertEquals(Money.ZERO, closed.of(FOOD, "2026-10-10").amount)
        assertEquals(f.balanceOn(d("2026-10-16"))!! + rub(5_800), closed.balanceOn(d("2026-10-16")))
    }

    @Test
    fun monthlyPaymentIsNotBudgetButMonthlyEverydayIs() {
        val b = budget(listOf(rent, dog), listOf(spent(1, "2026-10-14", 1_000, RENT), spent(2, "2026-10-15", 800, DOG)))
        val f = b.on("2026-10-16")
        assertNull(f.of(RENT, "2026-10-12").envelope, "квартплата — платёж: её отмечают, а не тратят частями")
        assertEquals(rub(1_500), f.of(DOG, "2026-10-14").amount, "собака на месяц — бюджет: 2 300 − 800")
    }

    // ——— «Это по плану?» ———

    @Test
    fun plannedPaymentIsFoundAndCorrected() {
        val b = budget(listOf(salary, rent, net, food, dog))
        val f = b.on("2026-10-13")
        val m = f.planMatch(d("2026-10-13"), rub(8_140), RENT)!!
        assertEquals(PlanMatchKind.PAYMENT, m.kind)
        assertTrue(m.sure)
        val after = b.with(b.addSpending(m, true, d("2026-10-13"), rub(8_140), RENT, "с пенями", d("2026-10-13"))).on("2026-10-13")
        val paid = after.of(RENT, "2026-10-12")
        assertEquals(OpStatus.FACT, paid.status)
        assertEquals(rub(8_140), paid.amount)
        assertEquals(d("2026-10-13"), paid.date)
        assertEquals("с пенями", paid.note)
        assertTrue(after.budget.oneOffs.isEmpty(), "второй траты нет")
        assertEquals(f.balanceOn(d("2026-10-31"))!! - rub(440), after.balanceOn(d("2026-10-31")))
    }

    @Test
    fun matchLooksAtCategoryNotAtSum() {
        val f = budget(listOf(salary, rent, net, food, dog)).on("2026-10-14")
        // 2 300 ₽ в супермаркете — это еда, а не «Собака» с той же суммой.
        val m = f.planMatch(d("2026-10-14"), rub(2_300), FOOD)!!
        assertEquals(PlanMatchKind.BUDGET, m.kind)
        assertEquals(FOOD, m.operation.categoryId)
        // Подкатегория берёт из бюджета своей статьи; другая сумма платежа — вопрос, но не «да» по умолчанию.
        assertEquals(FOOD, f.planMatch(d("2026-10-14"), rub(500), CAFE)!!.operation.categoryId)
        assertFalse(f.planMatch(d("2026-10-14"), rub(1_000), RENT)!!.sure)
        // Вещей в плане нет; на будущее и до старта не спрашиваем.
        assertNull(f.planMatch(d("2026-10-14"), rub(1_000), THINGS))
        assertNull(f.planMatch(d("2026-10-15"), rub(1_000), FOOD))
        assertNull(f.planMatch(d("2026-10-01"), rub(1_000), FOOD))
    }

    @Test
    fun separateSpendingLeavesBudgetAlone() {
        val b = budget(listOf(food))
        val today = d("2026-10-12")
        val m = b.on("2026-10-12").planMatch(today, rub(3_000), FOOD)!!
        val own = b.with(b.addSpending(m, false, today, rub(3_000), FOOD, "", today)).on("2026-10-12")
        assertEquals(rub(7_000), own.of(FOOD, "2026-10-10").amount)
        val from = b.with(b.addSpending(m, true, today, rub(3_000), FOOD, "", today)).on("2026-10-12")
        assertEquals(rub(4_000), from.of(FOOD, "2026-10-10").amount)
        assertEquals(own.balanceOn(d("2026-10-31"))!! + rub(3_000), from.balanceOn(d("2026-10-31")))
    }

    @Test
    fun spendingInsideMarkedWeek() {
        val b = budget(listOf(food)).let { it.apply(it.setStatus(it.on("2026-10-12").of(FOOD, "2026-10-10"), OpStatus.FACT)) }
        val today = d("2026-10-12")
        val f = b.on("2026-10-12")
        val m = f.planMatch(today, rub(900), FOOD)!!
        assertEquals(PlanMatchKind.MARKED, m.kind)
        val inside = b.with(b.addSpending(m, true, today, rub(900), FOOD, "", today)).on("2026-10-12")
        assertEquals(rub(6_100), inside.of(FOOD, "2026-10-10").amount)
        assertEquals(f.balanceOn(today), inside.balanceOn(today))
        val over = b.with(b.addSpending(m, false, today, rub(900), FOOD, "", today)).on("2026-10-12")
        assertEquals(f.balanceOn(today)!! - rub(900), over.balanceOn(today))
    }

    @Test
    fun incomeByPlan() {
        val b = budget(listOf(salary))
        val m = b.on("2026-10-09").planMatch(d("2026-10-09"), rub(98_500), SALARY)!!
        assertTrue(m.sure, "зарплата на день раньше и другой суммой")
        val after = b.with(b.addSpending(m, true, d("2026-10-09"), rub(98_500), SALARY, "", d("2026-10-09"))).on("2026-10-09")
        assertEquals(rub(148_500), after.balanceOn(d("2026-10-31")))
    }

    // ——— Сверка по картам ———

    @Test
    fun checkNoteKeepsCards() {
        val note = CheckNote(
            d("2026-12-28"), rub(-5_700),
            listOf(CardSum("Карта Паши; основная", rub(12_300)), CardSum("Кредитка — синяя", Money(8_200_050), rub(100_000))),
            "наличные не считали",
        )
        val back = CheckNote.parse(note.text())!!
        assertEquals(d("2026-12-28"), back.date)
        assertEquals(rub(-5_700), back.total)
        assertEquals(listOf("Карта Паши основная", "Кредитка — синяя"), back.cards.map { it.name })
        assertEquals(Money(-1_799_950), back.cards[1].net, "доступно 82 000,50 из 100 000 — долг 17 999,50")
        assertEquals("наличные не считали", back.comment)
        assertEquals(note.text(), back.text().replace("Карта Паши основная", "Карта Паши основная"))
        assertEquals(CheckNote(d("2026-12-28"), rub(100)), CheckNote.parse(CheckNote(d("2026-12-28"), rub(100)).text()))
        assertNull(CheckNote.parse("сверились вечером"))
        assertNull(CheckNote.parse(""))
    }

    @Test
    fun checkNowKeepsLaterSpending() {
        val b = budget(listOf(salary, rent, net), listOf(spent(1, "2026-10-12", 900, THINGS)))
        val f = b.on("2026-10-12")
        assertEquals(rub(149_100), f.onCards(), "квартплата и интернет сегодня пока только в плане")
        // Квартплата уже ушла, интернет — ещё нет; на картах 140 000.
        val passed = listOf(f.of(RENT, "2026-10-12"))
        assertEquals(rub(141_400), f.expectedNow(passed))
        val checked = b.with(f.checkNow(CheckNote(d("2026-10-12"), rub(140_000), listOf(CardSum("Карта Паши", rub(140_000)))), passed))
        val after = checked.on("2026-10-12")
        assertEquals(rub(140_000), after.onCards())
        assertEquals(rub(139_400), after.balanceOn(d("2026-10-12")), "интернет ещё впереди")
        assertEquals(OpStatus.FACT, after.of(RENT, "2026-10-12").status)
        assertEquals(d("2026-10-12"), after.lastCheck().date)
        assertEquals(0, after.lastCheck().daysAgo)
        assertEquals(listOf("Карта Паши"), after.lastCards().map { it.name })
        // Вечерняя покупка после сверки не пропадает.
        val evening = checked.copy(oneOffs = checked.oneOffs + spent(2, "2026-10-12", 500, THINGS)).on("2026-10-12")
        assertEquals(rub(139_500), evening.onCards())
        // Вторая сверка в тот же день заменяет первую.
        val again = checked.with(after.checkNow(CheckNote(d("2026-10-12"), rub(139_000)))).on("2026-10-12")
        assertEquals(rub(139_000), again.onCards())
        assertEquals(1, again.budget.adjustments.size)
    }

    @Test
    fun checkOnFirstDayReplacesStart() {
        val b = budget(listOf(salary))
        val after = b.with(b.on("2026-10-01").checkNow(CheckNote(d("2026-10-01"), rub(42_000)))).on("2026-10-01")
        assertEquals(rub(42_000), after.onCards())
        val next = b.with(b.on("2026-10-02").checkNow(CheckNote(d("2026-10-02"), rub(41_000)))).on("2026-10-02")
        assertEquals(rub(41_000), next.onCards())
    }

    // ——— «Начать с сегодня» ———

    private val month = budget(listOf(salary, rent, net, food, bus))

    @Test
    fun pauseAndUncheckedByCategory() {
        val f = month.on("2026-10-28")
        val p = f.pause()!!
        assertEquals(d("2026-10-01"), p.since)
        assertEquals(27, p.days)
        val list = f.waiting()
        // 34 операции — пять вопросов: три платежа и две статьи.
        assertEquals(listOf(SALARY, RENT, NET), list.payments.map { it.categoryId })
        assertEquals(listOf(FOOD, BUS), list.budgets.map { it.categoryId })
        assertEquals(5, list.questions)
        assertEquals(p.waiting, list.operations.size)
        val eat = list.budgets.first()
        assertEquals(rub(21_000), eat.rest, "03, 10 и 17.10; неделя с 24.10 ещё идёт")
        assertEquals(d("2026-10-03") to d("2026-10-23"), eat.from to eat.to)
        assertTrue(f.unverified().isEmpty)
        assertEquals("Начать с сегодня", f.weekReviewReminder(3)!!.title, "28.10 — среда")
        // В перерыве про каждый вчерашний платёж не спрашиваем.
        val late = Rule(7, RENT, rub(9_000), Schedule.MonthlyOnDay(27), d("2026-10-27"))
        assertNull(month.copy(rules = month.rules + late).on("2026-10-28").uncheckedReminder())
    }

    @Test
    fun checkTurnsOldPlansIntoUnverified() {
        val b = month.with(month.on("2026-10-28").checkNow(CheckNote(d("2026-10-28"), rub(60_000))))
        val f = b.on("2026-10-28")
        assertNull(f.pause())
        assertTrue(f.waiting().isEmpty)
        assertEquals(5, f.unverified().questions)
        assertEquals(rub(60_000), f.onCards())
        // Ответ на старое остаток не меняет: он уже взят из банка.
        val done = b.with(b.editAll(f.unverified().payments) { setStatus(it, OpStatus.FACT) }).on("2026-10-28")
        assertEquals(rub(60_000), done.onCards())
        assertEquals(2, done.unverified().questions)
        // Завтра неотмеченное сегодня — уже ждёт ответа.
        assertEquals(listOf(BUS), b.on("2026-10-29").waiting().budgets.map { it.categoryId })
        // Неделя с 24.10 после сверки: что было до неё, уже в остатке, — остались деньги на три дня из семи.
        assertEquals(rub(3_000), f.of(FOOD, "2026-10-24").amount)
        // На день: 28–30.10 — 3 000, недели с 31.10 и 07.11 — 14 000, автобус 13 дней до зарплаты 10.11 — 1 300.
        assertEquals(rub(18_300), f.dailyAllowance()!!.plan)
    }

    @Test
    fun approximateSumPerCategory() {
        val b = month.copy(oneOffs = listOf(spent(1, "2026-10-05", 2_000)))
        val f = b.on("2026-10-28")
        val eat = f.waiting().budgets.first { it.categoryId == FOOD }
        assertEquals(rub(19_000), eat.rest)
        assertEquals(rub(2_000), eat.spent)
        // «На еду ушло тысяч 24»: 22 000 раскладываются по неделям, внесённая покупка остаётся.
        val after = b.with(b.spreadSpent(eat.operations, rub(24_000))).on("2026-10-28")
        val weeks = after.operations.filter { it.categoryId == FOOD && it.source == OperationSource.RULE && it.status == OpStatus.FACT }
        assertEquals(3, weeks.size)
        assertEquals(rub(22_000), Money(weeks.sumOf { it.amount.kopecks }))
        assertTrue(weeks.all { it.note == APPROXIMATELY })
        assertTrue(after.waiting().budgets.none { it.categoryId == FOOD })
        // Меньше, чем уже внесено, — остального просто не было.
        val less = b.with(b.spreadSpent(eat.operations, rub(1_500))).on("2026-10-28")
        assertEquals(rub(2_000), Money(less.operations.filter { it.categoryId == FOOD && it.status == OpStatus.FACT }.sumOf { it.amount.kopecks }))
        assertTrue(less.waiting().budgets.none { it.categoryId == FOOD })
    }

    @Test
    fun forgottenHasItsOwnCategory() {
        val first = month.forgottenCategory()
        val b = month.with(first.change)
        assertEquals(FORGOTTEN, b.category(first.categoryId).name)
        assertEquals("Разовые покупки", b.sectionOf(first.categoryId).name)
        val again = b.forgottenCategory()
        assertEquals(first.categoryId, again.categoryId)
        assertTrue(again.change.isEmpty, "второй такой статьи не заводим")
    }

    @Test
    fun monthShowsWhatIsUnconfirmedAndUnexplained() {
        val marked = month.apply(month.editAll(month.on("2026-10-28").unchecked()) { setStatus(it, OpStatus.FACT) })
        val expected = marked.on("2026-10-28").onCards()!!
        val b = marked.with(marked.on("2026-10-28").checkNow(CheckNote(d("2026-10-28"), expected - rub(4_300))))
        val r = b.on("2026-11-01").monthResults(YearMonth(2026, 10))
        assertEquals(rub(4_300), r.unexplained, "по сверке ушло больше, чем записано")
        assertEquals(r.expense + rub(4_300), r.total)
        assertFalse(r.unconfirmed)
        assertTrue(month.on("2026-11-01").monthResults(YearMonth(2026, 10)).unconfirmed)
    }

    /** Сверка и подушка в отчёте — разными строками: «не разобрано» не смешивается с отложенным. */
    @Test
    fun reportSplitsChecksAndCushion() {
        val saved = month.apply(month.putToCushion(rub(5_000), d("2026-10-20")))
        val expected = saved.on("2026-10-28").onCards()!!
        val b = saved.with(saved.on("2026-10-28").checkNow(CheckNote(d("2026-10-28"), expected - rub(4_300))))
        val s = b.on("2026-11-01").monthSummary(YearMonth(2026, 10))
        assertEquals(rub(-4_300), s.checks, "по сверке денег меньше, чем по записям")
        assertEquals(rub(-5_000), s.cushion, "отложили в подушку")
        assertEquals(s.checks + s.cushion, s.adjustments)
        assertEquals(s.income - s.expense + s.checks + s.cushion, s.net, "строки отчёта складываются в итог")
    }

    // ——— Платежи словами ———

    @Test
    fun nextPaymentsByName() {
        val f = month.on("2026-10-11")
        val day = assertNotNull(f.nextPayments())
        assertEquals(d("2026-10-12"), day.date)
        assertEquals("Квартплата и Интернет на 8\u00A0300\u00A0₽", day.text(month), "без автобуса: он не платёж")
        assertEquals("Зарплата +100\u00A0000\u00A0₽", month.on("2026-10-09").nextPayments()!!.text(month))
        assertNull(month.on("2026-10-13").nextPayments(), "до 20.10 платежей нет")
        assertEquals("Ипотека", Words.names(listOf("Ипотека")))
        assertEquals("Ипотека, Квартплата и Интернет", Words.names(listOf("Ипотека", "Квартплата", "Интернет")))
        assertEquals("Ипотека, Квартплата и ещё 2", Words.names(listOf("Ипотека", "Квартплата", "Интернет", "Садик")))
        assertEquals("Кредит (2)", Words.names(listOf("Кредит", "Кредит")))
    }

    @Test
    fun ownSumOfRunningWeekIsWhole() {
        val b = budget(listOf(food), listOf(spent(1, "2026-10-11", 1_200)))
        val week = b.on("2026-10-12").of(FOOD, "2026-10-10")
        val f = b.with(b.setAmount(week, rub(8_000))).on("2026-10-12")
        assertEquals(rub(6_800), f.of(FOOD, "2026-10-10").amount, "8 000 на неделю, из них 1 200 уже потрачено")
    }

    // ——— Быстрые статьи в «+» и в вопросах по выписке ———

    @Test
    fun quickCategoriesAreForSpendingNotForPayments() {
        // Квартплату и интернет внесли руками, на два вопроса ответили «Не помню» — траты всё равно впереди платежей.
        // У подарков в плане только дни рождения, но это не платёж: их покупают.
        val birthday = Rule(7, GIFTS, rub(3_000), Schedule.Yearly(11, 3), d("2026-11-03"))
        val b = budget(
            listOf(salary, rent, net, food, bus, dog, birthday),
            listOf(
                spent(1, "2026-10-12", 7_700, RENT), spent(2, "2026-10-12", 600, NET), spent(3, "2026-10-13", 650, NET),
                spent(4, "2026-10-13", 3_000, THINGS), spent(5, "2026-10-13", 900, UNKNOWN), spent(6, "2026-10-13", 500, UNKNOWN),
                spent(7, "2026-10-13", 1_000, GIFTS),
            ),
        ).let { it.copy(categories = it.categories + Category(GIFTS, 3, "Подарки") + Category(UNKNOWN, 4, FORGOTTEN)) }
        val f = b.on("2026-10-14")
        assertEquals(listOf(GIFTS, THINGS, BUS, FOOD, DOG, NET, RENT), f.frequentCategories(SectionKind.EXPENSE).map { it.id })
        assertEquals(listOf(GIFTS, THINGS, BUS), f.frequentCategories(SectionKind.EXPENSE, limit = 3).map { it.id })
    }

    private companion object {
        const val SALARY = 1L
        const val RENT = 2L
        const val NET = 3L
        const val FOOD = 10L
        const val CAFE = 11L
        const val BUS = 12L
        const val DOG = 13L
        const val GIFTS = 14L
        const val THINGS = 20L
        const val UNKNOWN = 30L
    }
}
