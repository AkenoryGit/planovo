package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Norms
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.monthSteps
import com.akenory.planovo.core.calc.norms
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.putToCushion
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.edit.setOwnCushion
import com.akenory.planovo.core.model.Schedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Нормы подушки и шагов от трат и дохода (этап 20).
class NormsTest {
    private val today = d("2026-10-20")

    /** Траты 45 тыс. в месяц (еда 35 + кредит 10), доход 90 тыс. */
    private val budget = TestData.budget("2026-10-01", rub(50_000)).copy(
        rules = listOf(
            rule(1, SALARY, rub(90_000), Schedule.MonthlyOnDay(10), "2026-01-10"),
            rule(2, LOAN, rub(10_000), Schedule.MonthlyOnDay(15), "2026-01-15"),
            rule(3, FOOD, rub(35_000), Schedule.MonthlyOnDay(1), "2026-01-01"),
        ),
    )

    @Test
    fun cushionFromSpendStepFromIncome() {
        val n = budget.norms(today)
        assertEquals(rub(45_000), n.spend)
        assertEquals(rub(90_000), n.income)
        // Полмесяца трат ≈ 23 тыс. (как в таблице плана), 3 и 6 месяцев.
        assertEquals(rub(23_000), n.one)
        assertEquals(rub(140_000), n.threeFirst)
        assertEquals(rub(270_000), n.three)
        // Шаг — 10 % дохода, кратно 5 тыс.
        assertEquals(rub(10_000), n.step)
        assertFalse(n.own)
    }

    @Test
    fun recalculatedOncePerQuarter() {
        // Повысили еду в ноябре — норма этого квартала уже учитывает, но не прыгает каждый день: квартал тот же.
        val q = Norms.quarter(today)
        assertEquals(10, q.month)
        assertEquals(budget.norms(today), budget.norms(d("2026-12-31")))
        assertTrue(budget.norms(d("2027-01-02")).spend > Money.ZERO)
    }

    @Test
    fun ownSumsNotBelowCalculated() {
        val low = budget.apply(budget.setOwnCushion(rub(10_000), rub(100_000)))
        assertEquals(rub(23_000), low.norms(today).one, "своя ниже расчётной — действует расчётная")
        assertEquals(rub(270_000), low.norms(today).three)
        val high = budget.apply(budget.setOwnCushion(rub(100_000), rub(1_100_000)))
        assertEquals(rub(100_000), high.norms(today).one)
        assertEquals(rub(1_100_000), high.norms(today).three)
        assertTrue(high.norms(today).own)
    }

    @Test
    fun rankOneAtHalfMonthOfSpend() {
        val b = budget.apply(budget.setCushion(rub(23_000), today))
        val p = b.path(today, b.goals(today))
        assertEquals(1, p.reached)
        assertEquals(1, p.levelUp)
        // Пустой бюджет — прежние нормы.
        val empty = TestData.budget("2026-10-01", rub(0))
        assertEquals(Norms.LEGACY.one, empty.norms(today).one)
    }
}

class MonthStepsTest {
    @Test
    fun stepsSinceFirstOfMonth() {
        val today = d("2026-12-20")
        val b = TestData.budget("2026-11-01", rub(50_000)).copy(
            rules = listOf(
                rule(1, SALARY, rub(90_000), Schedule.MonthlyOnDay(10), "2026-01-10"),
                rule(3, FOOD, rub(35_000), Schedule.MonthlyOnDay(1), "2026-01-01"),
            ),
        )
        // Подушка 5 тыс. на 1-е и 13 тыс. сейчас (норма 18 тыс., шаг 10 тыс.): за месяц — шаг.
        val withCushion = b.apply(b.setCushion(rub(5_000), d("2026-11-30"))).let { it.apply(it.putToCushion(rub(8_000), d("2026-12-15"))) }
        val n = withCushion.monthSteps(today)
        assertTrue(n in 1..2, "шагов за месяц: $n")
        assertEquals(0, b.monthSteps(today))
    }
}
