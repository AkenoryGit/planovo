package com.akenory.planovo.ui

import com.akenory.planovo.core.calc.ReminderKind

/** Тема: как в телефоне, всегда светлая или всегда тёмная (ТЗ 7). */
enum class ThemeMode(val title: String) { SYSTEM("Как в телефоне"), LIGHT("Светлая"), DARK("Тёмная") }

/**
 * Настройки этого телефона (не бюджета: в копию не идут): тема, клетка, уведомления
 * и их время, папка автокопий. Снимок — чтобы экран настроек обновлялся сам.
 */
data class DevicePrefs(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val reminders: Map<ReminderKind, Boolean> = ReminderKind.entries.associateWith { true },
    /** Минуты от полуночи. У «Угрозы» времени нет — она приходит после правки. */
    val reminderTimes: Map<ReminderKind, Int> = DEFAULT_TIMES,
    /** Папка автокопий (документ-дерево системы); null — не выбрана. */
    val backupFolder: String? = null,
    /** Когда была последняя автокопия (миллисекунды); 0 — не было. */
    val lastAutoBackup: Long = 0L,
    /** Почему последняя автокопия не удалась; null — всё хорошо. */
    val autoBackupError: String? = null,
    /** Скрывать экран в недавних (и запретить снимки экрана) — ТЗ 11, по умолчанию выключено. */
    val secure: Boolean = false,
    /** «Клетка на фоне» (ТЗ дизайна 7): по умолчанию включена; выключена — чистая бумага, поля остаются. */
    val grid: Boolean = true,
    /** Уведомлять о крупных тратах других участников семьи (ТЗ «для двоих»): по умолчанию выключено. */
    val partnerSpends: Boolean = false,
) {
    fun isOn(kind: ReminderKind): Boolean = reminders[kind] ?: true
    fun timeOf(kind: ReminderKind): Int = reminderTimes[kind] ?: DEFAULT_TIMES[kind] ?: 9 * 60

    companion object {
        /** Время по ТЗ 8: траты — 21:00, крупный день — 20:00, не отмечено — 9:00, сверка — 10:00. */
        val DEFAULT_TIMES: Map<ReminderKind, Int> = mapOf(
            ReminderKind.ENTER_SPENDING to 21 * 60,
            ReminderKind.BIG_DAY to 20 * 60,
            ReminderKind.UNCHECKED to 9 * 60,
            ReminderKind.CHECK_BANK to 10 * 60,
        )
    }
}
