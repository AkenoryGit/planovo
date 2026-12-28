package com.akenory.planovo.ui

import com.akenory.planovo.core.calc.Reminder
import com.akenory.planovo.core.calc.ReminderKind
import kotlinx.datetime.LocalDate

/**
 * Какой экран открыть по касанию уведомления или виджета (ТЗ 8: «касание открывает нужный экран,
 * а не главную»). Передаётся в MainActivity строкой в [EXTRA].
 */
sealed interface OpenRequest {
    data object QuickAdd : OpenRequest
    data class Feed(val date: LocalDate) : OpenRequest

    /** Вчерашние платежи без отметки — «Разбор» (до этапа 25 — отдельный список «Не отмечено»). */
    data object Unchecked : OpenRequest
    data object Adjustment : OpenRequest
    data object Home : OpenRequest

    /** «Разбор» (этапы 15а и 25): и раз в неделю, и после перерыва. */
    data object Week : OpenRequest

    /** Итоги месяца (1-го числа). */
    data object MonthResults : OpenRequest

    fun encode(): String = when (this) {
        QuickAdd -> "quick_add"
        is Feed -> "feed:$date"
        Unchecked -> "unchecked"
        Adjustment -> "adjustment"
        Home -> "home"
        Week -> "week"
        MonthResults -> "month_results"
    }

    companion object {
        const val EXTRA = "planovo.open"

        fun parse(text: String?): OpenRequest? = when {
            text == null -> null
            text == "quick_add" -> QuickAdd
            text == "unchecked" -> Unchecked
            text == "adjustment" -> Adjustment
            text == "home" -> Home
            text == "week" -> Week
            text == "month_results" -> MonthResults
            text.startsWith("feed:") -> runCatching { Feed(LocalDate.parse(text.removePrefix("feed:"))) }.getOrNull()
            else -> null
        }
    }
}

/** Куда ведёт касание уведомления (ТЗ 8): быстрое добавление, лента на дату, «Разбор», сверка. */
fun Reminder.openRequest(): OpenRequest = when (kind) {
    ReminderKind.ENTER_SPENDING -> OpenRequest.QuickAdd
    ReminderKind.BIG_DAY, ReminderKind.THREAT -> date?.let { OpenRequest.Feed(it) } ?: OpenRequest.Home
    ReminderKind.UNCHECKED -> OpenRequest.Unchecked
    ReminderKind.CHECK_BANK -> OpenRequest.Adjustment
    ReminderKind.WEEK_REVIEW -> OpenRequest.Week
    ReminderKind.MONTH_RESULTS -> OpenRequest.MonthResults
}
