package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.io.PlanovoFileException
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.CalendarDay
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.Settings
import com.akenory.planovo.core.model.WeekendShift
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.only
import com.akenory.planovo.core.sync.records
import kotlinx.datetime.DayOfWeek
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Журнал изменений (шаг 9.2): гибридные часы, ключи записей, правка текстом. */
class JournalTest {
    private val base = TestData.budget(
        "2026-10-05", rub(10_000),
        rules = listOf(
            rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
            rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
        ),
    ).copy(oneOffs = listOf(OneOff(1, d("2026-10-20"), rub(3_000), FOOD, OpStatus.PLAN, plannedAmount = rub(3_000))))
    private val today = d("2026-10-12")

    // ——— Гибридные часы ———

    @Test
    fun clockGrowsEvenIfPhoneTimeStandsStill() {
        val clock = HlcClock(node = 7, now = { 1_000L })
        val marks = List(1_000) { clock.tick() }
        assertTrue(marks.zipWithNext().all { (a, b) -> b > a })
        assertEquals(1_000L, marks.first().millis)
    }

    @Test
    fun clockSurvivesTimeGoingBack() {
        var now = 5_000L
        val clock = HlcClock(node = 1, now = { now })
        val before = clock.tick()
        now = 1_000L // часы телефона перевели назад
        assertTrue(clock.tick() > before)
    }

    @Test
    fun laggingPhoneStillOrdersAfterWhatItSaw() {
        // У Марины часы спешат на час, у Димы — верные. Дима получил её правку и поправил то же:
        // его правка «позже», хотя по его часам она на час раньше.
        val marina = HlcClock(node = 2, now = { 3_600_000L + 10_000L })
        val dima = HlcClock(node = 1, now = { 10_000L })
        val hers = marina.tick()
        dima.receive(hers)
        val his = dima.tick()
        assertTrue(his > hers)
    }

    @Test
    fun receiveIsAfterBothClocks() {
        val clock = HlcClock(node = 1, now = { 100L })
        val mine = clock.tick()
        val remote = Hlc(100L, 5, 9)
        val after = clock.receive(remote)
        assertTrue(after > mine && after > remote)
        assertEquals(Hlc(100L, 6, 1), after)
    }

    @Test
    fun counterOverflowMovesToNextMillisecond() {
        val clock = HlcClock(node = 1, last = Hlc(50L, Hlc.MAX_COUNTER, 1), now = { 50L })
        assertEquals(Hlc(51L, 0, 1), clock.tick())
    }

    @Test
    fun textSortsLikeMarks() {
        val random = Random(5)
        val marks = List(2_000) {
            Hlc(random.nextLong(0, 4_000_000_000_000L), random.nextInt(0, 3), random.nextLong(0, Long.MAX_VALUE))
        }
        assertEquals(marks.sorted(), marks.sortedBy { it.encode() })
        marks.forEach { assertEquals(it, Hlc.parse(it.encode())) }
    }

    // ——— Ключи записей ———

    @Test
    fun recordsOfOrdinaryEdits() {
        val add = base.addOneOff(today, rub(350), FOOD, "кофе", today)
        val id = add.oneOffs.keys.single()
        assertEquals(mapOf(RecordKey.oneOff(id) to false), add.records(base))
        val f = Forecast(base, today)
        val loan = f.operations.single { it.source == OperationSource.RULE && it.sourceId == 2L && it.date == d("2026-10-15") }
        val done = base.setStatus(loan, OpStatus.FACT)
        assertEquals(mapOf(RecordKey.edit(EditKey(2, d("2026-10-15"))) to false), done.records(base))
        val purchase = f.operations.single { it.source == OperationSource.ONE_OFF }
        assertEquals(mapOf(RecordKey.oneOff(1) to true), base.delete(purchase).records(base), "удаление — отметкой")
    }

    @Test
    fun ruleSplitTouchesBothParts() {
        val nov = Forecast(base, today).operations.single { it.sourceId == 2L && it.date == d("2026-11-15") }
        val change = base.setAmountFrom(nov, rub(22_000))
        val keys = change.records(base)
        val newRule = change.rules.keys.single { it != 2L }
        assertEquals(setOf(RecordKey.rule(2), RecordKey.rule(newRule)), keys.keys.filter { it.startsWith("rule:") }.toSet())
        assertTrue(keys.values.none { it }, "ничего не удаляется")
    }

    @Test
    fun settingsEachOnItsOwn() {
        val change = Change(settings = base.settings.copy(minimum = rub(5_000)), account = base.account)
        assertEquals(mapOf(RecordKey.MINIMUM to false), change.records(base), "счёт тот же — его ключа нет")
        val all = Change(settings = Settings(12, rub(1), rub(2)), account = base.account.copy(creditLimit = rub(9)))
        assertEquals(
            setOf(RecordKey.ACCOUNT, RecordKey.HORIZON, RecordKey.MINIMUM, RecordKey.LARGE_OPERATION),
            all.records(base).keys,
        )
    }

