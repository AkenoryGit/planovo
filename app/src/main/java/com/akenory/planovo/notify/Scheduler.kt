package com.akenory.planovo.notify

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.ui.DevicePrefs
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Расписание (WorkManager): напоминания в своё время и ежедневная работа после полуночи (виджеты,
 * «Угроза», автокопия). Каждая задача — разовая на ближайший срок; отработав, ставит следующую.
 * Имя задачи содержит дату, поэтому повторный вызов при запуске приложения дублей не делает.
 */
object Scheduler {
    /** Напоминания по времени; «Угроза» приходит после правок, а не по часам. */
    val TIMED = listOf(ReminderKind.ENTER_SPENDING, ReminderKind.BIG_DAY, ReminderKind.UNCHECKED, ReminderKind.CHECK_BANK)

    /** Ежедневная работа — в 00:05, после смены даты. */
    private const val DAILY_MINUTES = 5

    internal const val KIND = "kind"
    internal const val AT = "at"
    private const val DAILY = "daily"

    private fun tag(kind: ReminderKind) = "reminder-${kind.name}"

    /** При запуске: всё, что включено, — в расписании; выключенное — снято. */
    fun ensureAll(context: Context, prefs: DevicePrefs, now: LocalDateTime = LocalDateTime.now()) {
        for (kind in TIMED) {
            if (prefs.isOn(kind)) schedule(context, kind, prefs.timeOf(kind), now) else cancel(context, kind)
        }
        scheduleDaily(context, now)
    }

    /** После смены в настройках: снять прежнее и поставить заново. */
    fun reschedule(context: Context, kind: ReminderKind, prefs: DevicePrefs) {
        if (kind !in TIMED) return
        cancel(context, kind)
        if (prefs.isOn(kind)) schedule(context, kind, prefs.timeOf(kind), LocalDateTime.now())
    }

    /**
     * Поставить напоминание на ближайшее [minutes] позже [after]. Задержка — от настоящего «сейчас»,
     * поэтому напоминание приходит ровно в своё время, даже если [after] — «чуть позже этого запуска».
     */
    fun schedule(context: Context, kind: ReminderKind, minutes: Int, after: LocalDateTime) {
        val at = nextAt(after, minutes)
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(Duration.between(LocalDateTime.now(), at).toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(KIND to kind.name, AT to at.toString()))
            .addTag(tag(kind))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("${tag(kind)}-${at.toLocalDate()}", ExistingWorkPolicy.KEEP, request)
    }

    private fun cancel(context: Context, kind: ReminderKind) {
        WorkManager.getInstance(context).cancelAllWorkByTag(tag(kind))
    }

    fun scheduleDaily(context: Context, after: LocalDateTime) {
        val at = nextAt(after, DAILY_MINUTES)
        val request = OneTimeWorkRequestBuilder<DailyWorker>()
            .setInitialDelay(Duration.between(LocalDateTime.now(), at).toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .addTag(DAILY)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("$DAILY-${at.toLocalDate()}", ExistingWorkPolicy.KEEP, request)
    }

    /** Ближайший момент [minutes] от полуночи — сегодня, если ещё не прошёл, иначе завтра. */
    fun nextAt(now: LocalDateTime, minutes: Int): LocalDateTime {
        val today = now.toLocalDate().atTime(LocalTime.of(minutes / 60, minutes % 60))
        return if (today.isAfter(now)) today else today.plusDays(1)
    }
}
