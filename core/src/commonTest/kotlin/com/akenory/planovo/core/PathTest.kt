package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.EarlyMode
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.PathFocus
import com.akenory.planovo.core.calc.PathTask
import com.akenory.planovo.core.calc.annuity
import com.akenory.planovo.core.calc.cushionOn
import com.akenory.planovo.core.calc.earlyEffect
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.loansView
import com.akenory.planovo.core.calc.newLoan
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.calc.similarLoanPayment
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.putToCushion
import com.akenory.planovo.core.edit.reachRank
import com.akenory.planovo.core.edit.returnPlan
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.calc.NextTask
import com.akenory.planovo.core.edit.suggestReturn
import com.akenory.planovo.core.edit.takeFromCushion
import com.akenory.planovo.core.edit.thinkFirst
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.CushionReason
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.records
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// «Путь» и «Кредиты» (этапы 15б и 17) на маленьком выдуманном бюджете.
class PathTest {
    private val today = d("2026-10-20")

    private val budget = TestData.budget("2026-10-01", rub(200_000)).copy(
        // Прежние нормы (100 тыс. и 1,1 млн) — своими суммами; расчёт от трат — в NormsTest.
        path = com.akenory.planovo.core.model.PathState(cushionOne = rub(100_000), cushionThree = rub(1_100_000)),
        rules = listOf(
            rule(1, SALARY, rub(120_000), Schedule.MonthlyOnDay(10), "2026-01-10"),
            rule(2, LOAN, rub(10_000), Schedule.MonthlyOnDay(15), "2026-01-15", RuleEnd.OnDate(d("2027-03-15"))),
            rule(3, FOOD, rub(40_000), Schedule.MonthlyOnDay(1), "2026-01-01"),
        ),
    )

    @Test
    fun ranksFollowTheLadderAndAreKept() {
        // Подушки нет — ранг 0, фокус — подушка, шаги кубиками.
        val p0 = budget.path(today)
        assertEquals(0, p0.rank)
        assertEquals(PathFocus.CUSHION, p0.focus)
        assertEquals("Ранг 0 из 10 · Новичок", p0.title)
        assertNotNull(p0.steps)

        // Подушка 100 тыс. — можно праздновать ранг 1.
        val b1 = budget.apply(budget.setCushion(rub(100_000), today))
        val p1 = b1.path(today)
        assertEquals(1, p1.reached)
        assertEquals(1, p1.levelUp)
        val ranked = b1.apply(b1.reachRank(1, today))
        assertEquals(1, ranked.path(today).rank)
        assertNull(ranked.path(today).levelUp)

        // Взяли из подушки — ранг остаётся, рост на паузе: «вернуть подушку».
        val took = ranked.apply(ranked.takeFromCushion(rub(30_000), d("2026-10-21"), CushionReason.BREAKDOWN))
        val later = took.path(d("2026-10-22"))
        assertEquals(1, later.rank)
        assertTrue(later.paused)
        assertEquals(PathTask.ReturnCushion(rub(30_000)), later.tasks.single())
        assertTrue(later.stepLine!!.startsWith("Рост на паузе"))
        assertTrue(later.victories.any { it.title.startsWith("Подушка сработала") })
        assertEquals(rub(70_000), took.cushionOn(d("2026-10-22")))
    }

    @Test
    fun cushionMovesChangeCardsButNotIncomeOrExpense() {
        val b = budget.apply(budget.setCushion(rub(100_000), today))
        val took = b.apply(b.takeFromCushion(rub(30_000), d("2026-10-21"), CushionReason.HEALTH))
        val before = Forecast(b, today)
        val after = Forecast(took, today)
        val day = d("2026-10-21")
        assertEquals(before.balanceOn(day)!! + rub(30_000), after.balanceOn(day))
        assertEquals(before.day(day)!!.income, after.day(day)!!.income)
        assertEquals(before.day(day)!!.expense, after.day(day)!!.expense)
        assertEquals(OperationSource.CUSHION, after.operationsOn(day).single().source)

        // Темп возврата: число — день зарплаты, остаток не ниже минимума, возврат — разовыми «В подушку».
        val pace = assertNotNull(Forecast(took, today).suggestReturn(rub(30_000)))
        assertEquals(10, pace.day)
        val planned = took.apply(took.returnPlan(rub(30_000), pace))
        assertEquals(rub(100_000), planned.cushionOn(pace.until))
        // Вернули целиком — пауза снята.
        val ranked = planned.apply(planned.reachRank(1, today))
        assertTrue(ranked.path(pace.until).tasks.isEmpty())

        // Положить и отменить — одной правкой.
        val put = b.putToCushion(rub(5_000), day)
        assertEquals(b, b.apply(put).apply(b.inverse(put)))
    }

    @Test
    fun wantToBuyWaitsInPurchases() {
        val c = budget.thinkFirst("Телевизор", rub(60_000), FOOD, today)
        val p = budget.apply(c).purchases.single()
        assertEquals(PurchaseStatus.WANT, p.status)
        assertEquals(d("2026-10-27"), p.desiredDate)
    }

