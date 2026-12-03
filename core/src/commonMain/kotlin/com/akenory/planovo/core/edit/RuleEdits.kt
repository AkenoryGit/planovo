package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.schedule.apply
import com.akenory.planovo.core.schedule.lastNominalDate
import com.akenory.planovo.core.schedule.RuleChange
import com.akenory.planovo.core.schedule.keepValid
import com.akenory.planovo.core.schedule.nominalDates
import com.akenory.planovo.core.schedule.removeFrom
import com.akenory.planovo.core.schedule.withinEnd
import kotlinx.datetime.LocalDate

// Правка регулярных из вкладки «План» (ТЗ 4.3, 5.4).

/** Новая регулярная операция; номер присваивается здесь. */
fun Budget.addRule(rule: Rule): Change {
    val id = nextRuleId()
    return Change(rules = mapOf(id to rule.copy(id = id)))
}

/** Сколько вхождений правила с номинальной датой раньше [from]. */
internal fun Rule.countBefore(from: LocalDate): Int {
    var n = 0
    for (d in schedule.nominalDates(start)) {
        if (d >= from || !withinEnd(d, n)) break
        n++
    }
    return n
}

/** Первое вхождение по сетке [schedule] от [gridStart], не раньше [from] (без учёта конца). */
private fun firstOnGrid(schedule: Schedule, gridStart: LocalDate, from: LocalDate): LocalDate =
    schedule.nominalDates(gridStart).first { it >= from }

/** Сумма вхождения по плану: последний раз — «последний платёж», если задан. */
internal fun Rule.plannedAmountOf(nominal: LocalDate): Money =
    if (lastAmount != null && lastNominalDate() == nominal) lastAmount else amount

/**
 * Отметка «прошло» — история: при правке правила её сумма и дата закрепляются такими, какими были
 * по старому плану (иначе новая сумма «с сегодня» переписала бы уже полученную зарплату).
 */
internal fun Budget.pinFact(rule: Rule, e: OccurrenceEdit): OccurrenceEdit =
    if (e.status != OpStatus.FACT) e
    else e.copy(
        newAmount = e.newAmount ?: rule.plannedAmountOf(e.originalDate),
        newDate = e.newDate ?: rule.weekendShift.apply(e.originalDate, workCalendar),
    )

/**
 * Факты правила, которого с этих дат больше не будет («Убрать будущие», конец раньше следующего раза), —
 * в разовые операции: деньги уже ушли или пришли, из истории это не пропадает.
 */
internal fun Budget.factsToOneOffs(rule: Rule, facts: List<OccurrenceEdit>): Map<Long, OneOff> {
    return facts.filter { it.status == OpStatus.FACT }.associate { e ->
        val id = nextOneOffId()
        val planned = rule.plannedAmountOf(e.originalDate)
        id to OneOff(
            id = id,
            date = e.newDate ?: rule.weekendShift.apply(e.originalDate, workCalendar),
            amount = e.newAmount ?: planned,
            categoryId = rule.categoryId,
            status = OpStatus.FACT,
            plannedAmount = planned,
            note = listOf(rule.title, e.note ?: rule.note).filter { it.isNotBlank() }.joinToString(" · "),
        )
    }
}

/** Первое вхождение правила не раньше [from]; null — правило к этой дате уже закончилось. */
internal fun Rule.firstNominalFrom(from: LocalDate): LocalDate? {
    var index = 0
    for (d in schedule.nominalDates(start)) {
        if (!withinEnd(d, index)) return null
        if (d >= from) return d
        index++
    }
    return null
}

/** Есть ли у правила хоть одно вхождение (конец может оказаться раньше первого раза). */
internal fun Rule.hasOccurrences(): Boolean = withinEnd(schedule.nominalDates(start).first(), 0)

/**
 * Отметки следующих разов [following] (номинальные даты с [from]) — к новой части [newRule]:
 * [byDate] — на те же даты (расписание то же), иначе — к тем же по счёту; у плановых при смене
 * расписания своя дата сбрасывается (факты — история, их дата остаётся).
 * Возвращает перешедшие отметки и факты, которым в новой части места не нашлось.
 */
private fun Rule.carry(
    following: List<OccurrenceEdit>,
    from: LocalDate,
    newRule: Rule,
    byDate: Boolean,
): Pair<List<OccurrenceEdit>, List<OccurrenceEdit>> {
    if (following.isEmpty()) return emptyList<OccurrenceEdit>() to emptyList()
    val pairs: Map<LocalDate, LocalDate> =
        if (byDate) newRule.keepValid(following).associate { it.originalDate to it.originalDate }
        else rekeyPairs(following, from, newRule)
    val carried = following.mapNotNull { e ->
        val date = pairs[e.originalDate] ?: return@mapNotNull null
        val kept = if (byDate || e.status == OpStatus.FACT) e else e.copy(newDate = null)
        kept.copy(ruleId = newRule.id, originalDate = date)
    }.filterNot { it.isTrivial }
    val lost = following.filter { it.status == OpStatus.FACT && it.originalDate !in pairs }
    return carried to lost
}

