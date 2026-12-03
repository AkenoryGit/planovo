package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calendar.WorkCalendar
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.schedule.apply
import com.akenory.planovo.core.schedule.lastNominalDate
import com.akenory.planovo.core.schedule.nominalDates
import com.akenory.planovo.core.schedule.withinEnd
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// Вкладка «План» (ТЗ 5.4): регулярные по разделам с «≈ в месяц», завершённые, превью дат.

/**
 * «≈ в месяц»: средняя сумма за месяц по расписанию — раз в месяц как есть, по дням недели —
 * столько дней × 4,35 недели, каждый день — × 30,44, каждые N дней — × 30,44 / N, раз в год — / 12.
 */
fun Rule.monthlyEstimate(): Money {
    val k = amount.kopecks
    val perMonth = when (val s = schedule) {
        is Schedule.MonthlyOnDay, Schedule.LastDayOfMonth -> k
        is Schedule.Weekly -> divRound(k * s.days.size * 36_525L, 7L * 1_200L)
        Schedule.Daily -> divRound(k * 36_525L, 1_200L)
        is Schedule.EveryNDays -> divRound(k * 36_525L, 1_200L * s.n)
        is Schedule.Yearly -> divRound(k, 12L)
    }
    return Money(perMonth)
}

private fun divRound(a: Long, b: Long): Long = if (a >= 0) (a + b / 2) / b else -((-a + b / 2) / b)

/**
 * Регулярная в списке плана. [upcoming] — начнётся позже чем через месяц (новая сумма с сентября и т. п.):
 * в списке видна с датой начала, но в «≈ в месяц» раздела пока не входит.
 */
data class PlanRule(val rule: Rule, val monthly: Money, val finished: Boolean, val upcoming: Boolean = false)

/** Раздел плана: действующие регулярные и их «≈ в месяц» вместе. */
data class PlanSection(val section: Section, val rules: List<PlanRule>, val monthly: Money)

data class PlanList(val sections: List<PlanSection>, val finished: List<PlanRule>) {
    val isEmpty: Boolean get() = sections.all { it.rules.isEmpty() } && finished.isEmpty()
}

/** Закончилась ли регулярная к [today]: последнее вхождение уже прошло (или конец раньше первого раза). */
fun Rule.isFinished(today: LocalDate): Boolean =
    if (end == RuleEnd.Never) false else lastNominalDate()?.let { it < today } ?: true

/**
 * Начнётся ли регулярная позже чем через месяц от [today]. Ежегодные — нет: это постоянная трата
 * (подарки, страховки), её очередной раз просто впереди.
 */
fun Rule.isUpcoming(today: LocalDate): Boolean =
    schedule !is Schedule.Yearly && start > today.yearMonth.plusMonths(1).dayClamped(today.dayOfMonth)

/**
 * Список «Регулярные» (ТЗ 5.4): по разделам в их порядке, внутри — по статьям, крупные выше;
 * закончившиеся — отдельно («Завершённые»), новые сверху. «≈ в месяц» раздела — по действующим.
 */
fun Budget.plan(today: LocalDate): PlanList {
    val byRule = rules.map { PlanRule(it, it.monthlyEstimate(), it.isFinished(today), it.isUpcoming(today)) }
    val active = byRule.filter { !it.finished }
    // Правило, поделённое правкой «с даты»: старая часть скоро закончится (или уже), новая уже в списке.
    // В «≈ в месяц» идёт только новая часть — без двойного счёта и без провала, пока она не началась.
    val horizon = today.yearMonth.plusMonths(1).dayClamped(today.dayOfMonth)
    val candidates = active.map { it.rule }
    val successors = HashMap<Long, Long>()
    for (r in byRule) {
        val successor = successorOf(r.rule, candidates, horizon) ?: continue
        successors[r.rule.id] = successor.id
    }
    val superseded = successors.keys
    val continuing = successors.values.toSet()
    fun counts(r: PlanRule) = r.rule.id !in superseded && (!r.upcoming || r.rule.id in continuing)
    val sections = sections.sortedBy { it.order }.map { section ->
        val inSection = active
            .filter { sectionOf(it.rule.categoryId).id == section.id }
            .sortedWith(compareBy<PlanRule>({ it.upcoming }, { rootOf(it.rule.categoryId).order }, { -it.monthly.kopecks }, { it.rule.id }))
        PlanSection(section, inSection, Money(inSection.filter(::counts).sumOf { it.monthly.kopecks }))
    }
    val finished = byRule.filter { it.finished }.sortedByDescending { it.rule.lastNominalDate() }
    return PlanList(sections, finished)
}

/** Новая часть правила начинается не позже чем через столько дней после последнего раза старой (или к её следующему разу). */
private const val SUCCESSOR_GAP_DAYS = 62

/**
 * Продолжение [rule] после правки «с даты»: правило заканчивается не позже [horizon], а среди [candidates]
 * есть начинающееся после его последнего раза — не позже его следующего раза по расписанию (или 62 дней).
 * Связи между частями не хранятся, поэтому ищем в том же разделе: та же статья и название, потом та же статья,
 * потом то же название.
 */
private fun Budget.successorOf(rule: Rule, candidates: List<Rule>, horizon: LocalDate): Rule? {
    if (rule.end == RuleEnd.Never) return null
    val last = rule.lastNominalDate() ?: return null
    if (last > horizon) return null
    val nextByGrid = rule.schedule.nominalDates(rule.start).first { it > last }
    val latest = maxOf(nextByGrid, last.plusDays(SUCCESSOR_GAP_DAYS))
    val section = sectionOf(rule.categoryId).id
    val near = candidates.filter {
        it.id != rule.id && it.start > last && it.start <= latest && sectionOf(it.categoryId).id == section
    }
    return near.firstOrNull { it.categoryId == rule.categoryId && it.title == rule.title }
        ?: near.firstOrNull { it.categoryId == rule.categoryId }
        ?: near.firstOrNull { it.title.isNotBlank() && it.title == rule.title }
}

/** Превью в редакторе (ТЗ 5.4): ближайшие даты с [from] и сколько всего раз (null — без конца). */
data class RulePreview(val next: List<LocalDate>, val total: Int?)

fun Rule.preview(from: LocalDate, calendar: WorkCalendar = WorkCalendar.WEEKENDS_ONLY, count: Int = 5): RulePreview {
    val next = ArrayList<LocalDate>()
    var total = 0
    var index = 0
    val bounded = end != RuleEnd.Never
    for (d in schedule.nominalDates(start)) {
        if (!withinEnd(d, index)) break
        index++
        total++
        val planned = weekendShift.apply(d, calendar)
        if (planned >= from && next.size < count) next += planned
        if (!bounded && next.size >= count) break
        // Защита от бесконечности: правило «до даты» не длиннее 200 лет ежедневно.
        if (total > 80_000) break
    }
    return RulePreview(next, if (bounded) total else null)
}
