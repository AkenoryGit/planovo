package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.doneOn
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// «Прошло раньше срока» (04.12): отметили 10-го числа трату 4-го — переносим на сегодня.
class EarlyDoneTest {
    private val today = d("2026-12-04")
    private val base: Budget = TestData.budget("2026-11-01", rub(100_000)).copy(
        rules = listOf(
            rule(1, SALARY, rub(120_000), Schedule.MonthlyOnDay(20), "2026-01-20"),
            rule(2, FOOD, rub(5_000), Schedule.MonthlyOnDay(10), "2026-01-10"),
        ),
        oneOffs = listOf(OneOff(7, d("2026-12-10"), rub(3_000), FOOD)),
    )

    private fun Budget.ops(): List<Operation> = Forecast(this, today).operations

    private fun Budget.food(date: String): Operation = ops().single { it.categoryId == FOOD && it.date == d(date) && it.sourceId == 2L }

    @Test
    fun onlyThisTimeMovesToToday() {
        val b = base.apply(base.doneOn(base.food("2026-12-10"), today))
        val ops = b.ops().filter { it.categoryId == FOOD && it.sourceId == 2L }
        val now = ops.single { it.date == today }
        assertEquals(OpStatus.FACT, now.status)
        assertTrue(ops.none { it.date == d("2026-12-10") })
        // Январь — по расписанию.
        assertTrue(ops.any { it.date == d("2027-01-10") && it.status == OpStatus.PLAN })
    }

    @Test
    fun allFollowingShiftToTheSameDay() {
        val b = base.apply(base.doneOn(base.food("2026-12-10"), today, all = true))
        val ops = b.ops().filter { it.categoryId == FOOD && it.source == OperationSource.RULE }
        assertEquals(OpStatus.FACT, ops.single { it.date == today }.status)
        assertTrue(ops.any { it.date == d("2027-01-04") && it.status == OpStatus.PLAN })
        assertTrue(ops.none { it.date == d("2027-01-10") })
    }

    @Test
    fun oneOffMovesToToday() {
        val op = base.ops().single { it.date == d("2026-12-10") && it.sourceId == 7L }
        val b = base.apply(base.doneOn(op, today))
        val moved = b.oneOffs.single { it.id == 7L }
        assertEquals(today, moved.date)
        assertEquals(OpStatus.FACT, moved.status)
    }
}
