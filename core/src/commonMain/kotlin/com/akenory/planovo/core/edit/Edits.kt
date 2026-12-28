package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.daysInMonth
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.schedule.changeFrom
import com.akenory.planovo.core.schedule.lastNominalDate
import com.akenory.planovo.core.schedule.nominalDates
import com.akenory.planovo.core.schedule.removeFrom
import com.akenory.planovo.core.schedule.withinEnd
import kotlinx.datetime.LocalDate

// Правки операций (ТЗ 4.3, 5.2, 5.3). Каждая — чистая функция «бюджет + операция → правка данных».
// Вхождение регулярной меняется исключением (правило не трогается), «все следующие» — делением
// правила «с даты». Корректировки счёта здесь не правятся (этап 6).

/** Можно ли править операцию в карточке: вхождения правил и разовые — да, корректировки — нет. */
val Operation.isEditable: Boolean get() = source != OperationSource.ADJUSTMENT && source != OperationSource.CUSHION

val Operation.isRule: Boolean get() = source == OperationSource.RULE

/** Правило, к которому относится вхождение. */
fun Budget.ruleOf(op: Operation): Rule? =
    if (op.isRule) rules.firstOrNull { it.id == op.sourceId } else null

private fun Budget.oneOffOf(op: Operation): OneOff? =
    if (op.source == OperationSource.ONE_OFF) oneOffs.firstOrNull { it.id == op.sourceId } else null

/**
 * Правка одного вхождения регулярной: берём его исключение (или пустое), меняем и упрощаем —
 * дата и сумма как по плану не хранятся; исключение без изменений убирается.
 */
private fun Budget.editOccurrence(op: Operation, transform: (OccurrenceEdit) -> OccurrenceEdit): Change {
    val nominal = op.nominalDate ?: return Change()
    val key = EditKey(op.sourceId, nominal)
    val current = edits.firstOrNull { it.ruleId == op.sourceId && it.originalDate == nominal }
        ?: OccurrenceEdit(op.sourceId, nominal)
    val rule = ruleOf(op)
    val next = transform(current).let { e ->
        e.copy(
            newDate = e.newDate?.takeIf { it != op.plannedDate },
            newAmount = e.newAmount?.takeIf { it != op.plannedAmount },
            note = e.note?.takeIf { it.isNotBlank() && it != rule?.note },
        )
    }
    val trivial = next.newDate == null && next.newAmount == null && next.status == OpStatus.PLAN && next.note == null
    return Change(edits = mapOf(key to next.takeUnless { trivial }))
}

private fun Budget.editOneOff(op: Operation, transform: (OneOff) -> OneOff): Change {
    val current = oneOffOf(op) ?: return Change()
    return withPurchaseSync(Change(oneOffs = mapOf(current.id to transform(current))))
}

/** Статус: «Прошло» (FACT), «Пропустить» (SKIPPED), «Вернуть в план» (PLAN). */
fun Budget.setStatus(op: Operation, status: OpStatus): Change = when (op.source) {
    OperationSource.RULE -> editOccurrence(op) { it.marked(op, status) }
    OperationSource.ONE_OFF -> editOneOff(op) {
        // Трату «по факту» вернули в план — теперь она запланирована на эту сумму.
        val planned = if (status == OpStatus.PLAN && it.plannedAmount == null) it.amount else it.plannedAmount
        it.copy(status = status, plannedAmount = planned)
    }
    OperationSource.ADJUSTMENT, OperationSource.CUSHION -> Change()
}

/**
 * Отметка вхождения. У бюджета периода, из которого уже брали, на экране — остаток: «прошло» записывает его (покупки
 * внесены отдельно), «пропустить» закрывает остальное нулём (потраченное не исчезает), «в план» возвращает бюджет целиком.
 */
private fun OccurrenceEdit.marked(op: Operation, status: OpStatus): OccurrenceEdit {
    val envelope = op.envelope ?: return copy(status = status)
    val before = this.status
    return when {
        status == OpStatus.FACT && before == OpStatus.PLAN && op.isRunning -> copy(status = status, newAmount = op.amount, newDate = minOf(op.date, envelope.asOf))
        status == OpStatus.SKIPPED && envelope.spent > Money.ZERO -> copy(status = OpStatus.FACT, newAmount = Money.ZERO)
        status == OpStatus.PLAN && before == OpStatus.FACT -> {
            val rest = op.plannedAmount?.let { maxOf(Money.ZERO, it - envelope.spent) }
            val closed = newAmount == Money.ZERO || newAmount != null && newAmount == rest
            if (closed) copy(status = status, newAmount = null, newDate = null) else copy(status = status)
        }
        else -> copy(status = status)
    }
}

