package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.frequentCategories
import com.akenory.planovo.core.calc.unchecked
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.canMoveFrom
import com.akenory.planovo.core.edit.consequence
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.moveFrom
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setNote
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.toggleDone
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.TimeIds
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Правки операций (ТЗ 4.3, 5.3) и их отмена. */
class EditsTest {

    // Старт 05.10.2026 (пн) с 10 000 ₽; сегодня 12.10. Зарплата 50 000 10-го, кредит 20 000 15-го,
    // еда 1 000 по субботам с 10.10, разовая покупка 3 000 на 20.10 (план).
    private val base = TestData.budget(
        "2026-10-05", rub(10_000),
        rules = listOf(
            rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
            rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
            rule(3, FOOD, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10"),
        ),
    ).copy(oneOffs = listOf(OneOff(1, d("2026-10-20"), rub(3_000), FOOD, OpStatus.PLAN, plannedAmount = rub(3_000))))

    private val today = d("2026-10-12")

    private fun forecast(b: Budget = base) = Forecast(b, today, horizonEnd = d("2026-12-31"))

    private fun Forecast.op(source: OperationSource, id: Long, date: String): Operation =
        operations.single { it.source == source && it.sourceId == id && it.date == d(date) }

    /** Правка и её отмена: после обратной правки — снова исходный бюджет. */
    private fun roundTrip(change: Change, b: Budget = base): Budget {
        val after = b.apply(change)
        val back = after.apply(b.inverse(change))
        assertEquals(b.rules.sortedBy { it.id }, back.rules.sortedBy { it.id }, "правила после отмены")
        assertEquals(b.edits.toSet(), back.edits.toSet(), "исключения после отмены")
        assertEquals(b.oneOffs.sortedBy { it.id }, back.oneOffs.sortedBy { it.id }, "разовые после отмены")
        return after
    }

    @Test
    fun markRuleOccurrenceDoneAndBack() {
        val f = forecast()
        val loan = f.op(OperationSource.RULE, 2, "2026-10-15")
        val after = roundTrip(base.setStatus(loan, OpStatus.FACT))
        assertEquals(OpStatus.FACT, forecast(after).op(OperationSource.RULE, 2, "2026-10-15").status)
        assertEquals(1, after.edits.size)
        // Ещё раз касание кружка — снова план, исключение не нужно.
        val again = after.apply(after.toggleDone(forecast(after).op(OperationSource.RULE, 2, "2026-10-15")))
        assertTrue(again.edits.isEmpty())
    }

    @Test
    fun skipRuleOccurrenceDoesNotCount() {
        val f = forecast()
        val food = f.op(OperationSource.RULE, 3, "2026-10-17")
        val after = roundTrip(base.setStatus(food, OpStatus.SKIPPED))
        assertEquals(rub(1_000), forecast(after).balanceOn(d("2026-10-17"))!! - f.balanceOn(d("2026-10-17"))!!)
    }

    @Test
    fun moveOccurrenceAndMoveBackRemovesException() {
        val f = forecast()
        val loan = f.op(OperationSource.RULE, 2, "2026-10-15")
        val moved = roundTrip(base.move(loan, d("2026-10-16")))
        val op = forecast(moved).op(OperationSource.RULE, 2, "2026-10-16")
        assertEquals(d("2026-10-15"), op.nominalDate)
        val back = moved.apply(moved.move(op, d("2026-10-15")))
        assertTrue(back.edits.isEmpty(), "дата как по плану — исключение не хранится")
    }

    @Test
    fun amountThisTimeOnly() {
        val f = forecast()
        val loan = f.op(OperationSource.RULE, 2, "2026-10-15")
        val after = roundTrip(base.setAmount(loan, rub(25_000)))
        val g = forecast(after)
        assertEquals(rub(25_000), g.op(OperationSource.RULE, 2, "2026-10-15").amount)
        assertEquals(rub(20_000), g.op(OperationSource.RULE, 2, "2026-11-15").amount, "следующие — как были")
    }

    @Test
    fun amountFromThisTimeSplitsRule() {
        val f = forecast()
        val nov = f.op(OperationSource.RULE, 2, "2026-11-15")
        val after = roundTrip(base.setAmountFrom(nov, rub(22_000)))
        val g = forecast(after)
        val loans = g.operations.filter { it.categoryId == LOAN }.map { it.date.toString() to it.amount }
        assertEquals(
            listOf("2026-10-15" to rub(20_000), "2026-11-15" to rub(22_000), "2026-12-15" to rub(22_000)),
            loans,
        )
        val old = after.rules.single { it.id == 2L }
        assertEquals(RuleEnd.OnDate(d("2026-11-14")), old.end)
        val new = after.rules.single { r -> base.rules.none { it.id == r.id } }
        assertTrue(new.id >= TimeIds.FIRST, "новое правило — новый номер")
    }

    @Test
    fun amountFromFirstOccurrenceChangesWholeRule() {
        val f = forecast()
        val oct = f.op(OperationSource.RULE, 2, "2026-10-15")
        val after = roundTrip(base.setAmountFrom(oct, rub(22_000)))
        assertEquals(3, after.rules.size)
        assertEquals(rub(22_000), after.rules.single { it.id == 2L }.amount)
    }

    @Test
    fun amountFromKeepsMarksOfFollowingOccurrences() {
        // Декабрьский платёж уже отмечен (оплатили заранее) — после смены суммы с ноября отметка остаётся,
        // а сумма прежняя: факт — история.
        val f = forecast()
        val marked = base.apply(base.setStatus(f.op(OperationSource.RULE, 2, "2026-12-15"), OpStatus.FACT))
        val nov = forecast(marked).op(OperationSource.RULE, 2, "2026-11-15")
        val after = roundTrip(marked.setAmountFrom(nov, rub(22_000)), marked)
        val newRule = after.rules.single { r -> marked.rules.none { it.id == r.id } }.id
        val dec = forecast(after).op(OperationSource.RULE, newRule, "2026-12-15")
        assertEquals(OpStatus.FACT, dec.status)
        assertEquals(rub(20_000), dec.amount)
    }

    @Test
    fun moveFromShiftsMonthlySchedule() {
        val f = forecast()
        val nov = f.op(OperationSource.RULE, 2, "2026-11-15")
        val later = forecast(roundTrip(base.moveFrom(nov, d("2026-11-17"))))
        assertEquals(listOf("2026-10-15", "2026-11-17", "2026-12-17"), later.operations.filter { it.categoryId == LOAN }.map { it.date.toString() })
        val earlier = forecast(roundTrip(base.moveFrom(nov, d("2026-11-13"))))
        assertEquals(listOf("2026-10-15", "2026-11-13", "2026-12-13"), earlier.operations.filter { it.categoryId == LOAN }.map { it.date.toString() })
    }

    @Test
    fun moveFromShiftsWeekday() {
        val f = forecast()
        val sat = f.op(OperationSource.RULE, 3, "2026-10-17")
        val g = forecast(roundTrip(base.moveFrom(sat, d("2026-10-18"))))
        val dates = g.operations.filter { it.categoryId == FOOD && it.source == OperationSource.RULE }.map { it.date }.take(4)
        assertEquals(listOf(d("2026-10-10"), d("2026-10-18"), d("2026-10-25"), d("2026-11-01")), dates)
        assertTrue(base.canMoveFrom(sat))
    }

    @Test
    fun dailyCannotMoveFrom() {
        val daily = base.copy(rules = base.rules + rule(9, FOOD, rub(100), Schedule.Daily, "2026-10-06"))
        val f = forecast(daily)
        assertFalse(daily.canMoveFrom(f.op(OperationSource.RULE, 9, "2026-10-13")))
    }

    @Test
    fun deleteOneOffAndRuleFromDate() {
        val f = forecast()
        val purchase = f.op(OperationSource.ONE_OFF, 1, "2026-10-20")
        assertTrue(roundTrip(base.delete(purchase)).oneOffs.isEmpty())

        val nov = f.op(OperationSource.RULE, 2, "2026-11-15")
        val after = roundTrip(base.delete(nov))
        assertEquals(listOf("2026-10-15"), forecast(after).operations.filter { it.categoryId == LOAN }.map { it.date.toString() })
    }

    @Test
    fun deleteRuleFromFirstOccurrenceRemovesItWithExceptions() {
        val f = forecast()
        val marked = base.apply(base.setStatus(f.op(OperationSource.RULE, 2, "2026-11-15"), OpStatus.FACT))
        val oct = forecast(marked).op(OperationSource.RULE, 2, "2026-10-15")
        val after = roundTrip(marked.delete(oct), marked)
        assertTrue(after.rules.none { it.id == 2L })
        assertTrue(after.edits.isEmpty())
    }

    @Test
    fun addOneOffPastIsFactFutureIsPlan() {
        val fact = base.addOneOff(d("2026-10-12"), rub(350), FOOD, " кофе ", today).oneOffs.values.single()!!
        assertEquals(OpStatus.FACT, fact.status)
        assertNull(fact.plannedAmount, "трата по факту — без плана")
        assertEquals("кофе", fact.note)
        assertTrue(fact.id >= TimeIds.FIRST && base.oneOffs.none { it.id == fact.id }, "новый номер, не из старых")
        val plan = base.addOneOff(d("2026-10-13"), rub(350), FOOD, "", today).oneOffs.values.single()!!
        assertEquals(OpStatus.PLAN, plan.status)
        assertEquals(rub(350), plan.plannedAmount)
        roundTrip(base.addOneOff(d("2026-10-13"), rub(350), FOOD, "", today))
    }

    @Test
    fun oneOffAmountAndPlan() {
        val f = forecast()
        val purchase = f.op(OperationSource.ONE_OFF, 1, "2026-10-20")
        val replanned = roundTrip(base.setAmount(purchase, rub(4_000))).oneOffs.single()
        assertEquals(rub(4_000), replanned.plannedAmount, "в плане — план меняется вместе с суммой")
        val done = base.apply(base.setStatus(purchase, OpStatus.FACT))
        val fact = done.apply(done.setAmount(forecast(done).op(OperationSource.ONE_OFF, 1, "2026-10-20"), rub(3_400))).oneOffs.single()
        assertEquals(rub(3_400), fact.amount)
        assertEquals(rub(3_000), fact.plannedAmount, "у факта план остаётся — для «план и факт»")
    }

    @Test
    fun noteEqualToRuleNoteIsNotStored() {
        val withNote = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(note = "Банк") else it })
        val loan = forecast(withNote).op(OperationSource.RULE, 2, "2026-10-15")
        assertTrue(withNote.apply(withNote.setNote(loan, "Банк")).edits.isEmpty())
        val noted = roundTrip(withNote.setNote(loan, "досрочно"), withNote)
        assertEquals("досрочно", forecast(noted).op(OperationSource.RULE, 2, "2026-10-15").note)
    }

    @Test
    fun allAsPlannedMarksUnchecked() {
        val f = forecast()
        // Не отмечены 10.10: зарплата и еда.
        assertEquals(2, f.unchecked().size)
        val after = roundTrip(base.editAll(f.unchecked()) { setStatus(it, OpStatus.FACT) })
        assertTrue(forecast(after).unchecked().isEmpty())
    }

    @Test
    fun consequenceShowsMonthEndAndBottom() {
        val f = forecast()
        val loan = f.op(OperationSource.RULE, 2, "2026-10-15")
        val c = f.consequence(base.setAmount(loan, rub(25_000)), loan.date)
        assertEquals(d("2026-10-31"), c.date)
        assertEquals(rub(-5_000), c.after!! - c.before!!)
        assertTrue(c.balanceChanged)
        assertTrue(c.text().startsWith("К концу октября — на 5") && "меньше" in c.text(), c.text())
        assertTrue(c.short()!!.startsWith("самый низкий остаток — на ") || c.short()!!.startsWith("к концу октября — на "), c.short())
        val none = f.consequence(Change(), loan.date)
        assertNull(none.short())
        assertEquals("Прогноз не изменится.", none.text())
    }

    @Test
    fun frequentCategoriesByRecentUse() {
        val f = forecast()
        // Расходы: еда была 10.10 (прошлое), кредит — только впереди.
        assertEquals(listOf(FOOD, LOAN), f.frequentCategories(SectionKind.EXPENSE).map { it.id })
        assertEquals(listOf(SALARY), f.frequentCategories(SectionKind.INCOME).map { it.id })
    }

    // ——— Найдено при проверке: перенос «всех следующих», последний платёж, двойное касание ———

    @Test
    fun moveFromKeepsMarksOfFollowingOccurrences() {
        // Ноябрь отмечен с другой суммой и заметкой, декабрь пропущен — после переноса на 17-е это сохраняется.
        var b = base
        val nov = forecast(b).op(OperationSource.RULE, 2, "2026-11-15")
        b = b.apply(b.setStatus(nov, OpStatus.FACT))
        b = b.apply(b.setAmount(forecast(b).op(OperationSource.RULE, 2, "2026-11-15"), rub(21_000)))
        b = b.apply(b.setNote(forecast(b).op(OperationSource.RULE, 2, "2026-11-15"), "чек"))
        b = b.apply(b.setStatus(forecast(b).op(OperationSource.RULE, 2, "2026-12-15"), OpStatus.SKIPPED))
        val after = roundTrip(b.moveFrom(forecast(b).op(OperationSource.RULE, 2, "2026-11-15"), d("2026-11-17")), b)
        val g = forecast(after)
        val moved = g.operations.single { it.categoryId == LOAN && it.date == d("2026-11-17") }
        assertEquals(OpStatus.FACT, moved.status)
        assertEquals(rub(21_000), moved.amount)
        assertEquals("чек", moved.note)
        assertEquals(OpStatus.SKIPPED, g.operations.single { it.categoryId == LOAN && it.date == d("2026-12-17") }.status)
    }

    @Test
    fun moveFromFurtherThanOnePeriod() {
        val f = forecast()
        val far = forecast(roundTrip(base.moveFrom(f.op(OperationSource.RULE, 2, "2026-11-15"), d("2026-12-17"))))
        assertEquals(listOf("2026-10-15", "2026-12-17"), far.operations.filter { it.categoryId == LOAN }.map { it.date.toString() })
        val sat = f.op(OperationSource.RULE, 3, "2026-10-17")
        val sunday = forecast(roundTrip(base.moveFrom(sat, d("2026-10-25"))))
        val food = sunday.operations.filter { it.categoryId == FOOD && it.source == OperationSource.RULE }.map { it.date }
        assertEquals(listOf(d("2026-10-10"), d("2026-10-25"), d("2026-11-01")), food.take(3))
    }

    @Test
    fun moveFromShiftsEndDate() {
        // Платёж 10-го до 20.12: декабрьский переносим на 25.12 «и все следующие» — он остаётся, а не пропадает.
        val ending = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(schedule = Schedule.MonthlyOnDay(10), start = d("2026-10-10"), end = RuleEnd.OnDate(d("2026-12-20"))) else it })
        val dec = forecast(ending).op(OperationSource.RULE, 2, "2026-12-10")
        val after = forecast(roundTrip(ending.moveFrom(dec, d("2026-12-25")), ending))
        assertEquals(listOf("2026-10-10", "2026-11-10", "2026-12-25"), after.operations.filter { it.categoryId == LOAN }.map { it.date.toString() })
    }

    @Test
    fun weeklyCannotMoveOntoItsOtherDay() {
        val monWed = base.copy(rules = base.rules + rule(9, FOOD, rub(100), Schedule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)), "2026-10-12"))
        val mon = forecast(monWed).op(OperationSource.RULE, 9, "2026-10-19")
        assertFalse(monWed.canMoveFrom(mon, d("2026-10-21")), "понедельники пропали бы")
        assertTrue(monWed.canMoveFrom(mon, d("2026-10-20")))
    }

    @Test
    fun amountFromOnLastPaymentChangesIt() {
        val loan = base.copy(rules = base.rules.map { if (it.id == 2L) it.copy(end = RuleEnd.AfterCount(3), lastAmount = rub(5_000)) else it })
        val dec = forecast(loan).op(OperationSource.RULE, 2, "2026-12-15")
        assertEquals(rub(5_000), dec.amount)
        val after = forecast(roundTrip(loan.setAmountFrom(dec, rub(6_000)), loan))
        assertEquals(rub(6_000), after.operations.single { it.categoryId == LOAN && it.date == d("2026-12-15") }.amount)
    }

    @Test
    fun toggleUsesCurrentDataNotStaleScreen() {
        val stale = forecast().op(OperationSource.RULE, 2, "2026-10-15") // на экране — план
        val done = base.apply(base.toggleDone(stale))
        // Второе касание по той же (устаревшей) операции — обратно в план, а не ещё раз «прошло».
        val back = done.apply(done.toggleDone(stale))
        assertTrue(back.edits.isEmpty())
    }
}
