package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.BalancePoint
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.PurchaseAvailability
import com.akenory.planovo.core.calc.bottom
import com.akenory.planovo.core.calc.extraSpending
import com.akenory.planovo.core.calc.firstBelowLimit
import com.akenory.planovo.core.calc.firstBelowMinimum
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.calc.planFact
import com.akenory.planovo.core.calc.purchaseAvailability
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Settings
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Три примера, посчитанные вручную (ТЗ 13: дно, «можно сверх плана», «можно купить с»). */
class ForecastTest {

    private val saturday = Schedule.Weekly(setOf(DayOfWeek.SATURDAY))

    // Пример 1. Старт 05.10.2026 с 10 000 ₽. Зарплата 50 000 10-го, кредит 20 000 15-го, еда 5 000 по субботам.
    // 10.10 (сб): +50 000 −5 000 → 55 000; 15.10: 35 000; 17.10: 30 000; 24.10: 25 000; 31.10: 20 000;
    // 07.11: 15 000; 10.11: 65 000; 14.11: 60 000; 15.11: 40 000; 21.11: 35 000; 28.11: 30 000.
    private fun example1(minimum: Money = Money.ZERO) = Forecast(
        TestData.budget(
            "2026-10-05", rub(10_000),
            rules = listOf(
                rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
                rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
                rule(3, FOOD, rub(5_000), saturday, "2026-10-10"),
            ),
        ).copy(settings = Settings(minimum = minimum)),
        today = d("2026-10-06"),
        horizonEnd = d("2026-11-30"),
    )

    @Test
    fun example1Balances() {
        val f = example1()
        assertEquals(rub(10_000), f.balanceOn(d("2026-10-05")))
        assertEquals(rub(10_000), f.balanceOn(d("2026-10-09")))
        assertEquals(rub(55_000), f.balanceOn(d("2026-10-10")))
        assertEquals(rub(35_000), f.balanceOn(d("2026-10-15")))
        assertEquals(rub(20_000), f.balanceOn(d("2026-10-31")))
        assertEquals(rub(15_000), f.balanceOn(d("2026-11-07")))
        assertEquals(rub(65_000), f.balanceOn(d("2026-11-10")))
        assertEquals(rub(30_000), f.balanceOn(d("2026-11-30")))
        assertNull(f.balanceOn(d("2026-10-04")))
        assertNull(f.balanceOn(d("2026-12-01")))
        assertEquals(57, f.days.size)
    }

    @Test
    fun example1Indicators() {
        val f = example1()
        assertEquals(BalancePoint(d("2026-10-06"), rub(10_000)), f.bottom())
        assertEquals(BalancePoint(d("2026-11-07"), rub(15_000)), f.bottom(from = d("2026-10-10")))
        assertEquals(rub(10_000), f.extraSpending()?.amount)
        assertNull(f.firstBelowMinimum())
        // 25 000: с 10.11 минимум до конца — 30 000, хватает; раньше дно 15 000 (07.11).
        assertEquals(PurchaseAvailability.From(d("2026-11-10")), f.purchaseAvailability(rub(25_000)))
        // Желаемая дата позже — ответ не раньше неё.
        assertEquals(PurchaseAvailability.From(d("2026-11-20")), f.purchaseAvailability(rub(25_000), d("2026-11-20")))
        // 5 000 можно уже сегодня.
        assertEquals(PurchaseAvailability.From(d("2026-10-06")), f.purchaseAvailability(rub(5_000)))
        // 40 000 до конца горизонта не набирается: последний остаток 30 000.
        assertEquals(PurchaseAvailability.NotEnough(rub(10_000)), f.purchaseAvailability(rub(40_000)))
    }

    @Test
    fun example1WithMinimum() {
        val f = example1(minimum = rub(12_000))
        val extra = f.extraSpending()!!
        assertEquals(rub(-2_000), extra.amount)
        assertFalse(extra.allowed)
        assertEquals(BalancePoint(d("2026-10-06"), rub(10_000)), f.firstBelowMinimum())
        // Минимум 12 000: с 10.11 остаток не ниже 30 000 → покупка до 18 000.
        assertEquals(PurchaseAvailability.From(d("2026-11-10")), f.purchaseAvailability(rub(18_000)))
        assertEquals(PurchaseAvailability.NotEnough(rub(1_000)), f.purchaseAvailability(rub(19_000)))
    }

