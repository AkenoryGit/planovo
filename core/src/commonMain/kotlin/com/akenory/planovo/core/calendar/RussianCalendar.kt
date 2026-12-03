package com.akenory.planovo.core.calendar

import com.akenory.planovo.core.model.CalendarDay
import kotlinx.datetime.LocalDate

/**
 * Встроенный производственный календарь РФ (ТЗ 4.1: «встроен, можно править»).
 * 2026 — постановление Правительства РФ от 24.09.2025 № 1466.
 * 2027 — постановление от 17.09.2026 № 1187 (рабочая суббота 20 февраля).
 * 2028 — предварительно, по ст. 112 ТК РФ: праздник в выходной переносится на следующий
 * рабочий день; переносы январских выходных утвердят осенью 2027 — тогда обновить.
 */
object RussianCalendar {
    /** До какого года календарь утверждён постановлением; дальше — предварительный. */
    const val CONFIRMED_THROUGH = 2027

    private const val NEW_YEAR = "Новогодние каникулы"
    private const val CHRISTMAS = "Рождество Христово"
    private const val FEB23 = "День защитника Отечества"
    private const val MAR8 = "Международный женский день"
    private const val MAY1 = "Праздник Весны и Труда"
    private const val MAY9 = "День Победы"
    private const val JUN12 = "День России"
    private const val NOV4 = "День народного единства"

    private fun off(date: String, name: String) = CalendarDay(LocalDate.parse(date), name)
    private fun moved(date: String, from: String) = CalendarDay(LocalDate.parse(date), "Перенос выходного ($from)")
    private fun working(date: String, to: String) = CalendarDay(LocalDate.parse(date), "Рабочий день (выходной перенесён на $to)", workday = true)

    val days: List<CalendarDay> = listOf(
        // 2026
        off("2026-01-01", NEW_YEAR), off("2026-01-02", NEW_YEAR), off("2026-01-03", NEW_YEAR),
        off("2026-01-04", NEW_YEAR), off("2026-01-05", NEW_YEAR), off("2026-01-06", NEW_YEAR),
        off("2026-01-07", CHRISTMAS), off("2026-01-08", NEW_YEAR), moved("2026-01-09", "с 3 января"),
        off("2026-02-23", FEB23),
        off("2026-03-08", MAR8), moved("2026-03-09", "с 8 марта"),
        off("2026-05-01", MAY1),
        off("2026-05-09", MAY9), moved("2026-05-11", "с 9 мая"),
        off("2026-06-12", JUN12),
        off("2026-11-04", NOV4),
        moved("2026-12-31", "с 4 января"),
        // 2027
        off("2027-01-01", NEW_YEAR), off("2027-01-02", NEW_YEAR), off("2027-01-03", NEW_YEAR),
        off("2027-01-04", NEW_YEAR), off("2027-01-05", NEW_YEAR), off("2027-01-06", NEW_YEAR),
        off("2027-01-07", CHRISTMAS), off("2027-01-08", NEW_YEAR),
        working("2027-02-20", "22 февраля"), moved("2027-02-22", "с 20 февраля"), off("2027-02-23", FEB23),
        off("2027-03-08", MAR8),
        off("2027-05-01", MAY1), moved("2027-05-03", "с 1 мая"),
        off("2027-05-09", MAY9), moved("2027-05-10", "с 9 мая"),
        off("2027-06-12", JUN12), moved("2027-06-14", "с 12 июня"),
        off("2027-11-04", NOV4), moved("2027-11-05", "со 2 января"),
        moved("2027-12-31", "с 3 января"),
        // 2028 — предварительно
        off("2028-01-01", NEW_YEAR), off("2028-01-02", NEW_YEAR), off("2028-01-03", NEW_YEAR),
        off("2028-01-04", NEW_YEAR), off("2028-01-05", NEW_YEAR), off("2028-01-06", NEW_YEAR),
        off("2028-01-07", CHRISTMAS), off("2028-01-08", NEW_YEAR),
        off("2028-02-23", FEB23),
        off("2028-03-08", MAR8),
        off("2028-05-01", MAY1),
        off("2028-05-09", MAY9),
        off("2028-06-12", JUN12),
        off("2028-11-04", NOV4), moved("2028-11-06", "с 4 ноября"),
    )
}
