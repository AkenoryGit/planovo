package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.calc.bigDayReminder
import com.akenory.planovo.core.calc.checkBankReminder
import com.akenory.planovo.core.calc.enterSpendingReminder
import com.akenory.planovo.core.calc.planReminders
import com.akenory.planovo.core.calc.threatReminder
import com.akenory.planovo.core.calc.threatWithin
import com.akenory.planovo.core.calc.uncheckedReminder
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Schedule
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Этап 7: настройки правкой с отменой, тексты и условия уведомлений (ТЗ 5.5, 8). */
class Stage7Test {
    // Старт 05.10.2026 с 10 000 ₽, лимиты 30 000; зарплата 50 000 10-го, кредит 20 000 15-го,
    // еда 1 000 по субботам с 10.10.
    private val base = TestData.budget(
        "2026-10-05", rub(10_000),
        rules = listOf(
            rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
            rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
            rule(3, FOOD, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10"),
        ),
        creditLimit = rub(30_000),
    )

    private fun forecast(b: Budget = base, on: String) = Forecast(b, d(on))

    @Test
    fun settingsChangeWithUndo() {
        val change = base.updateSettings(36, rub(-5_000), rub(40_000), rub(10_000))
        val after = base.apply(change)
        assertEquals(36, after.settings.horizonMonths)
        assertEquals(rub(-5_000), after.settings.minimum)
        assertEquals(rub(10_000), after.settings.largeOperation)
        assertEquals(rub(40_000), after.account.creditLimit)
        assertEquals(base, after.apply(base.inverse(change)))
        assertTrue(base.updateSettings(24, Money.ZERO, rub(30_000), rub(5_000)).isEmpty, "ничего не поменяли")
        assertFailsWith<IllegalArgumentException> { base.updateSettings(18, Money.ZERO, rub(30_000), rub(5_000)) }
        assertFailsWith<IllegalArgumentException> { base.updateSettings(24, Money.ZERO, rub(-1), rub(5_000)) }
        // Горизонт меняет прогноз.
        assertEquals(d("2029-10-31"), Forecast(after, d("2026-10-12")).horizonEnd)
    }

    @Test
    fun enterSpending() {
        val f = forecast(on = "2026-10-12")
        assertEquals(ReminderKind.ENTER_SPENDING, f.enterSpendingReminder(d("2026-10-11"))?.kind)
        assertNotNull(f.enterSpendingReminder(null))
        assertNull(f.enterSpendingReminder(d("2026-10-12")), "сегодня уже вносили")
    }

    @Test
    fun bigDayTomorrow() {
        // 09.10: завтра зарплата 50 000 и еда 1 000.
        val r = forecast(on = "2026-10-09").bigDayReminder()!!
        assertEquals("Завтра: придёт +50 000 ₽, уйдёт −1 000 ₽", r.text)
        assertEquals(d("2026-10-10"), r.date)
        // 15.10: завтра (пт 16.10) ничего — тишина; 16.10: завтра только еда 1 000 — ниже порога 5 000.
        assertNull(forecast(on = "2026-10-15").bigDayReminder())
        assertNull(forecast(on = "2026-10-16").bigDayReminder())
    }

    @Test
    fun uncheckedYesterday() {
        // 11.10: вчера (10.10) зарплата и еда по плану без отметки.
        assertEquals("Вчера 2 операции по плану без отметки", forecast(on = "2026-10-11").uncheckedReminder()?.text)
        assertNull(forecast(on = "2026-10-12").uncheckedReminder(), "11.10 операций не было")
    }

    @Test
    fun threatOnlyFirstTime() {
        // Минус лимит −30 000. Кредит 100 000 15.10: 59 000 − 100 000 = −41 000 — ниже лимитов через 3 дня.
        val heavy = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(amount = rub(100_000)) else it })
        val f = forecast(heavy, on = "2026-10-12")
        val p = assertNotNull(f.threatWithin())
        assertEquals(d("2026-10-15"), p.date)
        val r = assertNotNull(f.threatReminder(previous = null))
        assertEquals("Через 3 дня не хватит даже кредитных лимитов: −41\u00A0000\u00A0₽ на 15.10", r.text)
        assertNull(f.threatReminder(previous = d("2026-10-15")), "уже напоминали")
        assertNull(forecast(on = "2026-10-12").threatReminder(previous = null), "в обычном плане угрозы нет")
    }

    @Test
    fun checkBankEveryWeek() {
        assertNull(forecast(on = "2026-10-11").checkBankReminder(), "6 дней со старта")
        assertEquals("Последняя сверка — 7 дней назад", forecast(on = "2026-10-12").checkBankReminder()?.text)
        assertNull(forecast(on = "2026-10-13").checkBankReminder())
        assertNotNull(forecast(on = "2026-10-19").checkBankReminder())
        val adjusted = base.apply(forecast(on = "2026-10-12").adjust(d("2026-10-12"), rub(55_000)))
        assertNull(forecast(adjusted, on = "2026-10-12").checkBankReminder(), "сверились сегодня")
        assertNotNull(forecast(adjusted, on = "2026-10-19").checkBankReminder())
    }

    /** iPhone (шаг 12.3): напоминания заранее на неделю — каждый день как его посчитал бы Android в свой час. */
    @Test
    fun plannedForWeek() {
        val times = mapOf(
            ReminderKind.ENTER_SPENDING to 21 * 60,
            ReminderKind.BIG_DAY to 20 * 60,
            ReminderKind.UNCHECKED to 9 * 60,
            ReminderKind.CHECK_BANK to 10 * 60,
            ReminderKind.WEEK_REVIEW to 19 * 60,
            ReminderKind.MONTH_RESULTS to 10 * 60,
        )
        val all = ReminderKind.entries.toSet()
        // 09.10, 12:00, сегодня уже вносили: «Внесите траты» — с завтрашнего вечера, сегодня — нет.
        val plan = planReminders(base, LocalDateTime(2026, 10, 9, 12, 0), all, { times.getValue(it) }, lastEdit = d("2026-10-09"))
        val byKind = plan.groupBy({ it.reminder.kind }, { it.at.toString() })
        assertEquals((10..15).map { "2026-10-${it}T21:00" }, byKind[ReminderKind.ENTER_SPENDING])
        // Крупный день: накануне зарплаты (10.10) и кредита (15.10) — 09.10 и 14.10 в 20:00.
        assertEquals(listOf("2026-10-09T20:00", "2026-10-14T20:00"), byKind[ReminderKind.BIG_DAY])
        // Не отмечено: утром после дней с планом (10.10 — зарплата и еда, 15.10 — кредит).
        assertEquals(listOf("2026-10-11T09:00"), byKind[ReminderKind.UNCHECKED])
        // Сверка: 7 дней со старта 05.10 — 12.10 в 10:00.
        assertEquals(listOf("2026-10-12T10:00"), byKind[ReminderKind.CHECK_BANK])
        // Недельный разбор — в воскресенье 11.10 в 19:00; итогов месяца нет (1-го числа в эти дни нет).
        assertEquals(listOf("2026-10-11T19:00"), byKind[ReminderKind.WEEK_REVIEW])
        assertEquals(null, byKind[ReminderKind.MONTH_RESULTS])
        assertEquals(plan.sortedBy { it.at }, plan, "по времени")
        // Вечером того же дня прошедшие сроки пропускаются; выключенные виды не планируются.
        val evening = planReminders(base, LocalDateTime(2026, 10, 9, 20, 30), setOf(ReminderKind.BIG_DAY), { times.getValue(it) }, null)
        assertEquals(listOf("2026-10-14T20:00"), evening.map { it.at.toString() })
        assertTrue(planReminders(base, LocalDateTime(2026, 10, 9, 12, 0), setOf(ReminderKind.THREAT), { 0 }, null).isEmpty())
    }
}