    // Пример 2. Живём в долг: старт −200 000, лимит кредиток 230 000.
    // Кредит 20 000 10-го, зарплата 15 000 25-го. 10.10: −220 000; 25.10: −205 000; 10.11: −225 000;
    // 25.11: −210 000; 10.12: −230 000; 25.12: −215 000; 10.01: −235 000 (ниже лимита); 25.01: −220 000.
    private fun example2() = Forecast(
        TestData.budget(
            "2026-10-05", rub(-200_000), creditLimit = rub(230_000),
            rules = listOf(
                rule(1, LOAN, rub(20_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
                rule(2, SALARY, rub(15_000), Schedule.MonthlyOnDay(25), "2026-10-25"),
            ),
        ),
        today = d("2026-10-08"),
        horizonEnd = d("2027-01-31"),
    )

    @Test
    fun example2DebtAndLimit() {
        val f = example2()
        assertEquals(rub(-230_000), f.balanceOn(d("2026-12-10")))
        assertEquals(BalancePoint(d("2027-01-10"), rub(-235_000)), f.bottom())
        // Ровно −230 000 — ещё не ниже лимита.
        assertEquals(BalancePoint(d("2027-01-10"), rub(-235_000)), f.firstBelowLimit())
        assertEquals(BalancePoint(d("2026-10-08"), rub(-200_000)), f.firstBelowMinimum())
        assertEquals(rub(-235_000), f.extraSpending()?.amount)
        assertEquals(PurchaseAvailability.NotEnough(rub(221_000)), f.purchaseAvailability(rub(1_000)))
    }

    // Пример 3. Факт, пропуск, разовые, корректировка, операции до старта.
    // Старт 05.10 с 1 000. Разовые «еда»: 01.10 −100 и 05.10 −200 (до старта/в день старта — на остаток не влияют),
    // 06.10 −300 → 700. Суббота 10.10: факт 700 вместо 500 → 0. 17.10 пропущено → 0.
    // 20.10 корректировка: по расчёту 0, в банке −250 → −250. 24.10: −750; 31.10: −1 250.
    private fun example3(): Forecast {
        val food = rule(3, FOOD, rub(500), saturday, "2026-10-10")
        val budget = TestData.budget("2026-10-05", rub(1_000), rules = listOf(food)).copy(
            edits = listOf(
                OccurrenceEdit(3, d("2026-10-10"), newAmount = rub(700), status = OpStatus.FACT),
                OccurrenceEdit(3, d("2026-10-17"), status = OpStatus.SKIPPED),
            ),
            oneOffs = listOf(
                OneOff(1, d("2026-10-01"), rub(100), FOOD, OpStatus.FACT),
                OneOff(2, d("2026-10-05"), rub(200), FOOD, OpStatus.FACT),
                OneOff(3, d("2026-10-06"), rub(300), FOOD, OpStatus.FACT),
            ),
            adjustments = listOf(Adjustment(1, d("2026-10-20"), actual = rub(-250), calculated = Money.ZERO)),
        )
        return Forecast(budget, today = d("2026-10-25"), horizonEnd = d("2026-10-31"))
    }

    @Test
    fun example3FactsSkipsAdjustments() {
        val f = example3()
        assertEquals(rub(1_000), f.balanceOn(d("2026-10-05")))
        assertEquals(rub(700), f.balanceOn(d("2026-10-06")))
        assertEquals(rub(0), f.balanceOn(d("2026-10-10")))
        assertEquals(rub(0), f.balanceOn(d("2026-10-17")))
        assertEquals(rub(-250), f.balanceOn(d("2026-10-20")))
        assertEquals(rub(-1_250), f.balanceOn(d("2026-10-31")))
        val adj = f.operationsOn(d("2026-10-20")).single()
        assertEquals(OperationSource.ADJUSTMENT, adj.source)
        assertEquals(rub(-250), adj.effect)
        // 24.10 — план в прошлом: «проверь». Факт и будущее — нет.
        assertTrue(f.operationsOn(d("2026-10-24")).single().needsCheck)
        assertFalse(f.operationsOn(d("2026-10-10")).single().needsCheck)
        assertFalse(f.operationsOn(d("2026-10-31")).single().needsCheck)
    }

    @Test
    fun example3MonthSummaryAndPlanFact() {
        val f = example3()
        val m = f.monthSummary(YearMonth(2026, 10))
        assertEquals(Money.ZERO, m.income)
        // 100 + 200 + 300 + 700 + 500 + 500 (17.10 пропущено)
        assertEquals(rub(2_300), m.expense)
        assertEquals(rub(-250), m.adjustments)
        assertEquals(rub(-2_550), m.net)
        assertEquals(rub(-1_250), m.endBalance)
        assertEquals(BalancePoint(d("2026-10-31"), rub(-1_250)), m.minBalance)
        assertEquals(rub(2_300), m.byCategory[FOOD])
        assertEquals(rub(2_300), m.bySection[2L])

        val pf = f.planFact(YearMonth(2026, 10)).single()
        assertEquals(FOOD, pf.categoryId)
        assertEquals(rub(2_000), pf.plan) // 4 субботы по 500, включая пропущенную
        assertEquals(rub(1_300), pf.fact) // 700 + разовые 100 + 200 + 300
        assertEquals(rub(-700), pf.difference)
    }

    @Test
    fun monthBeforeStartHasNoBalance() {
        val f = example1()
        val sep = f.monthSummary(YearMonth(2026, 9))
        assertNull(sep.endBalance)
        assertNull(sep.minBalance)
        // Октябрь: минимум считается с даты старта.
        assertEquals(BalancePoint(d("2026-10-05"), rub(10_000)), f.monthSummary(YearMonth(2026, 10)).minBalance)
    }

    @Test
    fun defaultHorizonIsEndOfMonth24MonthsAhead() {
        assertEquals(d("2028-10-31"), Forecast.defaultHorizonEnd(d("2026-10-08"), 24))
        val f = Forecast(TestData.budget("2026-10-05", rub(1)), today = d("2026-10-08"))
        assertEquals(d("2028-10-31"), f.horizonEnd)
    }
}
