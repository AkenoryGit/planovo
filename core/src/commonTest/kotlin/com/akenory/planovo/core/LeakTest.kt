package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.LeakGoal
import com.akenory.planovo.core.calc.NextTask
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.leaks
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.edit.takeFromCushion
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.CushionReason
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Личный разбор (этап 23): Паша часто ходит в кафе, а из подушки взяли на ремонт — совет «тратить меньше».
class LeakTest {
    private val today = d("2026-10-20")
    private val CAFE = 30L
    private val SHOP = 31L

    private fun spends(cat: Long, from: Long, amount: Money, count: Int): List<OneOff> =
        (0 until count).map { i -> OneOff(from + i, d("2026-07-25").plusDays(i * 7), amount, cat, OpStatus.FACT) }

    private val base: Budget = TestData.budget("2026-06-01", rub(200_000)).let { b ->
        b.copy(
            path = com.akenory.planovo.core.model.PathState(cushionOne = rub(100_000), cushionThree = rub(1_100_000)),
            categories = b.categories + Category(CAFE, 2, "Кафе") + Category(SHOP, 2, "Продукты"),
            rules = listOf(
                rule(1, SALARY, rub(120_000), Schedule.MonthlyOnDay(10), "2026-01-10"),
                rule(3, FOOD, rub(40_000), Schedule.MonthlyOnDay(1), "2026-01-01"),
            ),
            // Кафе — раз в неделю по 1 500 ₽ (≈ 6 500 ₽ в месяц), продукты — обязательное, не советуем.
            oneOffs = spends(CAFE, 100, rub(1_500), 12) + spends(SHOP, 200, rub(3_000), 12),
        )
    }

    private val withCushion: Budget = base.apply(base.setCushion(rub(100_000), d("2026-07-01")))
    private val budget: Budget = withCushion.apply(withCushion.takeFromCushion(rub(71_000), d("2026-10-01"), CushionReason.BREAKDOWN))

    @Test
    fun cafeSpeedsUpReturningTheCushion() {
        val goals = budget.goals(today)
        val path = budget.path(today, goals)
        assertEquals(NextTask.Kind.RETURN_TAKEN, path.task?.kind)
        val leaks = Forecast(budget, today).leaks(goals, path)
        assertEquals(listOf(CAFE), leaks.map { it.categoryId })
        val l = leaks.single()
        assertEquals(LeakGoal.CUSHION, l.goal)
        assertTrue(l.cut >= rub(1_500) && l.cut <= rub(2_500), "срезать ≈ 30 %: ${l.cut}")
        // Возврат по плану — отложенные «В подушку» в будущем.
        val after = budget.apply(l.change)
        assertTrue(after.cushionMoves.size > budget.cushionMoves.size)
        assertTrue(after.cushionMoves.filter { it.date > today }.all { it.amount < Money.ZERO })
    }

    @Test
    fun hiddenLeakIsNotShownAgain() {
        val goals = budget.goals(today)
        val path = budget.path(today, goals)
        val f = Forecast(budget, today)
        val id = assertNotNull(f.leaks(goals, path).firstOrNull()).id
        assertTrue(f.leaks(goals, path, setOf(id)).isEmpty())
    }
}
