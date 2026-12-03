package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Advice
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.PathFocus
import com.akenory.planovo.core.calc.advices
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Советы (этап 18) на выдуманном бюджете: два кредита, еда, зарплата.
class AdviceTest {
    private val today = d("2026-10-20")
    private val CAR = 22L

    private val budget = TestData.budget("2026-06-01", rub(200_000)).let { b ->
        b.copy(
            categories = b.categories + Category(CAR, 2, "Кредит на машину"),
            rules = listOf(
                rule(1, SALARY, rub(120_000), Schedule.MonthlyOnDay(10), "2026-01-10"),
                rule(2, LOAN, rub(10_000), Schedule.MonthlyOnDay(15), "2026-01-15", RuleEnd.OnDate(d("2026-12-15"))),
                rule(3, FOOD, rub(40_000), Schedule.MonthlyOnDay(1), "2026-01-01"),
                rule(4, CAR, rub(15_000), Schedule.MonthlyOnDay(5), "2026-01-05"),
            ),
            debts = listOf(
                Debt(1, LOAN, rub(19_500), today, rate = 1_500),
                Debt(2, CAR, rub(300_000), today, rate = 2_400),
            ),
            // Еду отмечали три месяца подряд — больше плана.
            edits = listOf(
                OccurrenceEdit(3, d("2026-07-01"), newAmount = rub(43_000), status = OpStatus.FACT),
                OccurrenceEdit(3, d("2026-08-01"), newAmount = rub(45_000), status = OpStatus.FACT),
                OccurrenceEdit(3, d("2026-09-01"), newAmount = rub(47_000), status = OpStatus.FACT),
            ),
        )
    }

    private fun Forecast.all(hidden: Set<String> = emptySet()) =
        budget.goals(today).let { g -> advices(g, budget.path(today, g), hidden) }

    @Test
    fun freedPaymentGoesToTheDearestLoan() {
        val a = Forecast(budget, today).all()
        assertTrue(a.items.size <= 2)
        val freed = a.items.first() as Advice.Freed
        assertEquals("Кредит", freed.from.name)
        assertEquals(CAR, freed.to.debt.categoryId)
        assertEquals(rub(10_000), freed.freed)
        assertEquals(d("2027-01-05"), freed.freeFrom)
        assertTrue(freed.monthsEarlier > 0)
        assertTrue(freed.saved > Money.ZERO)

        // Одно касание — регулярная «Освободившийся платёж» в статье машины; после неё совет пропадает.
        val after = budget.apply(freed.change)
        val added = after.rules.single { it.title == "Освободившийся платёж" }
        assertEquals(CAR, added.categoryId)
        assertEquals(d("2027-01-05"), added.start)
        val again = Forecast(after, today).let { f -> after.goals(today).let { g -> f.advices(g, after.path(today, g)) } }
        assertTrue(again.items.none { it is Advice.Freed })
    }

    @Test
    fun cushionFirstWhenThereIsNone() {
        val a = Forecast(budget, today).all(hidden = setOf("freed:1"))
        assertEquals(PathFocus.CUSHION, a.focus)
        val c = a.items.first() as Advice.Cushion
        assertEquals(budget.goals(today).norms.one, c.need)
        assertTrue(c.need < rub(100_000), "норма от трат, а не прежние 100 тыс.")
        assertTrue(c.pace.perMonth > Money.ZERO)

        // Подушка есть — совета про неё нет.
        val withCushion = budget.apply(budget.setCushion(rub(100_000), today))
        val b = Forecast(withCushion, today).let { f -> withCushion.goals(today).let { g -> f.advices(g, withCushion.path(today, g), setOf("freed:1")) } }
        assertTrue(b.items.none { it is Advice.Cushion })
    }

    @Test
    fun overspendThreeMonthsInARowWithNumbers() {
        val a = Forecast(budget, today).all(hidden = setOf("freed:1", "cushion:2026-10"))
        val o = a.items.single() as Advice.Overspend
        assertEquals("over:$FOOD:2026-9", o.id)
        assertEquals("Еда домой", o.name)
        assertEquals(listOf(rub(43_000), rub(45_000), rub(47_000)), o.months.map { it.second })
        assertEquals(rub(40_000), o.plan)
        assertEquals(rub(43_500), o.keep)
        assertEquals(rub(47_000), o.realistic)
        assertNotNull(o.rule)

        val changed = budget.apply(o.change(budget, o.realistic, d("2026-11-01"))!!)
        val food = Forecast(changed, today).operations.first { it.categoryId == FOOD && it.date == d("2026-11-01") }
        assertEquals(rub(47_000), food.amount)

        // Кредиты — не перерасход; в плане — не совет.
        val inPlan = budget.copy(edits = emptyList())
        val b = Forecast(inPlan, today).let { f -> inPlan.goals(today).let { g -> f.advices(g, inPlan.path(today, g), setOf("freed:1", "cushion:2026-10")) } }
        assertTrue(b.items.isEmpty())
    }

    @Test
    fun debtShareIsPaymentsOfIncome() {
        val a = Forecast(budget, today).all()
        val s = assertNotNull(a.debtShare)
        // 30 дней вперёд: зарплата 120 000, платежи 10 000 + 15 000.
        assertEquals(rub(120_000), s.income)
        assertEquals(rub(25_000), s.payments)
        assertEquals(21, s.percent)
        assertTrue(s.comfortable)

        val noDebts = budget.copy(debts = emptyList())
        val b = Forecast(noDebts, today).let { f -> noDebts.goals(today).let { g -> f.advices(g, noDebts.path(today, g)) } }
        assertNull(b.debtShare)
    }
}
