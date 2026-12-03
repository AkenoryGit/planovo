package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.MonthlyRange
import com.akenory.planovo.core.calc.monthlyRanges
import com.akenory.planovo.core.calc.earnedOn
import com.akenory.planovo.core.calc.monthReport
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addEarner
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.deleteEarner
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.removeCalendarDay
import com.akenory.planovo.core.edit.setCalendarDay
import com.akenory.planovo.core.edit.setDailyFact
import com.akenory.planovo.core.edit.setMonthly
import com.akenory.planovo.core.edit.updateEarner
import com.akenory.planovo.core.io.CsvExport
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.CalendarDay
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Этап 8: суммы словами, экспорт CSV, правка заработка и праздников (ТЗ 5.5, 6, 9). */
class Stage8Test {
    private val base = TestData.budget(
        "2026-10-05", rub(10_000),
        rules = listOf(
            rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
            rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
            rule(3, FOOD, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10"),
        ),
    ).copy(oneOffs = listOf(OneOff(1, d("2026-10-11"), Money(123_450), FOOD, OpStatus.FACT, note = "рынок; овощи")))

    // ——— Суммы словами ———

    @Test
    fun spokenMoney() {
        assertEquals("минус двести тридцать две тысячи пятьсот девяносто четыре рубля", Spoken.money(rub(-232_594)))
        assertEquals("плюс сто тридцать девять тысяч сто рублей", Spoken.money(rub(139_100), showPlus = true))
        assertEquals("один рубль", Spoken.money(rub(1)))
        assertEquals("ноль рублей", Spoken.money(Money.ZERO))
        assertEquals("двадцать одна тысяча двенадцать рублей", Spoken.money(rub(21_012)))
        assertEquals("одна тысяча двести тридцать четыре рубля пятьдесят копеек", Spoken.money(Money(123_450), withKopecks = true))
        assertEquals("одна тысяча двести тридцать пять рублей", Spoken.money(Money(123_450)), "как на экране — до рубля")
        assertEquals("два миллиона триста тысяч одиннадцать рублей", Spoken.money(rub(2_300_011)))
        assertEquals("три тысячи двести восемь рублей восемьдесят семь копеек", Spoken.money(Money(320_887), withKopecks = true))
        assertEquals("одна копейка".let { "ноль рублей $it" }, Spoken.money(Money(1), withKopecks = true))
    }

    // ——— CSV ———

    @Test
    fun csvOperations() {
        val f = Forecast(base, d("2026-10-12"))
        val csv = CsvExport.operations(f, d("2026-10-10"), d("2026-10-11"))
        val lines = csv.removePrefix("﻿").trimEnd().split("\r\n")
        assertEquals("Дата;Раздел;Статья;Подкатегория;Название;Сумма;Статус;По плану;Заметка", lines[0])
        assertEquals("10.10.2026;Доходы;Зарплата;;;50000,00;проверь;50000,00;", lines[1])
        assertEquals("10.10.2026;Расходы;Еда домой;;;-1000,00;проверь;-1000,00;", lines[2])
        assertEquals("11.10.2026;Расходы;Еда домой;;;-1234,50;прошло;;\"рынок; овощи\"", lines[3])
        assertEquals(4, lines.size)
        assertTrue(csv.startsWith("﻿"), "метка UTF-8 для Excel")
    }

    @Test
    fun csvSkippedAndFormulaLikeText() {
        val food = base.oneOffs.first()
        val b = base.apply(Change(oneOffs = mapOf(food.id to food.copy(status = OpStatus.SKIPPED, note = "+доставка"))))
        val csv = CsvExport.operations(Forecast(b, d("2026-10-12")), food.date, food.date)
        val row = csv.removePrefix("﻿").trimEnd().split("\r\n")[1].split(";")
        assertEquals("0,00", row[5], "пропущенная в сумму не входит")
        assertEquals("пропущено", row[6])
        assertEquals(CsvExport.number(-food.amount), row[7], "сумма по плану — рядом")
        assertEquals(" +доставка", row[8], "Excel не примет заметку за формулу")
    }

    @Test
    fun csvMonthReport() {
        val f = Forecast(base, d("2026-10-12"))
        val csv = CsvExport.monthReport(f.monthReport(YearMonth(2026, 10)), base)
        val lines = csv.removePrefix("﻿").trimEnd().split("\r\n")
        assertEquals("Отчёт за октябрь 2026", lines[0])
        assertTrue(lines.any { it.startsWith("Расходы;Еда домой;;4000,00;1000,00;1234,50;234,50;1000,00") }, lines.joinToString("\n"))
        assertTrue(lines.any { it == "Пришло;50000,00" }, "итоги месяца — по плану и факту, как в отчёте")
    }

    // ——— Заработок и праздники ———

    @Test
    fun earnersEditWithUndo() {
        val added = base.apply(base.addEarner(" Дима ", DayOfWeek.entries.filter { it != DayOfWeek.MONDAY }.toSet(), false))
        val dima = added.earners.single()
        assertEquals("Дима", dima.name)
        val withMonth = roundTrip(added, added.setMonthly(dima.id, YearMonth(2026, 10), rub(120_000)))
        // Октябрь 2026: 31 день, понедельников 4 → 27 рабочих; 120 000 / 27 = 4 444,44.
        assertEquals(Money(444_444), withMonth.earners.single().earnedOn(d("2026-10-13")))
        assertEquals(Money.ZERO, withMonth.earners.single().earnedOn(d("2026-10-12")), "понедельник — выходной")
        val withFact = roundTrip(withMonth, withMonth.setDailyFact(dima.id, d("2026-10-13"), rub(7_000)))
        assertEquals(rub(7_000), withFact.earners.single().earnedOn(d("2026-10-13")))
        val noFact = withFact.apply(withFact.setDailyFact(dima.id, d("2026-10-13"), null))
        assertEquals(Money(444_444), noFact.earners.single().earnedOn(d("2026-10-13")))
        val renamed = roundTrip(withFact, withFact.updateEarner(dima.id, "Дмитрий", setOf(DayOfWeek.SATURDAY), false))
        assertEquals("Дмитрий", renamed.earners.single().name)
        assertFailsWith<IllegalArgumentException> { withFact.updateEarner(dima.id, "Дима", emptySet(), false) }
        assertFailsWith<IllegalArgumentException> { base.addEarner("Марина", emptySet(), false) }
        assertTrue(roundTrip(withFact, withFact.deleteEarner(dima.id)).earners.isEmpty())
    }

    @Test
    fun calendarDaysWithUndo() {
        val holiday = CalendarDay(d("2026-11-04"), "День народного единства")
        val after = roundTrip(base, base.setCalendarDay(holiday))
        assertTrue(!after.workCalendar.isWorkday(d("2026-11-04")))
        val worked = roundTrip(after, after.setCalendarDay(holiday.copy(workday = true, name = "Рабочий день")))
        assertTrue(worked.workCalendar.isWorkday(d("2026-11-04")))
        assertEquals(1, worked.calendar.size)
        assertTrue(roundTrip(worked, worked.removeCalendarDay(d("2026-11-04"))).calendar.isEmpty())
    }

    private fun roundTrip(b: Budget, change: com.akenory.planovo.core.edit.Change): Budget {
        val after = b.apply(change)
        assertEquals(b, after.apply(b.inverse(change)), "«Отменить» возвращает как было")
        return after
    }

    @Test
    fun monthlyRangesGlueEqualMonths() {
        val e = Earner(
            1, "Дима", emptySet(),
            monthly = mapOf(
                YearMonth(2026, 10) to rub(120_000), YearMonth(2026, 12) to rub(120_000),
                YearMonth(2027, 1) to rub(100_000), YearMonth(2027, 2) to rub(130_000), YearMonth(2027, 4) to rub(120_000),
            ),
        )
        val ranges = e.monthlyRanges(YearMonth(2026, 11))
        assertEquals(
            listOf(
                MonthlyRange(YearMonth(2026, 11), YearMonth(2026, 12), rub(120_000)),
                MonthlyRange(YearMonth(2027, 1), YearMonth(2027, 1), rub(100_000)),
                MonthlyRange(YearMonth(2027, 2), YearMonth(2027, 3), rub(130_000)),
                MonthlyRange(YearMonth(2027, 4), null, rub(120_000)),
            ),
            ranges,
        )
        assertEquals(
            listOf("ноя – дек 2026", "январь 2027", "фев – мар 2027", "с апреля 2027"),
            ranges.map { Words.monthRange(it.from, it.to) },
        )
        assertEquals("дек 2026 – фев 2027", Words.monthRange(YearMonth(2026, 12), YearMonth(2027, 2)))
        // После последней записи — один открытый отрезок.
        assertEquals(listOf(MonthlyRange(YearMonth(2028, 1), null, rub(120_000))), e.monthlyRanges(YearMonth(2028, 1)))
        // До первой записи данных нет — начинаем с неё.
        assertEquals(YearMonth(2026, 10), e.monthlyRanges(YearMonth(2026, 1)).first().from)
        assertEquals(emptyList(), Earner(2, "Марина", emptySet()).monthlyRanges(YearMonth(2026, 10)))
    }
}
