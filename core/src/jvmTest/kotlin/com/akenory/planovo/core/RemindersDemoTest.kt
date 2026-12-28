package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.calc.TIMED_REMINDERS
import com.akenory.planovo.core.calc.bigDayReminder
import com.akenory.planovo.core.calc.checkBankReminder
import com.akenory.planovo.core.calc.enterSpendingReminder
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.lastCheck
import com.akenory.planovo.core.calc.monthResultsReminder
import com.akenory.planovo.core.calc.planReminders
import com.akenory.planovo.core.calc.unchecked
import com.akenory.planovo.core.calc.uncheckedReminder
import com.akenory.planovo.core.calc.weekReviewReminder
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.withBuiltInCalendar
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Сколько уведомлений получает демо-семья (этап 25): раньше выходило 76 в месяц — их перестают читать. */
class RemindersDemoTest {
    private val demo = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")).readText(),
    ).withBuiltInCalendar()

    @Test
    fun monthOfRecordsIsQuiet() {
        // Ноябрь: утром отвечают на вопрос из уведомления, в воскресенье разбирают неделю и сверяются с банком.
        var budget = demo
        val sent = ArrayList<ReminderKind>()
        fun markPassed(f: Forecast) {
            budget = budget.apply(budget.editAll(f.unchecked()) { setStatus(it, OpStatus.FACT) })
        }
        markPassed(Forecast(budget, d("2026-11-01"), d("2026-12-31")))
        for (n in 1..30) {
            val day = d("2026-11-${n.toString().padStart(2, '0')}")
            fun now() = Forecast(budget, day, d("2026-12-31"))
            now().uncheckedReminder()?.let { r ->
                sent += r.kind
                budget = budget.apply(budget.editAll(r.done) { setStatus(it, OpStatus.FACT) })
            }
            listOfNotNull(
                if (n == 1) now().monthResultsReminder(budget.goals(day)) else null, now().enterSpendingReminder(day.plusDays(-1)),
                now().checkBankReminder(weekly = true), now().bigDayReminder(),
            ).forEach { sent += it.kind }
            now().weekReviewReminder(7)?.let {
                sent += it.kind
                markPassed(now())
                budget = budget.apply(now().adjust(day, now().balanceOn(day)!!))
            }
        }
        val count = sent.groupingBy { it }.eachCount()
        assertTrue(sent.size <= 20, "Уведомлений за месяц: ${sent.size} — $count")
        assertEquals(5, count[ReminderKind.WEEK_REVIEW], "разбор — раз в неделю")
        assertEquals(null, count[ReminderKind.ENTER_SPENDING])
    }

    @Test
    fun phoneIsNotSilentAfterAWeekOfSilence() {
        // Приложение не открывали с 1 ноября: система всё равно покажет поставленные заранее уведомления — и в декабре.
        val start = d("2026-11-01")
        val clean = demo.apply(demo.editAll(Forecast(demo, start, d("2026-12-31")).unchecked()) { setStatus(it, OpStatus.FACT) })
        val budget = clean.apply(Forecast(clean, start, d("2026-12-31")).let { it.adjust(start, it.balanceOn(start)!!) })
        assertEquals(start, Forecast(budget, start).lastCheck().date)
        val plan = planReminders(budget, LocalDateTime(2026, 11, 1, 22, 0), TIMED_REMINDERS.toSet(), { 1200 }, lastEdit = start)
        assertTrue(plan.size <= 60, "не больше, чем держит iPhone: ${plan.size}")
        assertTrue(plan.last().at.date > d("2026-12-10"), "последнее — ${plan.last().at}")
        // Гора неотмеченного не превращается в ежедневные напоминания.
        val asked = plan.filter { it.reminder.kind == ReminderKind.UNCHECKED }
        assertTrue(asked.size <= 4, "вопросов «Прошло?»: ${asked.map { it.at.date }}")
        val restart = plan.first { it.reminder.kind == ReminderKind.WEEK_REVIEW && it.reminder.title == "Начать с сегодня" }
        assertTrue(restart.at.date <= d("2026-11-15"), "«Начать с сегодня» — ${restart.at.date}")
    }
}
