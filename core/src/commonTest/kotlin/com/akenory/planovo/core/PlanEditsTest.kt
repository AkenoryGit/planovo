package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.isFinished
import com.akenory.planovo.core.calc.monthlyEstimate
import com.akenory.planovo.core.calc.plan
import com.akenory.planovo.core.calc.preview
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addRule
import com.akenory.planovo.core.edit.addSection
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.canDeleteSection
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.deleteSection
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.moveCategory
import com.akenory.planovo.core.edit.moveFrom
import com.akenory.planovo.core.edit.moveTargets
import com.akenory.planovo.core.edit.reorderCategories
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setArchived
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.updateCategory
import com.akenory.planovo.core.edit.updateRule
import com.akenory.planovo.core.edit.usage
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.TimeIds
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Вкладка «План» и меню «Категории» (ТЗ 4.3, 5.4, 5.5). */
class PlanEditsTest {

    // Старт 05.10.2026 с 10 000 ₽; сегодня 12.10. Зарплата 50 000 10-го, кредит 20 000 15-го,
    // еда 1 000 по субботам с 10.10, разовая покупка еды 3 000 на 20.10.
    private val base = TestData.budget(
        "2026-10-05", rub(10_000),
        rules = listOf(
            rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
            rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
            rule(3, FOOD, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10"),
        ),
    ).copy(oneOffs = listOf(OneOff(1, d("2026-10-20"), rub(3_000), FOOD, OpStatus.PLAN, plannedAmount = rub(3_000))))

    private val today = d("2026-10-12")

    private fun forecast(b: Budget) = Forecast(b, today, horizonEnd = d("2027-01-31"))

    private fun Budget.loans(): List<Pair<String, Money>> =
        forecast(this).operations.filter { it.categoryId == LOAN }.map { it.date.toString() to it.amount }

    private fun roundTrip(change: Change, b: Budget = base): Budget {
        val after = b.apply(change)
        val back = after.apply(b.inverse(change))
        assertEquals(b.rules.sortedBy { it.id }, back.rules.sortedBy { it.id })
        assertEquals(b.edits.toSet(), back.edits.toSet())
        assertEquals(b.oneOffs.sortedBy { it.id }, back.oneOffs.sortedBy { it.id })
        assertEquals(b.sections.sortedBy { it.id }, back.sections.sortedBy { it.id })
        assertEquals(b.categories.sortedBy { it.id }, back.categories.sortedBy { it.id })
        assertEquals(b.purchases.sortedBy { it.id }, back.purchases.sortedBy { it.id })
        return after
    }

    private val loan get() = base.rules.single { it.id == 2L }

    // ——— Регулярные ———

    @Test
    fun addRuleGetsNextId() {
        val after = roundTrip(base.addRule(rule(0, LOAN, rub(5_000), Schedule.MonthlyOnDay(25), "2026-10-25")))
        val id = after.rules.last().id
        assertTrue(id >= TimeIds.FIRST && base.rules.none { it.id == id }, "новый номер, не из старых")
        assertTrue(forecast(after).operations.any { it.sourceId == id && it.date == d("2026-10-25") })
    }

    @Test
    fun updateToAllChangesPastToo() {
        val after = roundTrip(base.updateRule(loan, loan.copy(amount = rub(22_000)), from = null))
        assertEquals(listOf("2026-10-15", "2026-11-15", "2026-12-15", "2027-01-15").map { it to rub(22_000) }, after.loans())
        assertEquals(3, after.rules.size, "правило не делится")
    }

    @Test
    fun updateFromDateKeepsPast() {
        val after = roundTrip(base.updateRule(loan, loan.copy(amount = rub(22_000)), from = d("2026-11-01")))
        assertEquals(
            listOf("2026-10-15" to rub(20_000), "2026-11-15" to rub(22_000), "2026-12-15" to rub(22_000), "2027-01-15" to rub(22_000)),
            after.loans(),
        )
        assertEquals(RuleEnd.OnDate(d("2026-10-31")), after.rules.single { it.id == 2L }.end)
    }

    @Test
    fun updateScheduleFromDate() {
        val after = roundTrip(base.updateRule(loan, loan.copy(schedule = Schedule.MonthlyOnDay(20)), from = d("2026-11-01")))
        assertEquals(listOf("2026-10-15", "2026-11-20", "2026-12-20", "2027-01-20"), after.loans().map { it.first })
    }

    @Test
    fun countIsTotalFromStart() {
        val six = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(end = RuleEnd.AfterCount(6)) else it })
        val r = six.rules.single { it.id == 2L }
        // Всего 4 раза: один (октябрь) прошёл — новому правилу остаётся 3.
        val after = roundTrip(six.updateRule(r, r.copy(amount = rub(21_000), end = RuleEnd.AfterCount(4)), from = d("2026-11-01")), six)
        assertEquals(listOf("2026-10-15", "2026-11-15", "2026-12-15", "2027-01-15"), after.loans().map { it.first })
        assertEquals(RuleEnd.AfterCount(3), after.rules.last().end)
    }

    @Test
    fun endBeforeStartIsRejected() {
        val e = assertFailsWith<IllegalArgumentException> {
            base.updateRule(loan, loan.copy(end = RuleEnd.OnDate(d("2026-10-01"))), from = null)
        }
        assertEquals("Конец правила раньше начала", e.message)
    }

    @Test
    fun finishedRuleContinuesFromDate() {
        val ended = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(end = RuleEnd.OnDate(d("2026-10-20"))) else it })
        val r = ended.rules.single { it.id == 2L }
        val after = roundTrip(ended.updateRule(r, r.copy(end = RuleEnd.Never), from = d("2026-11-01")), ended)
        assertEquals(listOf("2026-10-15", "2026-11-15", "2026-12-15", "2027-01-15"), after.loans().map { it.first })
    }

    @Test
    fun updateKeepsMarksThatStillFit() {
        val f = forecast(base)
        val marked = base.apply(base.setStatus(f.operations.single { it.sourceId == 2L && it.date == d("2026-12-15") }, OpStatus.FACT))
        val r = marked.rules.single { it.id == 2L }
        val after = roundTrip(marked.updateRule(r, r.copy(amount = rub(22_000)), from = d("2026-11-01")), marked)
        val dec = forecast(after).operations.single { it.categoryId == LOAN && it.date == d("2026-12-15") }
        assertEquals(OpStatus.FACT, dec.status)
        assertEquals(rub(20_000), dec.amount, "оплаченный заранее раз — история: сумма прежняя")
        val jan = forecast(after).operations.single { it.categoryId == LOAN && it.date == d("2027-01-15") }
        assertEquals(rub(22_000), jan.amount)
    }

    // ——— Отметки «прошло» — история (замечания проверки этапа 5) ———

    /** Кредит с отметкой «прошло» на декабрьском платеже (оплатили заранее). */
    private val paidDec: Budget by lazy {
        val f = forecast(base)
        base.apply(base.setStatus(f.operations.single { it.sourceId == 2L && it.date == d("2026-12-15") }, OpStatus.FACT))
    }

    private fun Budget.op(rule: Long, date: String) =
        forecast(this).operations.single { it.source == OperationSource.RULE && it.sourceId == rule && it.date == d(date) }

    @Test
    fun saveWithoutChangesDoesNothing() {
        assertTrue(base.updateRule(loan, loan, from = today).isEmpty)
        assertTrue(base.updateRule(loan, loan.copy(id = 99), from = null).isEmpty)
    }

    @Test
    fun editFromTodayStartsAtToday() {
        // Зарплата 10-го, сегодня 12.10: октябрьская уже была, новая сумма — с 10.11.
        val salary = base.rules.single { it.id == 1L }
        val after = roundTrip(base.updateRule(salary, salary.copy(amount = rub(55_000)), from = today))
        val incomes = forecast(after).operations.filter { it.categoryId == SALARY }.map { it.date.toString() to it.amount }
        assertEquals(listOf("2026-10-10" to rub(50_000), "2026-11-10" to rub(55_000), "2026-12-10" to rub(55_000), "2027-01-10" to rub(55_000)), incomes)
        assertEquals(RuleEnd.OnDate(d("2026-10-11")), after.rules.single { it.id == 1L }.end)
        assertEquals(d("2026-11-10"), after.rules.last().start)
    }

    @Test
    fun factKeepsDateWhenScheduleChanges() {
        val r = paidDec.rules.single { it.id == 2L }
        val after = roundTrip(paidDec.updateRule(r, r.copy(schedule = Schedule.MonthlyOnDay(20)), from = d("2026-11-01")), paidDec)
        val loans = forecast(after).operations.filter { it.categoryId == LOAN }
        assertEquals(listOf("2026-10-15", "2026-11-20", "2026-12-15", "2027-01-20"), loans.map { it.date.toString() })
        val dec = loans.single { it.date == d("2026-12-15") }
        assertEquals(OpStatus.FACT, dec.status, "отметка — у того же по счёту платежа")
        assertEquals(d("2026-12-20"), dec.nominalDate)
        assertEquals(rub(20_000), dec.amount)
    }

    @Test
    fun scheduleChangeOfNotStartedRuleDoesNotGoBack() {
        // Кредит «с 05.10 по 15-м», первого платежа ещё не было; с сегодня (12.10) — по 10-м: первый 10.11, не 10.10.
        val b = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(start = d("2026-10-05")) else it })
        val r = b.rules.single { it.id == 2L }
        val after = roundTrip(b.updateRule(r, r.copy(schedule = Schedule.MonthlyOnDay(10)), from = today), b)
        assertEquals(listOf("2026-11-10", "2026-12-10", "2027-01-10"), after.loans().map { it.first })
        assertEquals(3, after.rules.size, "раньше платежей не было — правило не делится")
    }

    @Test
    fun deleteFutureKeepsPaidAsOneOff() {
        val after = roundTrip(paidDec.deleteRule(paidDec.rules.single { it.id == 2L }, from = d("2026-11-01")), paidDec)
        val loans = forecast(after).operations.filter { it.categoryId == LOAN }
        assertEquals(listOf("2026-10-15", "2026-12-15"), loans.map { it.date.toString() })
        val dec = loans.last()
        assertEquals(OperationSource.ONE_OFF, dec.source)
        assertEquals(OpStatus.FACT, dec.status)
        assertEquals(rub(20_000), dec.amount)
        assertEquals(rub(20_000), dec.plannedAmount)
    }

    @Test
    fun noContinuationKeepsPaidAsOneOff() {
        // «Всего 1 раз» с 01.11: октябрьский был — новой части нет, оплаченный декабрьский остаётся разовым.
        val r = paidDec.rules.single { it.id == 2L }
        val after = roundTrip(paidDec.updateRule(r, r.copy(end = RuleEnd.AfterCount(1)), from = d("2026-11-01")), paidDec)
        assertEquals(3, after.rules.size)
        val loans = forecast(after).operations.filter { it.categoryId == LOAN }
        assertEquals(listOf("2026-10-15", "2026-12-15"), loans.map { it.date.toString() })
        assertEquals(OperationSource.ONE_OFF, loans.last().source)
    }

    /** Кредит из [b] с отметкой «прошло» на платеже [date]. */
    private fun Budget.paid(date: String): Budget =
        apply(setStatus(forecast(this).operations.single { it.sourceId == 2L && it.date == d(date) }, OpStatus.FACT))

    private fun Budget.loanOps() = forecast(this).operations.filter { it.categoryId == LOAN }
        .map { Triple(it.date.toString(), it.amount, it.source) }

    @Test
    fun shorterNewPartKeepsPaidAsOneOff() {
        val six = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(end = RuleEnd.AfterCount(6)) else it }).paid("2026-12-15")
        val r = six.rules.single { it.id == 2L }
        val oneOff = Triple("2026-12-15", rub(20_000), OperationSource.ONE_OFF)
        // «Всего 2 раза» с 01.11: новой части — один ноябрь, декабрь оплачен — остаётся разовым.
        val twice = roundTrip(six.updateRule(r, r.copy(end = RuleEnd.AfterCount(2)), from = d("2026-11-01")), six)
        assertEquals(listOf("2026-10-15", "2026-11-15", "2026-12-15"), twice.loanOps().map { it.first })
        assertEquals(oneOff, twice.loanOps().last())
        // Конец «до 30.11» — так же.
        val byDate = roundTrip(six.updateRule(r, r.copy(end = RuleEnd.OnDate(d("2026-11-30"))), from = d("2026-11-01")), six)
        assertEquals(oneOff, byDate.loanOps().last())
        // Начало новой части в редакторе — 01.01.2027: декабрь оплачен — разовым.
        val later = roundTrip(six.updateRule(r, r.copy(start = d("2027-01-01")), from = d("2026-11-01")), six)
        assertEquals(listOf("2026-10-15", "2026-12-15", "2027-01-15"), later.loanOps().map { it.first })
        assertEquals(oneOff, later.loanOps()[1])
    }

    @Test
    fun paidLastPaymentKeepsItsAmount() {
        // Кредит 4 раза, последний — 5 000; январский (последний) уже оплачен. Стало «3 раза»:
        // новая часть — ноябрь и декабрь (последний — 5 000), январский — разовым на 5 000.
        val four = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(end = RuleEnd.AfterCount(4), lastAmount = rub(5_000)) else it })
            .paid("2027-01-15")
        val r = four.rules.single { it.id == 2L }
        val after = roundTrip(four.updateRule(r, r.copy(end = RuleEnd.AfterCount(3)), from = d("2026-11-01")), four)
        assertEquals(
            listOf(
                Triple("2026-10-15", rub(20_000), OperationSource.RULE),
                Triple("2026-11-15", rub(20_000), OperationSource.RULE),
                Triple("2026-12-15", rub(5_000), OperationSource.RULE),
                Triple("2027-01-15", rub(5_000), OperationSource.ONE_OFF),
            ),
            after.loanOps(),
        )
    }

    @Test
    fun emptyNewPartIsNotCreated() {
        // По 20-м до 17.11 с 01.11: новая часть с 15.11 по 17.11 — ни одного раза; её нет, декабрь — разовым.
        val paid = paidDec
        val r = paid.rules.single { it.id == 2L }
        val after = roundTrip(paid.updateRule(r, r.copy(schedule = Schedule.MonthlyOnDay(20), end = RuleEnd.OnDate(d("2026-11-17"))), from = d("2026-11-01")), paid)
        assertEquals(3, after.rules.size)
        assertEquals(listOf("2026-10-15", "2026-12-15"), after.loanOps().map { it.first })
        assertEquals(OperationSource.ONE_OFF, after.loanOps().last().third)
        // Ещё не начавшийся кредит (с 05.10, первый платёж 15.10 оплачен заранее), конец 10.10 «с сегодня»:
        // правила не остаётся, оплаченное — разовым.
        val early = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(start = d("2026-10-05")) else it }).paid("2026-10-15")
        val e = early.rules.single { it.id == 2L }
        val gone = roundTrip(early.updateRule(e, e.copy(end = RuleEnd.OnDate(d("2026-10-10"))), from = today), early)
        assertTrue(gone.rules.none { it.id == 2L })
        assertEquals(listOf(Triple("2026-10-15", rub(20_000), OperationSource.ONE_OFF)), gone.loanOps())
    }

    @Test
    fun startNotMovedIntoThePast() {
        // Кредит с 01.11 (первый платёж 15.11), в редакторе начало 01.08 «с сегодня» (12.10): не раньше сегодня.
        val b = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(start = d("2026-11-01")) else it })
        val r = b.rules.single { it.id == 2L }
        val after = roundTrip(b.updateRule(r, r.copy(start = d("2026-08-01")), from = today), b)
        assertEquals(listOf("2026-10-15", "2026-11-15", "2026-12-15", "2027-01-15"), after.loans().map { it.first })
    }

    @Test
    fun cardDeleteKeepsLaterPaidAsOneOff() {
        val after = roundTrip(paidDec.delete(paidDec.op(2, "2026-11-15")), paidDec)
        val loans = forecast(after).operations.filter { it.categoryId == LOAN }
        assertEquals(listOf("2026-10-15", "2026-12-15"), loans.map { it.date.toString() })
        assertEquals(OperationSource.ONE_OFF, loans.last().source)
    }

    @Test
    fun amountFromKeepsLaterPaidAmount() {
        val after = roundTrip(paidDec.setAmountFrom(paidDec.op(2, "2026-11-15"), rub(25_000)), paidDec)
        assertEquals(
            listOf("2026-10-15" to rub(20_000), "2026-11-15" to rub(25_000), "2026-12-15" to rub(20_000), "2027-01-15" to rub(25_000)),
            after.loans(),
        )
    }

    @Test
    fun moveFromKeepsLaterPaidDate() {
        val after = roundTrip(paidDec.moveFrom(paidDec.op(2, "2026-11-15"), d("2026-11-18")), paidDec)
        assertEquals(listOf("2026-10-15", "2026-11-18", "2026-12-15", "2027-01-18"), after.loans().map { it.first })
    }

    @Test
    fun deleteFutureOrEverything() {
        val future = roundTrip(base.deleteRule(loan, from = d("2026-11-01")))
        assertEquals(listOf("2026-10-15"), future.loans().map { it.first })
        val all = roundTrip(base.deleteRule(loan, from = null))
        assertTrue(all.loans().isEmpty())
        assertTrue(all.rules.none { it.id == 2L })
    }

    @Test
    fun monthlyEstimates() {
        assertEquals(rub(20_000), loan.monthlyEstimate())
        assertEquals(Money(434_821), rule(9, FOOD, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10").monthlyEstimate())
        assertEquals(Money(1_521_875), rule(9, FOOD, rub(500), Schedule.Daily, "2026-10-10").monthlyEstimate())
        assertEquals(Money(202_917), rule(9, FOOD, rub(3_000), Schedule.EveryNDays(45), "2026-10-10").monthlyEstimate())
        assertEquals(rub(1_000), rule(9, FOOD, rub(12_000), Schedule.Yearly(11, 10), "2026-11-10").monthlyEstimate())
    }

    @Test
    fun planBySectionsAndFinished() {
        val ended = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(end = RuleEnd.OnDate(d("2026-10-20"))) else it })
        // К 20.10 последний платёж кредита (15.10) прошёл — он в «Завершённых».
        assertTrue(ended.plan(today).finished.isEmpty(), "12.10 платёж 15.10 ещё впереди")
        val p = ended.plan(d("2026-10-20"))
        assertEquals(listOf(1L), p.sections[0].rules.map { it.rule.id }, "доходы")
        assertEquals(listOf(3L), p.sections[1].rules.map { it.rule.id }, "расходы — без закончившегося кредита")
        assertEquals(Money(434_821), p.sections[1].monthly)
        assertEquals(listOf(2L), p.finished.map { it.rule.id })
    }

    @Test
    fun upcomingRulesAreListedButNotCounted() {
        val later = base.copy(
            rules = base.rules +
                rule(9, FOOD, rub(6_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2027-10-02") +
                rule(10, FOOD, rub(12_000), Schedule.Yearly(1, 10), "2027-01-10"),
        )
        val expenses = later.plan(today).sections[1]
        assertEquals(listOf(2L, 3L, 10L, 9L), expenses.rules.map { it.rule.id }, "будущая — в конце раздела")
        assertTrue(expenses.rules.single { it.rule.id == 9L }.upcoming)
        assertFalse(expenses.rules.single { it.rule.id == 10L }.upcoming, "ежегодная — постоянная трата")
        assertEquals(rub(20_000) + Money(434_821) + rub(1_000), expenses.monthly, "кредит, суббота и 1/12 ежегодной, без будущей")
    }

    @Test
    fun splitRuleIsCountedOnce() {
        // Еда по субботам: с 19.10 — 2 000. Старая часть (последняя суббота 17.10) ещё в списке, в итог не идёт.
        val food = base.rules.single { it.id == 3L }
        val weekly = base.apply(base.updateRule(food, food.copy(amount = rub(2_000)), from = d("2026-10-19")))
        val expenses = weekly.plan(today).sections[1]
        assertEquals(3, expenses.rules.size)
        assertEquals(rub(20_000) + Money(869_643), expenses.monthly)
        // Кредит: с 20.10 — 22 000. Новая часть с 15.11 (позже месяца) — в итоге она, а не старая.
        val loanSplit = base.apply(base.updateRule(loan, loan.copy(amount = rub(22_000)), from = d("2026-10-20")))
        assertEquals(rub(22_000) + Money(434_821), loanSplit.plan(today).sections[1].monthly)
    }

    @Test
    fun splitYearlyRenamedAndEveryNCountedOnce() {
        val expenses = { b: Budget -> b.plan(today).sections[1].monthly }
        // Ежегодная страховка 12 000 (01.11) → 24 000 с 02.11: новая часть через год — в итоге она одна.
        val insurance = base.apply(base.addRule(rule(0, FOOD, rub(12_000), Schedule.Yearly(11, 1), "2026-11-01")))
        val ins = insurance.rules.last()
        val yearly = insurance.apply(insurance.updateRule(ins, ins.copy(amount = rub(24_000)), from = d("2026-11-02")))
        assertEquals(rub(20_000) + Money(434_821) + rub(2_000), expenses(yearly))
        // Новое название с 19.10 — та же статья, считается один раз.
        val food = base.rules.single { it.id == 3L }
        val renamed = base.apply(base.updateRule(food, food.copy(amount = rub(2_000), title = "Продукты"), from = d("2026-10-19")))
        assertEquals(rub(20_000) + Money(869_643), expenses(renamed))
        // «Каждые 45 дней» с 10.10, с сегодня (12.10) — 3 000: старая часть закончилась, новая с 24.11 — в итоге.
        val every = base.apply(base.addRule(rule(0, FOOD, rub(2_000), Schedule.EveryNDays(45), "2026-10-10")))
        val ev = every.rules.last()
        val split = every.apply(every.updateRule(ev, ev.copy(amount = rub(3_000)), from = today))
        assertEquals(rub(20_000) + Money(434_821) + Money(202_917), expenses(split))
    }

    @Test
    fun ruleWithoutOccurrencesIsFinished() {
        val empty = rule(9, FOOD, rub(1_000), Schedule.MonthlyOnDay(20), "2026-10-12").copy(end = RuleEnd.OnDate(d("2026-10-15")))
        assertTrue(empty.isFinished(today))
    }

    @Test
    fun previewNextDatesAndTotal() {
        val p = loan.preview(today)
        assertEquals(listOf("2026-10-15", "2026-11-15", "2026-12-15", "2027-01-15", "2027-02-15"), p.next.map { it.toString() })
        assertNull(p.total, "без конца")
        val count = loan.copy(end = RuleEnd.AfterCount(42)).preview(today)
        assertEquals(42, count.total)
    }

    // ——— Разделы и статьи ———

    @Test
    fun addSectionAndCategories() {
        val withSection = roundTrip(base.addSection(" Дети ", SectionKind.EXPENSE))
        val section = withSection.sections.last()
        assertTrue(section.id >= TimeIds.FIRST)
        assertEquals("Дети", section.name)
        val withCategory = roundTrip(withSection.addCategory(section.id, "Секция"), withSection)
        val c = withCategory.categories.last()
        assertTrue(c.id >= TimeIds.FIRST && c.id != section.id)
        assertEquals(section.id, c.sectionId)
        val withSub = roundTrip(withCategory.addCategory(0, "Плавание", parentId = c.id), withCategory)
        val sub = withSub.categories.last()
        assertEquals(c.id, sub.parentId)
        assertEquals(section.id, sub.sectionId, "подкатегория — в разделе своей статьи")
        assertFailsWith<IllegalArgumentException> { withSub.addCategory(0, "Глубже", parentId = sub.id) }
    }

    @Test
    fun renameIconColorArchive() {
        val after = roundTrip(base.updateCategory(FOOD, "Продукты", "shopping_cart", 0xFF3F6FB5))
        val c = after.category(FOOD)
        assertEquals("Продукты", c.name)
        assertEquals("shopping_cart", c.icon)
        assertTrue(roundTrip(base.setArchived(FOOD, true)).category(FOOD).archived)
    }

    @Test
    fun moveCategoryOnlyWithinSameKind() {
        val two = base.apply(base.addSection("Повседневные", SectionKind.EXPENSE))
        val daily = two.sections.last().id
        val withSub = two.apply(two.addCategory(0, "Кофе", parentId = FOOD))
        val after = roundTrip(withSub.moveCategory(FOOD, daily), withSub)
        assertEquals(daily, after.category(FOOD).sectionId)
        assertEquals(daily, after.categories.single { it.parentId == FOOD }.sectionId, "подкатегория переезжает вместе")
        assertFailsWith<IllegalArgumentException> { withSub.moveCategory(FOOD, 1) }
    }

    @Test
    fun reorderByDragging() {
        val after = roundTrip(base.reorderCategories(listOf(FOOD, LOAN)))
        assertEquals(0, after.category(FOOD).order)
        assertEquals(1, after.category(LOAN).order)
    }

    @Test
    fun deleteCategoryMovesOperations() {
        val withSub = base.apply(base.addCategory(0, "Кофе", parentId = FOOD))
        val sub = withSub.categories.last().id
        val withSubOp = withSub.copy(oneOffs = withSub.oneOffs + OneOff(2, d("2026-10-13"), rub(300), sub, OpStatus.PLAN, rub(300)))
        assertEquals(3, withSubOp.usage(FOOD), "правило еды, покупка 20.10 и кофе 13.10")
        assertTrue(withSubOp.moveTargets(FOOD).none { it.id == FOOD || it.id == sub })
        assertFailsWith<IllegalArgumentException> { withSubOp.deleteCategory(FOOD, null) }
        assertFailsWith<IllegalArgumentException> { withSubOp.deleteCategory(FOOD, SALARY) }
        val after = roundTrip(withSubOp.deleteCategory(FOOD, LOAN), withSubOp)
        assertTrue(after.categories.none { it.id == FOOD || it.id == sub })
        assertTrue(after.rules.single { it.id == 3L }.categoryId == LOAN)
        assertTrue(after.oneOffs.all { it.categoryId == LOAN })
        // Остаток не меняется: и еда, и кредит — расходы.
        assertEquals(forecast(withSubOp).balanceOn(d("2027-01-31")), forecast(after).balanceOn(d("2027-01-31")))
        assertTrue(forecast(after).operations.none { it.source == OperationSource.ONE_OFF && it.categoryId != LOAN })
    }

    @Test
    fun deleteOnlyEmptySection() {
        assertFalse(base.canDeleteSection(2))
        assertFailsWith<IllegalArgumentException> { base.deleteSection(2) }
        val withEmpty = base.apply(base.addSection("Пустой", SectionKind.EXPENSE))
        assertTrue(roundTrip(withEmpty.deleteSection(3), withEmpty).sections.none { it.id == 3L })
    }
}