/** «Остальное не потратили»: в бюджете периода остаются только внесённые покупки, остаток больше не ждёт. */
fun Budget.closeRest(op: Operation): Change = when {
    op.source != OperationSource.RULE || op.envelope == null -> setStatus(op, OpStatus.SKIPPED)
    op.envelope.spent > Money.ZERO || op.envelope.partial -> editOccurrence(op) { it.copy(status = OpStatus.FACT, newAmount = Money.ZERO) }
    else -> setStatus(op, OpStatus.SKIPPED)
}

/** Статус операции по данным [this] (а не по, возможно, устаревшей операции с экрана). */
fun Budget.currentStatus(op: Operation): OpStatus = when (op.source) {
    OperationSource.RULE -> edits.firstOrNull { it.ruleId == op.sourceId && it.originalDate == op.nominalDate }?.status ?: OpStatus.PLAN
    OperationSource.ONE_OFF -> oneOffOf(op)?.status ?: op.status
    OperationSource.ADJUSTMENT, OperationSource.CUSHION -> op.status
}

/** «Прошло как в плане» одним касанием: план → факт, факт → обратно в план (по текущим данным). */
fun Budget.toggleDone(op: Operation): Change =
    setStatus(op, if (currentStatus(op) == OpStatus.FACT) OpStatus.PLAN else OpStatus.FACT)

/** Перенести только эту операцию на [date]. */
fun Budget.move(op: Operation, date: LocalDate): Change = when (op.source) {
    OperationSource.RULE -> editOccurrence(op) { it.copy(newDate = date) }
    OperationSource.ONE_OFF -> editOneOff(op) { it.copy(date = date) }
    OperationSource.ADJUSTMENT, OperationSource.CUSHION -> Change()
}

/**
 * «Прошло» у операции из будущего (04.12, Дмитрий): отметить прошедшей и перенести на [date] (обычно — сегодня).
 * [all] — у регулярной «этот и все следующие»: расписание сдвигается, как у [moveFrom] («10-го» → «4-го»);
 * сдвинуть нельзя («каждый день», «пн, ср») — переносится только этот раз.
 */
fun Budget.doneOn(op: Operation, date: LocalDate, all: Boolean = false): Change {
    val single = when (op.source) {
        OperationSource.RULE -> editOccurrence(op) { it.marked(op, OpStatus.FACT).copy(newDate = date) }
        OperationSource.ONE_OFF -> editOneOff(op) { it.copy(date = date, status = OpStatus.FACT) }
        OperationSource.ADJUSTMENT, OperationSource.CUSHION -> Change()
    }
    if (!all || op.source != OperationSource.RULE || !canMoveFrom(op, date)) return single
    val moved = moveFrom(op, date)
    val after: Budget = apply(moved)
    val rule = moved.rules.values.filterNotNull().firstOrNull { it.start == date } ?: return single
    val current = after.edits.firstOrNull { it.ruleId == rule.id && it.originalDate == date } ?: OccurrenceEdit(rule.id, date)
    return moved + Change(edits = mapOf(EditKey(rule.id, date) to current.copy(status = OpStatus.FACT)))
}

/**
 * Сумма только этого раза. У запланированной разовой план меняется вместе с суммой; у бюджета периода без отметки
 * [amount] — он целиком, а не остаток ([com.akenory.planovo.core.calc.editedAmount]).
 */
fun Budget.setAmount(op: Operation, amount: Money): Change = when (op.source) {
    OperationSource.RULE -> editOccurrence(op) { it.copy(newAmount = amount) }
    OperationSource.ONE_OFF -> editOneOff(op) {
        it.copy(amount = amount, plannedAmount = if (it.status == OpStatus.PLAN) amount else it.plannedAmount)
    }
    OperationSource.ADJUSTMENT, OperationSource.CUSHION -> Change()
}

