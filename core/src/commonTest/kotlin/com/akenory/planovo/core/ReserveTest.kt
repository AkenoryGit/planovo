package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.dayOperations
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** «Запас на непредвиденное» (04.12) и пропущенные траты в ленте. */
class ReserveTest {
    private val reserve = TestData.rule(1, FOOD, rub(500), Schedule.Daily, "2026-10-05").copy(reserve = true)
    private val budget = TestData.budget("2026-10-05", rub(10_000), listOf(reserve))

    @Test
    fun pastReserveDaysVanish() {
        val f = Forecast(budget, today = d("2026-10-08"))
        // 5–7 октября прошли без отметки — их нет, деньги остались; 8-е и дальше — в прогнозе.
        assertTrue(f.operationsOn(d("2026-10-07")).isEmpty())
        assertEquals(1, f.operationsOn(d("2026-10-08")).size)
        assertEquals(rub(10_000), f.balanceOn(d("2026-10-07")))
        assertEquals(rub(9_000), f.balanceOn(d("2026-10-09")))
    }

    @Test
    fun markedReserveStays() {
        val f = Forecast(budget, today = d("2026-10-06"))
        val today = f.operationsOn(d("2026-10-06")).single { it.source == OperationSource.RULE }
        val b = budget.apply(budget.setStatus(today, OpStatus.FACT))
        val later = Forecast(b, today = d("2026-10-08"))
        assertEquals(1, later.operationsOn(d("2026-10-06")).size)
        assertEquals(rub(9_500), later.balanceOn(d("2026-10-07")))
    }

    @Test
    fun ordinaryRuleKeepsPastDays() {
        val plain = TestData.budget("2026-10-05", rub(10_000), listOf(reserve.copy(reserve = false)))
        val f = Forecast(plain, today = d("2026-10-08"))
        assertEquals(1, f.operationsOn(d("2026-10-07")).size)
    }

    @Test
    fun skippedIsNotShown() {
        val plain = TestData.budget("2026-10-05", rub(10_000), listOf(reserve.copy(reserve = false)))
        val f = Forecast(plain, today = d("2026-10-05"))
        val op = f.operationsOn(d("2026-10-09")).single()
        val b = plain.apply(plain.setStatus(op, OpStatus.SKIPPED))
        val after = Forecast(b, today = d("2026-10-05"))
        assertTrue(after.dayOperations(d("2026-10-09")).isEmpty())
        assertEquals(1, after.dayOperations(d("2026-10-10")).size)
    }

    @Test
    fun reserveSurvivesFile() {
        val text = PlanovoFile.encode(budget)
        assertTrue(PlanovoFile.decode(text).rules.single().reserve)
    }
}
