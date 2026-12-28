package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.PlanMatch
import com.akenory.planovo.core.calc.PlanMatchKind
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.sumOfMoney
import kotlinx.datetime.LocalDate

// Трата и план (этап 25): одна и та же трата не должна вычитаться дважды — из плана и из внесённого.

/**
 * Трата [amount] статьи [categoryId] за [date], про которую ответили: «это по плану» ([planned]) или «отдельно».
 * [match] — что нашлось в плане ([com.akenory.planovo.core.calc.planMatch]); null — не нашлось ничего.
 *
 * Платёж по плану отмечается «прошло» этим днём и на эту сумму. Из бюджета на период трата берётся сама — от неё
 * нужна только запись; «отдельно» записывается так, чтобы бюджет не трогать. Период уже отмечен целиком, а трата
 * «входит в него», — отмеченное уменьшается на неё.
 */
fun Budget.addSpending(
    match: PlanMatch?,
    planned: Boolean,
    date: LocalDate,
    amount: Money,
    categoryId: Long,
    note: String,
    today: LocalDate,
): Change {
    val plain = addOneOff(date, amount, categoryId, note, today)
    return when (match?.kind) {
        null -> plain
        PlanMatchKind.PAYMENT -> if (planned) markPaid(match.operation, date, amount, note) else plain
        PlanMatchKind.BUDGET -> if (planned) plain else plain.separate()
        PlanMatchKind.MARKED -> if (!planned) plain else {
            val rest = maxOf(Money.ZERO, match.operation.amount - amount)
            setAmount(match.operation, rest) + plain
        }
    }
}

/** Платёж из плана прошёл [date] на [amount]: план правится под факт, заметка дополняется. */
fun Budget.markPaid(op: Operation, date: LocalDate, amount: Money, note: String = ""): Change {
    var budget = this
    var total = Change()
    fun step(change: Change) {
        total += change
        budget = budget.apply(change)
    }
    step(budget.doneOn(op, date))
    if (amount != op.amount) step(budget.setAmount(op, amount))
    val text = note.trim()
    if (text.isNotEmpty() && text != op.note.trim()) step(budget.setNote(op, listOf(op.note.trim(), text).filter { it.isNotEmpty() }.joinToString("; ")))
    return total
}

/** Трата отдельно от бюджета периода: у неё есть своя сумма «по плану», поэтому из бюджета она не берётся. */
private fun Change.separate(): Change = copy(oneOffs = oneOffs.mapValues { (_, op) -> op?.copy(plannedAmount = op.amount) })

/**
 * Не помнят, на что именно, но знают примерно сколько (этап 25): [total] — всего на эту статью за прошедшие периоды
 * [ops], вместе с уже внесёнными покупками. Остальное раскладывается по периодам так же, как в плане, и отмечается
 * «прошло» с пометкой «примерно»: придёт выписка — она заменит прикидку настоящими суммами.
 */
fun Budget.spreadSpent(ops: List<Operation>, total: Money): Change {
    if (ops.isEmpty()) return Change()
    val rest = total - ops.sumOfMoney { it.envelope?.spent ?: Money.ZERO }
    if (rest <= Money.ZERO) return editAll(ops) { closeRest(it) }
    val weights = ops.map { it.amount.kopecks }.let { all -> if (all.all { it <= 0 }) all.map { 1L } else all }
    val sum = weights.sum()
    val shares = weights.map { w -> rest.kopecks / 100 * w / sum * 100 }.toMutableList()
    // Копейки и рубли от деления — последнему из тех, кому что-то досталось.
    val last = weights.indexOfLast { it > 0 }
    shares[last] = rest.kopecks - shares.sumOf { it } + shares[last]
    val share = ops.indices.associateBy { ops[it] }
    return editAll(ops) { op ->
        val part = Money(shares[share.getValue(op)])
        if (part <= Money.ZERO) closeRest(op)
        else {
            val done = setStatus(op, OpStatus.FACT)
            val after = apply(done)
            val sized = after.setAmount(op, part)
            done + sized + after.apply(sized).setNote(op, APPROXIMATELY)
        }
    }
}

/** Заметка прикидки: сумма не из банка, а по памяти. */
const val APPROXIMATELY = "примерно"

/** Куда записывать траты, про которые не вспомнили: статья и правка, если её ещё нет. */
data class Forgotten(val categoryId: Long, val change: Change)

/**
 * «Не помню, на что» (этап 25): отдельная статья — в отчётах видно, сколько денег ушло неизвестно куда, а сумма месяца
 * верна. Заводится сама, когда понадобится, в разовых тратах или «прочем».
 */
fun Budget.forgottenCategory(): Forgotten {
    categories.firstOrNull { it.name.equals(FORGOTTEN, ignoreCase = true) && kindOf(it.id) == SectionKind.EXPENSE }
        ?.let { return Forgotten(it.id, Change()) }
    val expense = sections.filter { it.kind == SectionKind.EXPENSE }.sortedBy { it.order }
    fun named(part: String): Section? = expense.firstOrNull { it.name.contains(part, ignoreCase = true) }
    val section = named("разов") ?: named("проч") ?: named("повседнев") ?: expense.first()
    val change = addCategory(section.id, FORGOTTEN)
    return Forgotten(change.categories.keys.single(), change)
}

const val FORGOTTEN = "Не помню, на что"
