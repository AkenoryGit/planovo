package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.home
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.withBuiltInCalendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Главная на данных демо-семьи на 08.10.2026 (как в макете ТЗ 5.1, другие суммы):
 * сегодня −171 593 ₽, дно −213 783 ₽ 9 декабря.
 */
class HomeGoldenTest {
    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")).readText(),
    ).withBuiltInCalendar()

    private val home = Forecast(budget, today = d("2026-10-08")).home()

    @Test
    fun freeMoneyAndBottomAsInSpec() {
        // На картах сейчас — без проезда 32 ₽, который сегодня пока только в плане; к вечеру — −171 593,15 ₽.
        assertEquals(Money(-17_156_115), home.balance)
        assertEquals(Zone.BELOW_MINIMUM, budget.zoneOf(home.balance!!), "в долг по кредиткам, но в пределах лимитов")
        assertEquals(d("2026-10-05"), home.lastCheck.date)
        assertEquals(3, home.lastCheck.daysAgo)

        val bottom = home.bottom!!
        assertEquals(d("2026-12-09"), bottom.point.date)
        assertEquals(Money(-21_378_316), bottom.point.balance)
        assertEquals(62, bottom.daysUntil)
        // Лимиты кредиток 180 000 ₽ — дно ниже них на 33 783 ₽.
        assertEquals(Money(3_378_316), bottom.belowLimitBy)
        assertEquals(Zone.BELOW_LIMIT, budget.zoneOf(bottom.point.balance))
        assertFalse(home.extra!!.allowed)
    }

    @Test
    fun upcomingWeek() {
        // 10.10 — суббота: зарплаты сдвинуты на пятницу 09.10 и стоят одной строкой «Доходы».
        val first = home.upcoming.first()
        assertEquals(d("2026-10-09"), first.date)
        assertEquals(Money.rub(139_100), first.effect)
        assertEquals(2, first.operations.size)
        assertTrue(home.upcoming.all { it.date > d("2026-10-08") && it.date <= d("2026-10-15") })
        assertTrue(home.upcoming.flatMap { it.operations }.all { it.amount >= Money.rub(5_000) })
    }

    @Test
    fun hardDayInsteadOfBottom() {
        // Этап 15а: вместо «дна» — трудный день 9 декабря: не хватит даже кредиток на 33 783 ₽; откладывать
        // в октябре и ноябре по 16 900 ₽ (33 783 / 2, вверх до 100 ₽).
        val h = home.hardDay!!
        assertEquals(d("2026-12-09"), h.date)
        assertTrue(h.critical)
        assertEquals(Money(3_378_316), h.belowLimitBy)
        assertEquals(listOf(YearMonth(2026, 10), YearMonth(2026, 11)), h.months)
        assertEquals(Money.rub(16_900), h.setAside)
    }

    @Test
    fun dailyAllowanceInNovember() {
        // 14.11: с зарплаты 10.11 до аванса 25.11 — 11 дней; повседневное по плану (еда, топливо, автобус,
        // «Непредвиденное») — 23 732 ₽ → 2 150 ₽ в день (вниз до 10 ₽).
        val today = d("2026-11-14")
        val h = Forecast(budget, today).home(goals = budget.goals(today))
        val a = h.daily!!
        assertEquals(d("2026-11-10"), a.from)
        assertEquals(d("2026-11-25"), a.nextIncome)
        assertEquals(11, a.daysLeft)
        assertEquals(Money.rub(23_732), a.plan)
        assertEquals(Money.rub(2_150), a.planDay)
        // Но впереди трудный день (остаток ниже лимитов кредиток) — с учётом всего плана свободных денег нет (05.12).
        assertTrue(a.short)
        assertEquals(Money.ZERO, a.perDay)
        // Месяц назад (14.10) на картах было больше: без отметок фактов разница — по плану.
        assertEquals(d("2026-10-14"), h.change!!.since)
    }

    @Test
    fun earnedToday() {
        // Паша: 120 000 / 27 рабочих дней октября; Аня: 135 000 / 22 дня по производственному календарю.
        val e = home.earnings!!
        assertEquals(Money(444_444), e.byEarner[1])
        assertEquals(Money(613_636), e.byEarner[2])
    }
}
