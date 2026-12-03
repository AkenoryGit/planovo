package com.akenory.planovo.core.calendar

import com.akenory.planovo.core.isWeekend
import com.akenory.planovo.core.model.CalendarDay
import kotlinx.datetime.LocalDate

/**
 * Рабочие и нерабочие дни по производственному календарю: суббота и воскресенье — выходные,
 * если календарь не говорит иначе (рабочая суббота при переносе), праздники и перенесённые
 * выходные — нерабочие.
 */
class WorkCalendar(days: List<CalendarDay>) {
    private val dayOff: Set<LocalDate> = days.filter { !it.workday }.mapTo(HashSet()) { it.date }
    private val workingWeekend: Set<LocalDate> = days.filter { it.workday }.mapTo(HashSet()) { it.date }
    private val names: Map<LocalDate, String> = days.associate { it.date to it.name }

    fun isWorkday(date: LocalDate): Boolean = when (date) {
        in workingWeekend -> true
        in dayOff -> false
        else -> !date.isWeekend
    }

    /** Название праздника или переноса; null — обычный день. */
    fun nameOf(date: LocalDate): String? = names[date]

    companion object {
        /** Без праздников: выходные только суббота и воскресенье. */
        val WEEKENDS_ONLY = WorkCalendar(emptyList())
    }
}
