package com.akenory.planovo.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.akenory.planovo.PlanovoApplication
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.calc.bigDayReminder
import com.akenory.planovo.core.calc.checkBankReminder
import com.akenory.planovo.core.calc.enterSpendingReminder
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.monthResultsReminder
import com.akenory.planovo.core.calc.weekReviewReminder
import com.akenory.planovo.core.calc.threatReminder
import com.akenory.planovo.core.calc.threatWithin
import com.akenory.planovo.core.calc.uncheckedReminder
import com.akenory.planovo.ui.UiPrefs
import com.akenory.planovo.widget.Widgets
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import java.time.Duration
import java.time.LocalDateTime

/** Сегодня по часам телефона. */
internal fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** Напоминание одного вида в своё время (ТЗ 8); отработав, ставит себя на завтра. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = ReminderKind.entries.firstOrNull { it.name == inputData.getString(Scheduler.KIND) } ?: return Result.success()
        val app = applicationContext as PlanovoApplication
        val prefs = app.uiPrefs.device()
        val at = inputData.getString(Scheduler.AT)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: LocalDateTime.now()
        try {
            val now = LocalDateTime.now()
            // Телефон спал: задача опоздала на часы или уже за полночь — напоминание невпопад, пропускаем.
            val late = Duration.between(at, now).toHours() >= LATE_HOURS || now.toLocalDate() != at.toLocalDate()
            val day = at.toLocalDate().toKotlinLocalDate()
            // Уже показывали за этот день (время перенесли на позже) — второй раз не надо.
            val shown = app.uiPrefs.lastShown(kind) == day.toString()
            val budget = app.data.repository.load()
            if (budget != null) {
                val f = Forecast(budget, day)
                // «Угроза», появившаяся из-за смены дня, — днём, вместе с обычными напоминаниями, а не ночью.
                app.checkThreat(f)
                if (prefs.isOn(kind) && !late && !shown) {
                    val reminder = when (kind) {
                        ReminderKind.ENTER_SPENDING -> {
                            val last = app.data.repository.lastEditedAt()?.let {
                                Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.currentSystemDefault()).date
                            }
                            f.enterSpendingReminder(last)
                        }
                        ReminderKind.BIG_DAY -> f.bigDayReminder()
                        ReminderKind.UNCHECKED -> f.uncheckedReminder()
                        ReminderKind.CHECK_BANK -> f.checkBankReminder(weekly = prefs.isOn(ReminderKind.WEEK_REVIEW))
                        ReminderKind.WEEK_REVIEW -> f.weekReviewReminder(prefs.weekDay)
                        ReminderKind.MONTH_RESULTS -> f.monthResultsReminder(budget.goals(day))
                        ReminderKind.THREAT -> null
                    }
                    if (reminder != null) {
                        Notifier.post(applicationContext, reminder)
                        app.uiPrefs.setLastShown(kind, day.toString())
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Напоминание не случилось — не страшно; главное, поставить следующее.
        } finally {
            // Следующее — на завтра: ищем срок позже этого (а задержка считается от настоящего «сейчас»).
            if (prefs.isOn(kind)) {
                val now = LocalDateTime.now()
                Scheduler.schedule(applicationContext, kind, prefs.timeOf(kind), (if (at.isAfter(now)) at else now).plusMinutes(1))
            }
        }
        return Result.success()
    }

    private companion object {
        const val LATE_HOURS = 3L
    }
}

/** После полуночи: виджеты на новый день и автокопия раз в неделю. «Угрозу» ночью не показываем. */
class DailyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PlanovoApplication
        try {
            runCatching { Widgets.updateAll(applicationContext) }
            AutoBackup.runIfDue(app)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Следующая попытка — завтра.
        } finally {
            Scheduler.scheduleDaily(applicationContext, LocalDateTime.now().plusMinutes(1))
        }
        return Result.success()
    }
}

/**
 * «Угроза» (ТЗ 8): напоминаем, когда прогноз впервые уходит ниже «минус лимит» в ближайшие 30 дней.
 * Проверки идут строго по одной ([PlanovoApplication.checkThreat]), иначе старый прогноз мог бы
 * записать свою дату последним.
 */
object Threats {
    fun check(context: Context, prefs: UiPrefs, f: Forecast) {
        val previous = prefs.threatDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (prefs.device().isOn(ReminderKind.THREAT)) f.threatReminder(previous)?.let { Notifier.post(context, it) }
        prefs.threatDate = f.threatWithin()?.date?.toString()
    }
}
