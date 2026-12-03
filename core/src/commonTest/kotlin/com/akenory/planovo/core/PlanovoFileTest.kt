package com.akenory.planovo.core

import com.akenory.planovo.core.calendar.RussianCalendar
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.io.PlanovoFileException
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Defaults
import com.akenory.planovo.core.model.stats
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.CalendarDay
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.WeekendShift
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PlanovoFileTest {

    private val sample = """
        {
          "format": "planovo", "version": 1,
          "account": {"startDate": "2026-10-05", "startBalance": -16898958, "creditLimit": 18000000},
          "sections": [
            {"id": 1, "name": "Доходы", "kind": "income"},
            {"id": 2, "name": "Кредиты и ипотеки", "kind": "expense", "order": 1}
          ],
          "categories": [
            {"id": 101, "section": 1, "name": "Зарплата Паша"},
            {"id": 102, "section": 2, "name": "Кредит наличными"}
          ],
          "rules": [
            {"id": 1, "category": 102, "amount": 1248000, "schedule": {"type": "monthly", "day": 10},
             "start": "2026-10-10", "count": 42, "lastAmount": 320887, "weekendShift": "previous"},
            {"id": 2, "category": 101, "amount": 1300000, "schedule": {"type": "weekly", "days": [1, 3]},
             "start": "2026-10-25", "endDate": "2027-12-31", "note": "аванс"}
          ],
          "edits": [{"rule": 1, "date": "2026-10-10", "newDate": "2026-10-14", "status": "fact"}],
          "operations": [{"id": 1, "date": "2026-10-14", "amount": 2500000, "category": 101, "note": "Вернули долг"}],
          "earners": [{"id": 1, "name": "Дима", "workdays": [2,3,4,5,6,7], "monthly": {"2026-10": 12000000}}],
          "someFutureField": true
        }
    """.trimIndent()

    @Test
    fun readsSample() {
        val b = PlanovoFile.decode(sample)
        assertEquals(d("2026-10-05"), b.account.startDate)
        assertEquals(Money(-16_898_958), b.account.startBalance)
        assertEquals(rub(180_000), b.account.creditLimit)
        val loan = b.rules[0]
        assertEquals(Schedule.MonthlyOnDay(10), loan.schedule)
        assertEquals(RuleEnd.AfterCount(42), loan.end)
        assertEquals(Money(320_887), loan.lastAmount)
        assertEquals(WeekendShift.PREVIOUS_WORKDAY, loan.weekendShift)
        assertEquals(Schedule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)), b.rules[1].schedule)
        assertEquals(RuleEnd.OnDate(d("2027-12-31")), b.rules[1].end)
        assertEquals(OccurrenceEdit(1, d("2026-10-10"), newDate = d("2026-10-14"), status = OpStatus.FACT), b.edits.single())
        assertEquals("Вернули долг", b.oneOffs.single().note)
        assertEquals(OpStatus.PLAN, b.oneOffs.single().status)
        assertEquals(rub(120_000), b.earners.single().monthly[YearMonth(2026, 10)])
    }

    @Test
    fun saveAndLoadKeepsEverything() {
        val b = TestData.budget("2026-10-05", rub(-1_000), creditLimit = rub(230_000)).copy(
            rules = listOf(
                TestData.rule(1, TestData.LOAN, rub(3_000), Schedule.MonthlyOnDay(31), "2026-10-31", RuleEnd.AfterCount(12), rub(2_500)),
                TestData.rule(2, TestData.FOOD, rub(5_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10"),
                TestData.rule(3, TestData.FOOD, rub(13_000), Schedule.EveryNDays(45), "2026-11-24", RuleEnd.OnDate(d("2028-01-01"))),
                TestData.rule(4, TestData.LOAN, rub(16_000), Schedule.Yearly(2, 29), "2026-11-25"),
                TestData.rule(5, TestData.LOAN, rub(1), Schedule.LastDayOfMonth, "2026-10-31"),
                TestData.rule(6, TestData.FOOD, rub(500), Schedule.Daily, "2026-10-09").copy(weekendShift = WeekendShift.NEXT_WORKDAY),
            ),
            edits = listOf(OccurrenceEdit(2, d("2026-10-17"), newAmount = rub(4_380), status = OpStatus.FACT, note = "дешевле")),
            oneOffs = listOf(
                OneOff(1, d("2026-10-14"), rub(25_000), TestData.SALARY, OpStatus.PLAN, plannedAmount = rub(25_000), purchaseId = 7),
                // Пропущенная разовая: карточка даёт «Пропустить» и разовой — копия с ней должна читаться.
                OneOff(2, d("2026-10-16"), rub(900), TestData.FOOD, OpStatus.SKIPPED, plannedAmount = rub(900)),
            ),
            purchases = listOf(Purchase(7, "Зимняя резина", rub(30_000), TestData.FOOD, 2, PurchaseStatus.PLANNED, d("2026-11-01"))),
            adjustments = listOf(Adjustment(1, d("2026-10-20"), rub(-151_530), rub(-148_291), "сверка")),
            earners = listOf(
                Earner(1, "Дима", setOf(DayOfWeek.TUESDAY, DayOfWeek.SUNDAY), productionCalendar = true, monthly = mapOf(YearMonth(2026, 10) to rub(120_000)), dailyFacts = mapOf(d("2026-10-01") to rub(3_210))),
            ),
            calendar = listOf(CalendarDay(d("2026-11-04"), "День народного единства"), CalendarDay(d("2027-02-20"), "Рабочая суббота", workday = true)),
        )
        val text = PlanovoFile.encode(b, createdAt = "2026-10-08T17:00:00")
        assertTrue(text.contains("\"format\": \"planovo\""))
        assertEquals(b, PlanovoFile.decode(text))
    }

    @Test
    fun readGivesFileInfo() {
        val text = sample.replace("\"version\": 1,", "\"version\": 1, \"createdAt\": \"2026-10-08T17:24:15\", \"source\": \"Финансы_по_дням 2.0.xlsx\",")
        val doc = PlanovoFile.read(text)
        assertEquals("2026-10-08T17:24:15", doc.createdAt)
        assertEquals("Финансы_по_дням 2.0.xlsx", doc.source)
        assertEquals(1, doc.version)
        assertEquals(PlanovoFile.decode(text), doc.budget)
        val again = PlanovoFile.read(PlanovoFile.encode(doc.budget, createdAt = "2026-10-09T08:00:00", source = "Planovo 0.1.0"))
        assertEquals("Planovo 0.1.0", again.source)
        assertEquals("2026-10-09T08:00:00", again.createdAt)
    }

    @Test
    fun statsCountWhatIsInside() {
        val s = PlanovoFile.decode(sample).stats
        assertEquals(d("2026-10-05"), s.startDate)
        assertEquals(2, s.rules)
        assertEquals(1, s.edits)
        assertEquals(1, s.operations)
        assertEquals(0, s.adjustments)
        assertEquals(null, s.lastAdjustment)
    }

    @Test
    fun builtInCalendarOnlyWhenMissing() {
        val b = PlanovoFile.decode(sample)
        assertTrue(b.calendar.isEmpty())
        val withCalendar = b.withBuiltInCalendar()
        assertEquals(RussianCalendar.days, withCalendar.calendar)
        val own = b.copy(calendar = listOf(CalendarDay(d("2026-12-31"), "Свой выходной")))
        assertEquals(own, own.withBuiltInCalendar())
    }

    @Test
    fun newBudgetFromScratchIsValid() {
        val b = Defaults.newBudget(d("2026-10-08"), rub(-168_990), rub(180_000))
        assertEquals(5, b.sections.size)
        assertTrue(b.categories.all { c -> b.sections.any { it.id == c.sectionId } })
        assertEquals(b, PlanovoFile.decode(PlanovoFile.encode(b)))
    }

    @Test
    fun clearErrors() {
        fun error(json: String) = assertFailsWith<PlanovoFileException> { PlanovoFile.decode(json) }.message.orEmpty()
        assertTrue(error("не json").startsWith("Файл не похож на файл Planovo"))
        assertTrue(error(sample.replace("\"format\": \"planovo\"", "\"format\": \"other\"")).startsWith("Это не файл Planovo"))
        assertTrue(error(sample.replace("\"version\": 1", "\"version\": 9")).contains("обновите приложение"))
        assertTrue(error(sample.replace("\"category\": 102", "\"category\": 999")).contains("нет категории 999"))
        assertTrue(error(sample.replace("\"day\": 10}", "\"day\": 40}")).contains("от 1 до 31"))
        assertTrue(error(sample.replace("\"type\": \"monthly\"", "\"type\": \"hourly\"")).contains("неизвестное расписание"))
        assertTrue(error(sample.replace("\"2026-10-14\", \"status\"", "\"2026-13-14\", \"status\"")).contains("неверная дата"))
        assertTrue(error(sample.replace("{\"rule\": 1,", "{\"rule\": 5,")).contains("нет регулярной 5"))
    }
}
