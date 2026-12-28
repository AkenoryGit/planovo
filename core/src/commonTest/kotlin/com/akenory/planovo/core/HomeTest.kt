package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.collapseDay
import com.akenory.planovo.core.calc.dayOperations
import com.akenory.planovo.core.calc.home
import com.akenory.planovo.core.calc.upcoming
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Главная и общие правила экранов (ТЗ 5.1, 5.2, 7). */
class HomeTest {

    @Test
    fun zonesByMinimumAndCreditLimit() {
        val b = TestData.budget("2026-10-05", rub(0), creditLimit = rub(230_000))
        assertEquals(Zone.OK, b.zoneOf(rub(1)))
        assertEquals(Zone.OK, b.zoneOf(Money.ZERO))
        assertEquals(Zone.BELOW_MINIMUM, b.zoneOf(Money(-1)))
        assertEquals(Zone.BELOW_MINIMUM, b.zoneOf(rub(-230_000)))
        assertEquals(Zone.BELOW_LIMIT, b.zoneOf(Money(-23_000_001)))
        // Без кредиток любой минус — «денег нет даже в долг».
        val noCards = TestData.budget("2026-10-05", rub(0))
        assertEquals(Zone.BELOW_LIMIT, noCards.zoneOf(Money(-1)))
    }

    private fun op(amount: Long, id: Long, kind: SectionKind = SectionKind.EXPENSE) = Operation(
        date = d("2026-10-10"),
        amount = rub(amount),
        effect = if (kind == SectionKind.INCOME) rub(amount) else rub(-amount),
        categoryId = FOOD,
        kind = kind,
        status = OpStatus.PLAN,
        source = OperationSource.ONE_OFF,
        sourceId = id,
    )

    @Test
    fun shortDayIsNotCollapsed() {
        val ops = listOf(op(100, 1), op(200, 2), op(300, 3), op(400, 4))
        val c = collapseDay(ops, rub(5_000))
        assertFalse(c.isCollapsed)
        assertEquals(ops, c.visible)
    }

    @Test
    fun longDayShowsLargeAndCollapsesRest() {
        // 50 000 крупная; до трёх видимых добираем самыми большими из мелких (300, 200).
        val ops = listOf(op(150, 1), op(50_000, 2), op(300, 3), op(120, 4), op(200, 5), op(100, 6))
        val c = collapseDay(ops, rub(5_000))
        assertTrue(c.isCollapsed)
        assertEquals(listOf(2L, 3L, 5L), c.visible.map { it.sourceId }, "порядок дня сохраняется")
        assertEquals(listOf(1L, 4L, 6L), c.hidden.map { it.sourceId })
        assertEquals(rub(-370), c.hiddenEffect)
    }

    @Test
    fun manyLargeOperationsAreAllVisible() {
        val ops = listOf(op(6_000, 1), op(7_000, 2), op(8_000, 3), op(9_000, 4), op(100, 5), op(50, 6))
        val c = collapseDay(ops, rub(5_000))
        assertEquals(listOf(1L, 2L, 3L, 4L), c.visible.map { it.sourceId })
        assertEquals(2, c.hidden.size)
    }

    @Test
    fun singleHiddenOperationIsShownInstead() {
        // Четыре крупные и одна мелкая: свернуть одну в «ещё 1» — бессмысленно, видны все пять.
        val ops = listOf(op(6_000, 1), op(7_000, 2), op(100, 3), op(8_000, 4), op(9_000, 5))
        assertFalse(collapseDay(ops, rub(5_000)).isCollapsed)
        // Пять мелких: видны три самые большие, две свёрнуты.
        val small = listOf(op(100, 1), op(200, 2), op(300, 3), op(400, 4), op(500, 5))
        assertEquals(listOf(3L, 4L, 5L), collapseDay(small, rub(5_000)).visible.map { it.sourceId })
    }

