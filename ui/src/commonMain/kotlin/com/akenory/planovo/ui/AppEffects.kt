package com.akenory.planovo.ui

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.ReminderKind

/** Что делает приложение вокруг экранов: виджеты, «Угроза», расписание, автокопия (в тестах — ничего). */
interface AppEffects {
    /** Новый прогноз (правка, новый день): обновить виджеты, проверить «Угрозу». */
    fun onForecast(forecast: Forecast) {}

    /** Поменялось то, что видно в виджетах помимо данных («глаз»). */
    fun onWidgetsChanged() {}

    /** Включили, выключили или перенесли напоминание. */
    fun onReminderChanged(kind: ReminderKind) {}

    /** Автокопия сейчас; ошибка понятным текстом или null. */
    suspend fun backupNow(): String? = null

    object None : AppEffects
}
