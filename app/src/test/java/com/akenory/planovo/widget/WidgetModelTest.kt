package com.akenory.planovo.widget

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.home
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.calc.waiting
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.edit.find
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ТЗ 13: виджет показывает те же числа, что и главная. */
class WidgetModelTest {
    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")) { "нет эталонного файла" }.readText(),
    ).withBuiltInCalendar()

    @Test
    fun sameNumbersAsHome() {
        for (day in listOf(LocalDate(2026, 10, 8), LocalDate(2026, 11, 20), LocalDate(2027, 3, 1))) {
            val f = Forecast(budget, day)
            val home = f.home()
            val widget = WidgetModel.of(f, hide = false)
            assertEquals("свободные деньги на $day", home.balance, widget.balance)
            assertEquals("дно на $day", home.bottom?.point?.balance, widget.bottom)
            assertEquals("дата дна на $day", home.bottom?.point?.date, widget.bottomDate)
            assertEquals("конец месяца на $day", f.monthSummary(day.yearMonth).endBalance, widget.monthEnd)
            // Ближайшая крупная операция — та же, что первой стоит в «Ближайших крупных» на главной.
            val firstUpcoming = home.upcoming.firstOrNull()?.operations?.firstOrNull()
            if (firstUpcoming != null && widget.nextDate != null) assertTrue(widget.nextDate!! <= firstUpcoming.date)
        }
    }

    /** «Прошло» из уведомления (этап 25): отмечает только то, что ещё в плане, и ничего не трогает второй раз. */
    @Test
    fun passedMarksOnlyWhatIsStillPlanned() {
        val f = Forecast(budget, LocalDate(2026, 10, 12))
        val ops = f.waiting().payments.take(3)
        assertEquals("в примере мало платежей", 3, ops.size)
        val refs = ops.map { encodeRef(OpRef.of(it)) }
        // Пока уведомление висело, второй платёж пропустили в приложении.
        val changed = budget.apply(budget.setStatus(ops[1], OpStatus.SKIPPED))
        val now = Forecast(changed, f.today)
        val done = Forecast(changed.apply(now.markPassed(refs + "мусор")), f.today)
        assertEquals(listOf(OpStatus.FACT, OpStatus.SKIPPED, OpStatus.FACT), ops.map { done.find(OpRef.of(it))!!.status })
        assertTrue("второе касание ничего не меняет", done.markPassed(refs).isEmpty)
    }

    /** Начатый бюджет недели одним касанием не отметить: потратили остаток или нет — спросит Planovo. */
    @Test
    fun runningBudgetIsNotAOneTapCheck() {
        for (day in listOf(LocalDate(2026, 10, 8), LocalDate(2026, 10, 14), LocalDate(2026, 11, 20))) {
            val f = Forecast(budget, day)
            WidgetModel.of(f, hide = false).todayOps.forEach { op ->
                assertEquals("${op.title} на $day", f.find(decodeRef(op.ref)!!)!!.isRunning, op.running)
            }
        }
    }

    @Test
    fun hiddenAmountsAreDots() {
        val widget = WidgetModel.of(Forecast(budget, LocalDate(2026, 10, 8)), hide = true)
        assertEquals("•••••", widget.money(widget.balance))
    }
}