/**
 * Итог правки: [old] — часть до даты (null — не остаётся), [new] — с даты (null — нет; без единого
 * раза тоже нет, кроме [keepEmpty]). Отметки [following] переходят к новой части; факты, которым там
 * места нет, остаются в истории разовыми операциями.
 */
private fun Budget.replaceRule(
    original: Rule,
    old: Rule?,
    oldEdits: List<OccurrenceEdit>,
    new: Rule?,
    following: List<OccurrenceEdit>,
    from: LocalDate,
    byDate: Boolean,
    keepEmpty: Boolean = false,
): Change {
    val next = new?.takeIf { keepEmpty || it.hasOccurrences() }
    val (carried, lost) =
        if (next == null) emptyList<OccurrenceEdit>() to following.filter { it.status == OpStatus.FACT }
        else original.carry(following, from, next, byDate)
    return changeOf(original, RuleChange(old = old, new = next, edits = oldEdits + carried)) +
        Change(oneOffs = factsToOneOffs(original, lost))
}

/**
 * Правка регулярной (ТЗ 4.3: «С какой даты?»). [from] == null — ко всем, включая прошлые:
 * правило меняется целиком. Иначе прошлые разы (раньше [from]) не меняются: правило делится —
 * старое заканчивается накануне [from], новое с полями [edited] начинается с первого раза не раньше [from].
 *
 * - Начало новой части: то же расписание — следующий раз по сетке старого (у «каждые N дней» сохраняется шаг);
 *   другое — со следующего раза по старому расписанию (не в прошлое); позже, если в редакторе начало позже.
 * - «N раз» в редакторе — всего с начала правила: новой части достаётся остаток. Остатка нет или в новой
 *   части не выходит ни одного раза — её нет, старое просто заканчивается.
 * - Отметки следующих разов переходят к новой части: при том же расписании — на те же даты, при другом —
 *   к тем же по счёту. Факты сохраняют свои суммы и даты; не нашлось им места — становятся разовыми.
 * - Раз до [from] ещё не было — правило меняется целиком, но новое расписание или начало — не раньше [from].
 * - Ничего не поменяли — пустая правка (иначе «Сохранить» без изменений делило бы правило).
 */
fun Budget.updateRule(original: Rule, edited: Rule, from: LocalDate?): Change {
    val target = edited.copy(id = original.id)
    if (target == original) return Change()
    val own = edits.filter { it.ruleId == original.id }
    val sameGrid = target.schedule == original.schedule && target.start == original.start

    if (from == null) {
        // Ко всем, включая прошлые: история меняется вместе с правилом.
        return replaceRule(original, null, emptyList(), target, own, original.start, byDate = sameGrid, keepEmpty = true)
    }

    val before = original.countBefore(from)
    val following = own.filter { it.originalDate >= from }.map { pinFact(original, it) }

    if (before == 0) {
        // Ни одного раза ещё не было: правило меняется целиком, но не уходит в прошлое.
        val start = if (sameGrid) target.start else maxOf(target.start, from)
        val end = target.end
        val updated = if (end is RuleEnd.OnDate && end.date < start) null else target.copy(start = start)
        return replaceRule(original, null, emptyList(), updated, following, from, byDate = sameGrid)
    }

    // Были прошлые разы — правило делится.
    val finished = original.lastNominalDate()?.let { it < from } == true
    val old = if (finished) original else original.copy(end = RuleEnd.OnDate(from.plusDays(-1)), lastAmount = null)
    val oldEdits = own.filter { it.originalDate < from }
    val sameSchedule = target.schedule == original.schedule
    var start = if (sameSchedule) firstOnGrid(original.schedule, original.start, from) else original.firstNominalFrom(from) ?: from
    if (target.start > start) start = target.start
    val end = when (val e = target.end) {
        is RuleEnd.AfterCount -> (e.count - before).takeIf { it >= 1 }?.let { RuleEnd.AfterCount(it) }
        is RuleEnd.OnDate -> e.takeIf { it.date >= start }
        RuleEnd.Never -> e
    }
    val new = end?.let { target.copy(id = nextRuleId(), start = start, end = it) }
    return replaceRule(original, old, oldEdits, new, following, from, byDate = sameSchedule)
}

/**
 * Удаление регулярной (ТЗ 4.3): [from] — «Убрать будущие»: правило заканчивается накануне [from],
 * прошлые вхождения остаются, а уже отмеченные «прошло» следующие разы (оплатили заранее) — разовыми;
 * null — «Удалить всё, включая прошлые» (с исключениями).
 */
fun Budget.deleteRule(rule: Rule, from: LocalDate?): Change {
    if (from == null) return changeOf(rule, RuleChange(old = null, new = null, edits = emptyList()))
    val facts = edits.filter { it.ruleId == rule.id && it.originalDate >= from && it.status == OpStatus.FACT }
    return changeOf(rule, rule.removeFrom(from, edits)) + Change(oneOffs = factsToOneOffs(rule, facts))
}
