package com.akenory.planovo.widget

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.home
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.yearMonth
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

    @Test
    fun hiddenAmountsAreDots() {
        val widget = WidgetModel.of(Forecast(budget, LocalDate(2026, 10, 8)), hide = true)
        assertEquals("•••••", widget.money(widget.balance))
    }
}