    @Test
    fun onlyKeepsChosenRecords() {
        val op = OneOff(2, d("2026-10-12"), rub(100), FOOD, OpStatus.FACT)
        val change = Change(
            oneOffs = mapOf(1L to null, 2L to op),
            rules = mapOf(2L to base.rules[1]),
            account = base.account.copy(creditLimit = rub(1)),
            settings = base.settings.copy(minimum = rub(1)),
        )
        assertEquals(Change(oneOffs = mapOf(1L to null)), change.only(setOf(RecordKey.oneOff(1))))
        assertEquals(Change(oneOffs = mapOf(2L to op), rules = mapOf(2L to base.rules[1])), change.only(setOf(RecordKey.oneOff(2), RecordKey.rule(2))))
        assertEquals(Change(settings = change.settings), change.only(setOf(RecordKey.MINIMUM)))
        assertEquals(Change(account = change.account), change.only(setOf(RecordKey.ACCOUNT)))
        assertTrue(change.only(emptySet()).isEmpty)
    }

    // ——— Правка текстом ———

    @Test
    fun everyKindSurvivesText() {
        val change = Change(
            rules = mapOf(
                5L to rule(5, LOAN, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)), "2026-10-01", RuleEnd.AfterCount(3), rub(500))
                    .copy(weekendShift = WeekendShift.NEXT_WORKDAY, title = "Кредит", note = "последний — меньше"),
                6L to rule(6, FOOD, rub(10), Schedule.Yearly(2, 29), "2026-01-01", RuleEnd.OnDate(d("2030-01-01"))),
                7L to null,
            ),
            edits = mapOf(
                EditKey(5, d("2026-10-05")) to OccurrenceEdit(5, d("2026-10-05"), d("2026-10-06"), rub(900), OpStatus.FACT, "раньше"),
                EditKey(5, d("2026-10-09")) to OccurrenceEdit(5, d("2026-10-09"), status = OpStatus.SKIPPED),
                EditKey(2, d("2026-10-15")) to null,
            ),
            oneOffs = mapOf(
                9_000_000_000L to OneOff(9_000_000_000L, d("2026-10-12"), Money(-35_050), FOOD, OpStatus.FACT, null, "возврат", purchaseId = 3),
                1L to null,
            ),
            sections = mapOf(3L to Section(3, "Дети", SectionKind.EXPENSE, 4), 4L to null),
            categories = mapOf(30L to Category(30, 3, "Секция", parentId = 21, icon = "pool", color = 0xFF3F6FB5, order = 2, archived = true), 31L to null),
            purchases = mapOf(3L to Purchase(3, "Резина", rub(30_000), FOOD, 2, PurchaseStatus.PLANNED, d("2026-11-01"), "R16"), 4L to null),
            adjustments = mapOf(2L to Adjustment(2, d("2026-10-11"), rub(-150_000), rub(-151_530), "сверка"), 3L to null),
            account = Account(d("2026-10-01"), rub(-16_899), rub(180_000)),
            settings = Settings(12, rub(1_000), rub(7_500)),
            earners = mapOf(
                1L to Earner(1, "Марина", setOf(DayOfWeek.MONDAY), true, mapOf(YearMonth(2026, 10) to rub(80_000)), mapOf(d("2026-10-12") to rub(3_000))),
                2L to null,
            ),
            calendar = mapOf(d("2026-11-04") to CalendarDay(d("2026-11-04"), "День народного единства"), d("2026-11-03") to null),
        )
        assertEquals(change, ChangeCodec.decode(ChangeCodec.encode(change)))
        assertEquals(Change(), ChangeCodec.decode(ChangeCodec.encode(Change())))
    }

    @Test
    fun realEditsSurviveTextAndGiveSameBudget() {
        val f = Forecast(base, today)
        val nov = f.operations.single { it.sourceId == 2L && it.date == d("2026-11-15") }
        val changes = listOf(
            base.addOneOff(today, rub(350), FOOD, "кофе", today),
            base.setAmountFrom(nov, rub(22_000)),
            base.delete(f.operations.single { it.source == OperationSource.ONE_OFF }),
        )
        for (c in changes) {
            val back = ChangeCodec.decode(ChangeCodec.encode(c))
            assertEquals(c, back)
            assertEquals(base.apply(c), base.apply(back), "другой телефон получит тот же бюджет")
            assertEquals(base.inverse(c), base.inverse(back))
        }
    }

    @Test
    fun newerFormatAsksToUpdate() {
        val e = assertFailsWith<PlanovoFileException> { ChangeCodec.decode("""{"v":99}""") }
        assertTrue(e.message!!.contains("обновите"))
        assertFailsWith<PlanovoFileException> { ChangeCodec.decode("не json") }
    }
}