    // Старт 05.10.2026 (пн) с −100 000 ₽, лимиты 150 000. Зарплата 50 000 10-го,
    // два кредита 15-го (20 000 и 8 000), еда 1 000 каждый день.
    private fun example(today: String = "2026-10-08") = Forecast(
        TestData.budget(
            "2026-10-05", rub(-100_000),
            rules = listOf(
                rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
                rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
                rule(3, LOAN, rub(8_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
                rule(4, FOOD, rub(1_000), Schedule.Daily, "2026-10-06"),
            ),
            creditLimit = rub(150_000),
        ),
        today = d(today),
        horizonEnd = d("2026-11-30"),
    )

    @Test
    fun upcomingGroupsLargePaymentsBySectionAndDay() {
        val lines = example().upcoming(days = 7)
        // 09.10–15.10: зарплата 10-го; 15-го — два кредита одной строкой; еда мельче порога.
        assertEquals(2, lines.size)
        assertEquals(d("2026-10-10"), lines[0].date)
        assertEquals(SALARY, lines[0].single?.categoryId)
        assertEquals(rub(50_000), lines[0].effect)
        assertEquals(d("2026-10-15"), lines[1].date)
        assertEquals(2, lines[1].operations.size)
        assertNull(lines[1].single)
        assertEquals(rub(-28_000), lines[1].effect)
        assertEquals(listOf(rub(20_000), rub(8_000)), lines[1].operations.map { it.amount }, "крупные выше")
    }

    @Test
    fun dayOrderPutsIncomeFirstAndAdjustmentsLast() {
        val f = Forecast(
            example().budget.copy(
                adjustments = listOf(Adjustment(1, d("2026-10-10"), rub(-100_000), rub(-102_000))),
            ),
            today = d("2026-10-08"),
            horizonEnd = d("2026-11-30"),
        )
        val ops = f.dayOperations(d("2026-10-10"))
        assertEquals(listOf(SALARY, FOOD, null), ops.map { it.categoryId })
        assertEquals(OperationSource.ADJUSTMENT, ops.last().source)
    }

    @Test
    fun homeSnapshot() {
        val h = example().home()
        // На картах: 06 и 07 — еда по 1 000 → −102 000; сегодняшняя, 08.10, пока только в плане.
        assertEquals(rub(-102_000), h.balance)
        assertEquals(d("2026-10-05"), h.lastCheck.date)
        assertFalse(h.lastCheck.isAdjustment)
        assertEquals(3, h.lastCheck.daysAgo)
        // Дно: 09.10 −104 000; 10.10 −55 000 … 14.10 −59 000; 15.10 −88 000; … 09.11 −113 000 (до зарплаты).
        val bottom = h.bottom!!
        assertEquals(d("2026-11-09"), bottom.point.date)
        assertEquals(rub(-113_000), bottom.point.balance)
        assertEquals(32, bottom.daysUntil)
        assertNull(bottom.belowLimitBy, "−113 000 выше «минус 150 000»")
        assertFalse(h.extra!!.allowed, "дно ниже нуля — сверх плана тратить нельзя")
        assertEquals(listOf(FOOD), h.todayOperations.map { it.categoryId })
        // Не отмечены 06.10 и 07.10 (день старта и сегодня не считаются).
        assertEquals(listOf(d("2026-10-06"), d("2026-10-07")), h.waiting.operations.map { it.date })
        assertNull(h.earnings, "заработок не ведётся")
    }

    @Test
    fun homeShowsLastAdjustmentAndBelowLimit() {
        val base = example().budget
        val f = Forecast(
            base.copy(
                account = base.account.copy(creditLimit = rub(100_000)),
                adjustments = listOf(Adjustment(1, d("2026-10-07"), rub(-102_500), rub(-102_000))),
                oneOffs = listOf(OneOff(1, d("2026-10-07"), rub(1_000), FOOD, OpStatus.FACT)),
            ),
            today = d("2026-10-08"),
            horizonEnd = d("2026-11-30"),
        )
        val h = f.home()
        assertEquals(d("2026-10-07"), h.lastCheck.date)
        assertTrue(h.lastCheck.isAdjustment)
        assertEquals(1, h.lastCheck.daysAgo)
        // Дно ниже «минус 100 000» — на сколько.
        val bottom = h.bottom!!
        assertEquals(rub(-100_000) - bottom.point.balance, bottom.belowLimitBy)
    }
}