    @Test
    fun loansOverpayAndEarlyPayment() {
        assertEquals(Money(1_066_185), annuity(rub(120_000), 1_200, 12))
        assertEquals(rub(10_000), annuity(rub(120_000), 0, 12))

        val b = budget.apply(budget.saveDebt(LOAN, rub(48_000), today, 2_400, DebtKind.LOAN))
        val g = b.goals(today)
        val view = g.loansView()
        assertEquals(rub(48_000), view.owe)
        val loan = view.loans.single()
        // Платежи после сегодня: 15.11 … 15.03 — пять по 10 000, остаток 48 000 → переплата 2 000.
        assertEquals(rub(2_000), loan.overpay)
        assertTrue(loan.first)

        val term = assertNotNull(earlyEffect(loan.plan, rub(20_000), EarlyMode.TERM))
        assertTrue(term.monthsEarlier >= 2)
        assertTrue(term.saved > Money.ZERO)
        val pay = assertNotNull(earlyEffect(loan.plan, rub(20_000), EarlyMode.PAYMENT))
        assertTrue(pay.newPayment!! < rub(10_000))
    }

    @Test
    fun newLoanFindsDuplicateAndCreatesEverythingInOneChange() {
        // Платёж 10 000 ₽ 15-го уже в плане — «Похоже, платёж уже в плане».
        assertEquals(2L, budget.similarLoanPayment(rub(10_050), 15)?.id)
        assertNull(budget.similarLoanPayment(rub(12_000), 15))

        val c = budget.newLoan(
            name = "Кредит на мебель", kind = DebtKind.LOAN, balance = rub(90_000), balanceDate = d("2026-10-05"),
            rate = 1_990, payment = annuity(rub(90_000), 1_990, 12), firstPayment = d("2026-11-05"), months = 12,
            amount = rub(90_000), issued = d("2026-10-05"),
        )
        val after = budget.apply(c)
        val debt = after.debts.single()
        assertEquals("Кредит на мебель", after.category(debt.categoryId).name)
        assertEquals(RuleEnd.AfterCount(12), after.rules.single { it.categoryId == debt.categoryId }.end)
        assertEquals(budget, after.apply(budget.inverse(c)))
        // Кредит закрывается последним платежом плана.
        assertEquals(d("2027-10-05"), after.goals(today).debts.single().payoff)
    }

    @Test
    fun version3TravelsInChangesAndFiles() {
        val b = budget.apply(budget.setCushion(rub(100_000), today))
        val c = b.takeFromCushion(rub(10_000), today, CushionReason.ESSENTIAL, "холодильник") + b.reachRank(1, today)
        val text = ChangeCodec.encode(c)
        assertTrue(text.contains("\"v\":3"))
        assertEquals(c, ChangeCodec.decode(text))
        val keys = c.records(b).keys
        assertTrue(RecordKey.PATH in keys)
        assertTrue(keys.any { it.startsWith("cushionMove:") })

        val full = b.apply(c)
        val file = PlanovoFile.encode(full)
        assertEquals(full.cushionMoves, PlanovoFile.decode(file).cushionMoves)
        assertEquals(full.path, PlanovoFile.decode(file).path)
        assertEquals(3, PlanovoFile.versionFor(full))
        assertEquals(1, PlanovoFile.versionFor(budget.copy(path = com.akenory.planovo.core.model.PathState())))
    }

    @Test
    fun nextTaskReturnsTakenCushion() {
        // Новичок с подушкой 100 тыс.: взяли 71 тыс. на ремонт машины — ближайшая задача «вернуть взятое».
        val b = budget.apply(budget.setCushion(rub(100_000), today))
        val took = b.apply(b.takeFromCushion(rub(71_000), d("2026-10-21"), CushionReason.BREAKDOWN))
        val t = assertNotNull(took.path(d("2026-10-22")).task)
        assertEquals(NextTask.Kind.RETURN_TAKEN, t.kind)
        assertEquals(rub(71_000), t.goal)
        assertEquals(0f, t.progress)
        // Вернули 21 тыс. — задача та же, прогресс растёт.
        val back = took.apply(took.putToCushion(rub(21_000), d("2026-10-25")))
        val t2 = assertNotNull(back.path(d("2026-10-26")).task)
        assertEquals(NextTask.Kind.RETURN_TAKEN, t2.kind)
        assertEquals(rub(21_000), t2.have)
        // Вернули всё — задача снова «шаг к рангу».
        val all = back.apply(back.putToCushion(rub(50_000), d("2026-10-27")))
        assertTrue(all.path(d("2026-10-28")).task?.kind != NextTask.Kind.RETURN_TAKEN)
    }

    @Test
    fun grownNormIsALastStepNotAPause() {
        // Ранг 1 получен в октябре с подушкой 100 тыс.; с января траты выросли (аренда 300 тыс.) — норма выросла.
        // Ранг держится по норме октября: паузы нет, а пополнение до новой нормы — последний шаг к следующему рангу.
        val rent = rule(9, FOOD, rub(300_000), Schedule.MonthlyOnDay(2), "2027-01-02")
        val base = budget.copy(rules = budget.rules + rent)
        val withCushion = base.apply(base.setCushion(rub(100_000), today))
        val ranked = withCushion.apply(withCushion.reachRank(1, today))
        val p = ranked.path(d("2027-01-15"))
        assertEquals(1, p.rank)
        assertTrue(p.tasks.none { it is PathTask.ReturnCushion }, "рост трат — не пауза")
        val up = assertNotNull(p.topUp)
        assertTrue(up > Money.ZERO)
        assertEquals(p.norms.one, rub(100_000) + up)
        // Пополнение — тоже шаг: на главной, «Пути» и у друзей одно и то же число шагов (этап 25).
        assertEquals((p.steps?.total ?: 0) + 1, p.stepsTotal)
        p.task?.stepTotal?.let { assertEquals(p.stepsTotal, it) }
    }
}
