package com.akenory.planovo.core.schedule

import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.plusDays
import kotlinx.datetime.LocalDate

/** Результат правки правила: [old] — до даты правки (null — его не осталось), [new] — с даты. */
data class RuleChange(
    val old: Rule?,
    val new: Rule?,
    /** Все исключения обоих правил после правки (исключения других правил сюда не входят). */
    val edits: List<OccurrenceEdit>,
)

/**
 * Правка правила «с даты» (ТЗ 4.3): старое заканчивается накануне [from], новое начинается с [from].
 * Прошлые вхождения не меняются. Если [from] не позже начала правила — правка «ко всем».
 *
 * [edits] — исключения этого правила; те, что с даты [from], переходят к новому правилу,
 * если такая дата есть в его расписании, иначе пропадают.
 * [change] — что меняем (сумму, расписание, категорию…); id, начало и конец ему уже подставлены.
 */
fun Rule.changeFrom(
    from: LocalDate,
    newId: Long,
    edits: List<OccurrenceEdit>,
    change: (Rule) -> Rule,
): RuleChange {
    val own = edits.filter { it.ruleId == id }
    if (from <= start) {
        val updated = change(this)
        return RuleChange(old = null, new = updated, edits = updated.keepValid(own))
    }

    // Сколько вхождений было до даты правки и где расписание продолжится.
    var before = 0
    var firstFrom: LocalDate? = null
    for (d in schedule.nominalDates(start)) {
        if (!withinEnd(d, before)) break
        if (d >= from) {
            firstFrom = d
            break
        }
        before++
    }
    if (firstFrom == null) {
        // Правило закончилось до даты правки — менять нечего.
        return RuleChange(old = this, new = null, edits = own)
    }

    val old = if (before == 0) null else copy(end = RuleEnd.OnDate(from.plusDays(-1)), lastAmount = null)
    val newEnd = when (val e = end) {
        RuleEnd.Never -> RuleEnd.Never
        is RuleEnd.OnDate -> e
        is RuleEnd.AfterCount -> RuleEnd.AfterCount(e.count - before)
    }
    // Начинаем с ближайшего вхождения: так у «каждые N дней» сохраняется шаг.
    val new = change(copy(id = newId, start = firstFrom, end = newEnd))

    val oldEdits = own.filter { it.originalDate < from }
    val newEdits = new.keepValid(own.filter { it.originalDate >= from }.map { it.copy(ruleId = new.id) })
    return RuleChange(old = old, new = new, edits = (if (old != null) oldEdits else emptyList()) + newEdits)
}

/**
 * Удаление правила (ТЗ 4.3): «убрать будущие» — правило заканчивается накануне [from],
 * исключения с этой даты удаляются. Если вхождений до [from] не было — правила не остаётся.
 */
fun Rule.removeFrom(from: LocalDate, edits: List<OccurrenceEdit>): RuleChange {
    val own = edits.filter { it.ruleId == id }
    if (from <= start) return RuleChange(old = null, new = null, edits = emptyList())
    val hadBefore = schedule.nominalDates(start).first().let { it < from && withinEnd(it, 0) }
    if (!hadBefore) return RuleChange(old = null, new = null, edits = emptyList())
    val last = lastNominalDate()
    val old = if (last != null && last < from) this else copy(end = RuleEnd.OnDate(from.plusDays(-1)), lastAmount = null)
    return RuleChange(old = old, new = null, edits = own.filter { it.originalDate < from })
}

/** Оставляет исключения, номинальные даты которых есть в расписании правила. */
internal fun Rule.keepValid(edits: List<OccurrenceEdit>): List<OccurrenceEdit> {
    if (edits.isEmpty()) return edits
    val wanted = edits.map { it.originalDate }.toSet()
    val maxDate = wanted.max()
    val valid = HashSet<LocalDate>()
    var index = 0
    for (d in schedule.nominalDates(start)) {
        if (d > maxDate || !withinEnd(d, index)) break
        if (d in wanted) valid += d
        index++
    }
    return edits.filter { it.originalDate in valid }.map { if (it.ruleId == id) it else it.copy(ruleId = id) }
}
