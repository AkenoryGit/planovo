package com.akenory.planovo.ui.plan

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Черновик редактора регулярной: проверка полей и сборка правила (без Android). */
class RuleDraftTest {
    private val today = LocalDate(2026, 10, 9)

    @Test
    fun newDraftNeedsCategoryAndAmount() {
        val d = RuleDraft.new(today)
        assertEquals(setOf(Field.CATEGORY, Field.AMOUNT), d.errors.keys)
        assertNull(d.toRule())
        val ok = d.copy(categoryId = 21, amount = "20 000")
        assertTrue(ok.isValid)
        val r = ok.toRule()!!
        assertEquals(Schedule.MonthlyOnDay(9), r.schedule)
        assertEquals(Money.rub(20_000), r.amount)
        assertEquals(RuleEnd.Never, r.end)
    }

    @Test
    fun fieldErrors() {
        val base = RuleDraft.new(today).copy(categoryId = 21, amount = "500")
        assertEquals("Число от 1 до 31", base.copy(day = "32").errors[Field.DAY])
        assertEquals("В этом месяце нет такого числа", base.copy(type = ScheduleType.YEARLY, month = 2, day = "30").errors[Field.DAY])
        assertEquals("Выберите хотя бы один день", base.copy(type = ScheduleType.WEEKLY, weekdays = emptySet()).errors[Field.WEEKDAYS])
        assertEquals("Интервал — от 1 дня", base.copy(type = ScheduleType.EVERY_N, everyN = "0").errors[Field.EVERY_N])
        assertEquals("Конец раньше начала", base.copy(endType = EndType.DATE, endDate = LocalDate(2026, 10, 1)).errors[Field.END_DATE])
        assertEquals("Сколько раз — от 1", base.copy(endType = EndType.COUNT, count = "").errors[Field.COUNT])
        assertEquals("Не похоже на сумму", base.copy(endType = EndType.COUNT, count = "3", lastAmount = "abc").errors[Field.LAST_AMOUNT])
        assertEquals("Сумма больше нуля", base.copy(amount = "0").errors[Field.AMOUNT])
    }

    @Test
    fun weeklyAndLoanWithLastPayment() {
        val d = RuleDraft.new(today).copy(
            categoryId = 21, amount = "1 000,50", type = ScheduleType.WEEKLY, weekdays = setOf(6, 7),
            endType = EndType.COUNT, count = "42", lastAmount = "3 208,87", shift = com.akenory.planovo.core.model.WeekendShift.PREVIOUS_WORKDAY,
        )
        val r = d.toRule()!!
        assertEquals(Schedule.Weekly(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)), r.schedule)
        assertEquals(Money(100_050), r.amount)
        assertEquals(RuleEnd.AfterCount(42), r.end)
        assertEquals(Money(320_887), r.lastAmount)
    }

    @Test
    fun everyDemoRuleRoundTrips() {
        // Черновик из правила и обратно — то же правило (для всех 59 регулярных демо-семьи).
        val budget = PlanovoFile.decode(requireNotNull(javaClass.getResource("/golden/demo.planovo.json")).readText())
        budget.rules.forEach { r -> assertEquals(r, RuleDraft.of(r, budget).toRule(), "регулярная ${r.id}") }
    }
}