fun Budget.setNote(op: Operation, note: String): Change = when (op.source) {
    OperationSource.RULE -> editOccurrence(op) { it.copy(note = note.trim()) }
    OperationSource.ONE_OFF -> editOneOff(op) { it.copy(note = note.trim()) }
    OperationSource.ADJUSTMENT, OperationSource.CUSHION -> Change()
}

/** Сменить статью разовой операции (у регулярной статья меняется в правиле, этап 5). */
fun Budget.setCategory(op: Operation, categoryId: Long): Change =
    if (op.source == OperationSource.ONE_OFF) editOneOff(op) { it.copy(categoryId = categoryId) } else Change()

/**
 * Сумма «этот раз и все следующие» (ТЗ 5.3): правило делится с номинальной даты этого вхождения,
 * у нового правила — новая сумма. Своя сумма этого раза (если была) больше не нужна.
 */
fun Budget.setAmountFrom(op: Operation, amount: Money): Change {
    val rule = ruleOf(op) ?: return setAmount(op, amount)
    val nominal = op.nominalDate ?: return setAmount(op, amount)
    // Следующие разы, уже отмеченные «прошло» (оплатили заранее), — история: их сумма не меняется.
    val ownEdits = edits.filter { it.ruleId == rule.id }.map {
        when {
            it.originalDate == nominal -> it.copy(newAmount = null)
            it.originalDate > nominal -> pinFact(rule, it)
            else -> it
        }
    }
    // Правят последний раз (у кредита — «последний платёж другой суммой») — меняется именно он.
    val isLast = rule.lastNominalDate() == nominal
    val result = rule.changeFrom(nominal, nextRuleId(), ownEdits) {
        if (isLast) it.copy(amount = amount, lastAmount = null) else it.copy(amount = amount)
    }
    return changeOf(rule, result.copy(edits = result.edits.filterNot { it.isTrivial }))
}

/** Можно ли перенести «все следующие» вообще: у «каждый день» переносить нечего. */
fun Budget.canMoveFrom(op: Operation): Boolean = ruleOf(op)?.schedule?.let { it != Schedule.Daily } == true

/** Можно ли перенести «все следующие» на [to]: «пн, ср» нельзя сдвинуть с понедельника на среду. */
fun Budget.canMoveFrom(op: Operation, to: LocalDate): Boolean {
    val rule = ruleOf(op) ?: return false
    val nominal = op.nominalDate ?: return false
    return rule.schedule.shifted(nominal, to) != null
}

/**
 * Перенос «этот раз и все следующие» (ТЗ 5.3): расписание сдвигается так, чтобы это вхождение
 * пришлось на [date] («10-го» → «12-го», «по субботам» → «по воскресеньям»). Новое правило начинается
 * с [date]; конец по дате сдвигается на столько же дней; отметки, суммы и заметки следующих разов
 * переходят к ним по порядку.
 */
fun Budget.moveFrom(op: Operation, date: LocalDate): Change {
    val rule = ruleOf(op) ?: return move(op, date)
    val nominal = op.nominalDate ?: return move(op, date)
    val schedule = rule.schedule.shifted(nominal, date) ?: return move(op, date)
    val shift = date.epochDay - nominal.epochDay
    val before = edits.filter { it.ruleId == rule.id && it.originalDate < nominal }
    val result = rule.changeFrom(nominal, nextRuleId(), before) {
        val end = it.end
        it.copy(
            schedule = schedule,
            start = date,
            end = if (end is RuleEnd.OnDate) RuleEnd.OnDate(end.date.plusDays(shift)) else end,
        )
    }
    val newRule = result.new ?: return changeOf(rule, result)
    val following = edits.filter { it.ruleId == rule.id && it.originalDate >= nominal }.map {
        if (it.originalDate == nominal) it.copy(newDate = null) else pinFact(rule, it)
    }
    val pairs = rule.rekeyPairs(following, nominal, newRule)
    val moved = following.mapNotNull { e -> pairs[e.originalDate]?.let { e.copy(ruleId = newRule.id, originalDate = it) } }
    // Оплаченные заранее разы, которым в новом расписании не нашлось пары, — в историю разовыми.
    val lost = following.filter { it.status == OpStatus.FACT && it.originalDate !in pairs }
    return changeOf(rule, result.copy(edits = (result.edits + moved).filterNot { it.isTrivial })) +
        Change(oneOffs = factsToOneOffs(rule, lost))
}

