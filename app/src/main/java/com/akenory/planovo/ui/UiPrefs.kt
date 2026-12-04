package com.akenory.planovo.ui

import android.content.Context
import com.akenory.planovo.core.calc.ReminderKind

/** Удобства и настройки телефона, которые помнятся между запусками. */
class UiPrefs(context: Context) : PrefsStore {
    private val prefs = context.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)

    override var hideAmounts: Boolean
        get() = prefs.getBoolean(HIDE_AMOUNTS, false)
        set(value) = prefs.edit().putBoolean(HIDE_AMOUNTS, value).apply()

    override var monthView: Boolean
        get() = prefs.getBoolean(MONTH_VIEW, false)
        set(value) = prefs.edit().putBoolean(MONTH_VIEW, value).apply()

    /** Период графика на главной: имя из ChartRange. */
    override var chartRange: String?
        get() = prefs.getString(CHART_RANGE, null)
        set(value) = prefs.edit().putString(CHART_RANGE, value).apply()

    /** Последняя замеченная «угроза» — дата первого дня ниже «минус лимит» (чтобы напомнить один раз). */
    var threatDate: String?
        get() = prefs.getString(THREAT_DATE, null)
        set(value) = prefs.edit().putString(THREAT_DATE, value).apply()

    /** Спрашивали ли разрешение на уведомления (Android 13+) — спрашиваем сами один раз. */
    var askedNotifications: Boolean
        get() = prefs.getBoolean(ASKED_NOTIFICATIONS, false)
        set(value) = prefs.edit().putBoolean(ASKED_NOTIFICATIONS, value).apply()

    override fun device(): DevicePrefs = DevicePrefs(
        theme = ThemeMode.entries.firstOrNull { it.name == prefs.getString(THEME, null) } ?: ThemeMode.SYSTEM,
        reminders = ReminderKind.entries.associateWith { prefs.getBoolean(REMINDER_ON + it.name, true) },
        reminderTimes = ReminderKind.entries.associateWith { k ->
            prefs.getInt(REMINDER_TIME + k.name, DevicePrefs.DEFAULT_TIMES[k] ?: 9 * 60)
        },
        backupFolder = prefs.getString(BACKUP_FOLDER, null),
        lastAutoBackup = prefs.getLong(LAST_AUTO_BACKUP, 0L),
        autoBackupError = prefs.getString(AUTO_BACKUP_ERROR, null),
        secure = prefs.getBoolean(SECURE, false),
        grid = prefs.getBoolean(GRID, true),
        partnerSpends = prefs.getBoolean(PARTNER_SPENDS, false),
        detailedHome = prefs.getBoolean(DETAILED_HOME, false),
        weekDay = prefs.getInt(WEEK_DAY, 7).coerceIn(1, 7),
        resultsSeen = prefs.getString(RESULTS_SEEN, "") ?: "",
        ownAccounts = prefs.getStringSet(OWN_ACCOUNTS, null).orEmpty().toSet(),
        adviceHidden = prefs.getStringSet(ADVICE_HIDDEN, null).orEmpty().toSet(),
    )

    override fun setTheme(mode: ThemeMode) = prefs.edit().putString(THEME, mode.name).apply()
    override fun setSecure(on: Boolean) = prefs.edit().putBoolean(SECURE, on).apply()
    override fun setGrid(on: Boolean) = prefs.edit().putBoolean(GRID, on).apply()
    override fun setPartnerSpends(on: Boolean) = prefs.edit().putBoolean(PARTNER_SPENDS, on).apply()
    override fun setDetailedHome(on: Boolean) = prefs.edit().putBoolean(DETAILED_HOME, on).apply()
    override fun setWeekDay(day: Int) = prefs.edit().putInt(WEEK_DAY, day.coerceIn(1, 7)).apply()
    override fun setResultsSeen(month: String) = prefs.edit().putString(RESULTS_SEEN, month).apply()
    override fun setOwnAccounts(keys: Set<String>) = prefs.edit().putStringSet(OWN_ACCOUNTS, keys).apply()
    override fun setAdviceHidden(entries: Set<String>) = prefs.edit().putStringSet(ADVICE_HIDDEN, entries).apply()
    override fun importDraft(): String? = prefs.getString(IMPORT_DRAFT, null)
    override fun setImportDraft(text: String?) = prefs.edit().putString(IMPORT_DRAFT, text).apply()
    override fun setReminder(kind: ReminderKind, on: Boolean) = prefs.edit().putBoolean(REMINDER_ON + kind.name, on).apply()
    override fun setReminderTime(kind: ReminderKind, minutes: Int) = prefs.edit().putInt(REMINDER_TIME + kind.name, minutes).apply()
    fun setBackupFolder(uri: String?) = prefs.edit().putString(BACKUP_FOLDER, uri).apply()

    /** День, за который напоминание уже показали (чтобы после переноса времени не прийти дважды). */
    fun lastShown(kind: ReminderKind): String? = prefs.getString(LAST_SHOWN + kind.name, null)
    fun setLastShown(kind: ReminderKind, day: String) = prefs.edit().putString(LAST_SHOWN + kind.name, day).apply()

    fun setAutoBackupResult(at: Long, error: String?) {
        prefs.edit().apply {
            if (error == null) putLong(LAST_AUTO_BACKUP, at)
            putString(AUTO_BACKUP_ERROR, error)
        }.apply()
    }

    private companion object {
        const val HIDE_AMOUNTS = "hide_amounts"
        const val MONTH_VIEW = "month_view"
        const val CHART_RANGE = "chart_range"
        const val THREAT_DATE = "threat_date"
        const val ASKED_NOTIFICATIONS = "asked_notifications"
        const val THEME = "theme"
        const val REMINDER_ON = "reminder_on_"
        const val REMINDER_TIME = "reminder_time_"
        const val BACKUP_FOLDER = "backup_folder"
        const val LAST_AUTO_BACKUP = "last_auto_backup"
        const val AUTO_BACKUP_ERROR = "auto_backup_error"
        const val LAST_SHOWN = "reminder_shown_"
        const val SECURE = "secure"
        const val GRID = "paper_grid"
        const val PARTNER_SPENDS = "partner_spends"
        const val DETAILED_HOME = "detailed_home"
        const val WEEK_DAY = "week_review_day"
        const val RESULTS_SEEN = "month_results_seen"
        const val OWN_ACCOUNTS = "statement_own_accounts"
        const val ADVICE_HIDDEN = "advice_hidden"
        const val IMPORT_DRAFT = "statement_draft"
    }
}
