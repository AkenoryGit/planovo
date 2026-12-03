package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.schedule.changeFrom
import com.akenory.planovo.core.schedule.occurrences
import com.akenory.planovo.core.schedule.removeFrom
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class RuleEditingTest {

    private val food = rule(1, FOOD, rub(5_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10")

    @Test
    fun changeFromDateSplitsRuleAndKeepsPast() {
        val change = food.changeFrom(d("2027-10-01"), newId = 2, edits = emptyList()) { it.copy(amount = rub(6_000)) }
        val old = assertNotNull(change.old)
        val new = assertNotNull(change.new)
        assertEquals(RuleEnd.OnDate(d("2027-09-30")), old.end)
        assertEquals(rub(5_000), old.amount)
        assertEquals(2L, new.id)
        assertEquals(d("2027-10-02"), new.start) // первая суббота с 01.10.2027
        assertEquals(rub(6_000), new.amount)
        assertEquals(d("2027-09-25"), old.occurrences(d("2028-01-01")).last().date)
    }

    @Test
    fun changeFromKeepsTotalCountAndLastPayment() {
        val loan = rule(5, LOAN, rub(3_000), Schedule.MonthlyOnDay(10), "2026-11-10", RuleEnd.AfterCount(12), rub(2_500))
        val change = loan.changeFrom(d("2027-03-01"), newId = 6, edits = emptyList()) { it.copy(amount = rub(3_100)) }
        val old = assertNotNull(change.old)
        val new = assertNotNull(change.new)
        assertNull(old.lastAmount)
        assertEquals(RuleEnd.AfterCount(8), new.end)
        assertEquals(d("2027-03-10"), new.start)
        val all = old.occurrences(d("2030-01-01")) + new.occurrences(d("2030-01-01"))
        assertEquals(12, all.size)
        assertEquals(rub(2_500), all.last().amount)
        assertEquals(d("2027-10-10"), all.last().date)
        assertEquals(rub(3_000), all[3].amount)
        assertEquals(rub(3_100), all[4].amount)
    }

    @Test
    fun everyNDaysKeepsStep() {
        val dog = rule(3, FOOD, rub(13_000), Schedule.EveryNDays(45), "2026-11-24")
        val new = assertNotNull(dog.changeFrom(d("2027-01-01"), 4, emptyList()) { it.copy(amount = rub(14_000)) }.new)
        assertEquals(d("2027-01-08"), new.start)
    }

    @Test
    fun futureEditsMoveToNewRulePastEditsStay() {
        val loan = rule(5, LOAN, rub(3_000), Schedule.MonthlyOnDay(10), "2026-11-10")
        val edits = listOf(
            OccurrenceEdit(5, d("2026-12-10"), status = OpStatus.FACT),
            OccurrenceEdit(5, d("2027-06-10"), newDate = d("2027-06-14")),
            OccurrenceEdit(99, d("2027-06-10"), status = OpStatus.SKIPPED), // чужое — не трогаем
        )
        val change = loan.changeFrom(d("2027-03-01"), 6, edits) { it.copy(amount = rub(3_100)) }
        assertEquals(
            listOf(OccurrenceEdit(5, d("2026-12-10"), status = OpStatus.FACT), OccurrenceEdit(6, d("2027-06-10"), newDate = d("2027-06-14"))),
            change.edits,
        )
        // Если новое расписание другое — исключения на несуществующие даты пропадают.
        val moved = loan.changeFrom(d("2027-03-01"), 6, edits) { it.copy(schedule = Schedule.MonthlyOnDay(15)) }
        assertEquals(listOf(OccurrenceEdit(5, d("2026-12-10"), status = OpStatus.FACT)), moved.edits)
    }

    @Test
    fun changeFromStartAppliesToAll() {
        val change = food.changeFrom(d("2026-10-01"), 2, emptyList()) { it.copy(amount = rub(4_000)) }
        assertNull(change.old)
        assertEquals(1L, change.new?.id)
        assertEquals(rub(4_000), change.new?.amount)
    }

    @Test
    fun changeAfterRuleEndedChangesNothing() {
        val loan = rule(5, LOAN, rub(3_000), Schedule.MonthlyOnDay(10), "2026-11-10", RuleEnd.AfterCount(2))
        val change = loan.changeFrom(d("2027-03-01"), 6, emptyList()) { it.copy(amount = rub(1)) }
        assertSame(loan, change.old)
        assertNull(change.new)
    }

    @Test
    fun removeFutureKeepsPast() {
        val edits = listOf(
            OccurrenceEdit(1, d("2026-10-10"), status = OpStatus.FACT),
            OccurrenceEdit(1, d("2026-11-07"), newAmount = rub(1)),
        )
        val change = food.removeFrom(d("2026-11-01"), edits)
        assertEquals(RuleEnd.OnDate(d("2026-10-31")), change.old?.end)
        assertNull(change.new)
        assertEquals(listOf(edits[0]), change.edits)
        // Удаление с даты начала и раньше — правила не остаётся.
        assertNull(food.removeFrom(d("2026-10-10"), edits).old)
    }
}