/** Номинальные даты [following] → те же по счёту даты [newRule]; без пары — нет в ответе. */
internal fun Rule.rekeyPairs(following: List<OccurrenceEdit>, from: LocalDate, newRule: Rule): Map<LocalDate, LocalDate> {
    if (following.isEmpty()) return emptyMap()
    val maxDate = following.maxOf { it.originalDate }
    val oldDates = ArrayList<LocalDate>()
    var index = 0
    for (d in schedule.nominalDates(start)) {
        if (d > maxDate || !withinEnd(d, index)) break
        if (d >= from) oldDates += d
        index++
    }
    val newDates = ArrayList<LocalDate>()
    var j = 0
    for (d in newRule.schedule.nominalDates(newRule.start)) {
        if (newDates.size >= oldDates.size || !newRule.withinEnd(d, j)) break
        newDates += d
        j++
    }
    return oldDates.zip(newDates).toMap()
}

/** Расписание, в котором вхождение [from] приходится на [to]; null — сдвинуть нельзя. */
internal fun Schedule.shifted(from: LocalDate, to: LocalDate): Schedule? = when (this) {
    is Schedule.MonthlyOnDay -> Schedule.MonthlyOnDay(to.dayOfMonth)
    Schedule.LastDayOfMonth ->
        if (to.dayOfMonth == daysInMonth(to.year, to.monthNumber)) Schedule.LastDayOfMonth
        else Schedule.MonthlyOnDay(to.dayOfMonth)
    // «пн, ср»: понедельник на среду — дни слились бы, понедельники пропали бы.
    is Schedule.Weekly ->
        if (to.dayOfWeek != from.dayOfWeek && to.dayOfWeek in days) null
        else Schedule.Weekly(days - from.dayOfWeek + to.dayOfWeek)
    Schedule.Daily -> null
    is Schedule.EveryNDays -> this
    is Schedule.Yearly -> Schedule.Yearly(to.monthNumber, to.dayOfMonth)
}

internal val OccurrenceEdit.isTrivial: Boolean
    get() = newDate == null && newAmount == null && status == OpStatus.PLAN && note == null

/**
 * Удалить (ТЗ 5.3): разовую — совсем; у регулярной — это вхождение и все следующие
 * (правило заканчивается накануне, прошлые остаются; следующие, уже отмеченные «прошло», — разовыми).
 */
fun Budget.delete(op: Operation): Change = when (op.source) {
    OperationSource.ONE_OFF -> withPurchaseSync(Change(oneOffs = mapOf(op.sourceId to null)))
    OperationSource.RULE -> {
        val rule = ruleOf(op)
        val nominal = op.nominalDate
        if (rule == null || nominal == null) Change()
        else {
            // Следующие разы, уже отмеченные «прошло», остаются в истории разовыми.
            val facts = edits.filter { it.ruleId == rule.id && it.originalDate > nominal && it.status == OpStatus.FACT }
            changeOf(rule, rule.removeFrom(nominal, edits)) + Change(oneOffs = factsToOneOffs(rule, facts))
        }
    }
    OperationSource.CUSHION -> if (cushionMoves.any { it.id == op.sourceId }) Change(cushionMoves = mapOf(op.sourceId to null)) else Change()
    OperationSource.ADJUSTMENT -> Change()
}

/**
 * Новая разовая операция (быстрое добавление, ТЗ 5.2): будущая дата — план,
 * сегодня и раньше — факт («по факту», без плановой суммы).
 */
fun Budget.addOneOff(date: LocalDate, amount: Money, categoryId: Long, note: String, today: LocalDate): Change {
    val id = nextOneOffId()
    val planned = date > today
    val op = OneOff(
        id = id,
        date = date,
        amount = amount,
        categoryId = categoryId,
        status = if (planned) OpStatus.PLAN else OpStatus.FACT,
        plannedAmount = if (planned) amount else null,
        note = note.trim(),
    )
    return Change(oneOffs = mapOf(id to op))
}

/**
 * Одна правка к нескольким операциям («Всё как в плане», выбор нескольких):
 * применяются по очереди, каждая — к бюджету после предыдущих.
 */
fun Budget.editAll(ops: List<Operation>, edit: Budget.(Operation) -> Change): Change {
    var budget = this
    var total = Change()
    for (op in ops) {
        val c = budget.edit(op)
        total += c
        budget = budget.apply(c)
    }
    return total
}
