package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.schedule.nominalDates
import kotlinx.datetime.LocalDate

// Бюджет на период (этап 25, решение 28.12): еда на неделю, автобус на день, бензин на месяц. Это не платёж, а деньги,
// которые тратят несколькими покупками. Поэтому покупка той же статьи берётся из него, а не прибавляется сверху:
// внесли «+ 1 200» — в недельном плане из 6 500 осталось 5 300. Остаток не хранится, а считается из самих трат, поэтому
// он верен и после правки или удаления покупки, и после загрузки выписки, и на втором телефоне.

/**
 * Бюджет периода [from]…[to]: [whole] — сколько записано в плане, [planned] — сколько из этого отведено сейчас,
 * [spent] — сколько уже потрачено отдельными тратами, [date] — день по плану (саму операцию остаток может перенести
 * на завтра). [partial] — счёт с последней сверки: что было до неё, неизвестно, но оно уже в остатке, поэтому
 * [planned] — только доля оставшихся дней; без сверки посреди периода [planned] и [whole] равны. [asOf] — день, на
 * который посчитано: остаток, отмеченный «потратили», записывается не позже него.
 */
data class Envelope(
    val from: LocalDate,
    val to: LocalDate,
    val whole: Money,
    val planned: Money,
    val spent: Money,
    val date: LocalDate,
    val asOf: LocalDate,
    val partial: Boolean = false,
) {
    val rest: Money get() = maxOf(Money.ZERO, planned - spent)

    /** Потрачено больше, чем отводили. */
    val over: Money get() = maxOf(Money.ZERO, spent - planned)

    /** Из бюджета уже брали: сумма и день на экране — остаток, а не то, что записано в плане. */
    val started: Boolean get() = partial || spent > Money.ZERO
}

/** Регулярная — бюджет на период: недельная или ежедневная трата и любая повседневная, кроме ежегодной (это событие). */
fun Budget.isEnvelope(rule: Rule, everyday: Set<Long> = everydayCategoryIds()): Boolean =
    kindOf(rule.categoryId) == SectionKind.EXPENSE &&
        (rule.schedule is Schedule.Weekly || rule.schedule == Schedule.Daily || rule.categoryId in everyday && rule.schedule !is Schedule.Yearly)

/** День по расписанию, следующий за днём [date] того же расписания. */
fun Schedule.nextAfter(date: LocalDate): LocalDate =
    if (this is Schedule.EveryNDays) date.plusDays(n) else nominalDates(date.plusDays(1)).first()

/** Бюджет целиком израсходован или закрыт — показывать нечего, видны сами покупки. */
val Operation.isUsedUp: Boolean get() = envelope != null && amount == Money.ZERO

/** Бюджет периода, который ещё идёт или из которого уже брали: вопрос к нему — «потратили остальное?», а не «прошло?». */
val Operation.isRunning: Boolean get() = status == OpStatus.PLAN && envelope != null && (envelope.started || date != envelope.date)

/** Сумма, которую правят: у неотмеченного бюджета — он целиком, а не остаток; у остальных — сумма операции. */
val Operation.editedAmount: Money get() = envelope?.takeIf { status == OpStatus.PLAN }?.whole ?: amount

/** Трата без плана: её сумма берётся из бюджета своей статьи. Покупки из «Плана» и запланированные разовые — сами по себе. */
val Operation.isFreeSpending: Boolean
    get() = source == OperationSource.ONE_OFF && status == OpStatus.FACT && kind == SectionKind.EXPENSE &&
        plannedAmount == null && purchaseId == null && amount > Money.ZERO

/** Раздаёт траты по бюджетам: у плана остаётся остальное, у траты — сколько из неё взято из плана. */
internal class EnvelopeBook(private val budget: Budget, private val today: LocalDate) {
    private class Pot(val op: Operation, val from: LocalDate, val to: LocalDate, val everyday: Boolean) {
        val open = op.status == OpStatus.PLAN
        var limit = op.amount.kopecks
        var spent = 0L
        var partial = false
        val left: Long get() = maxOf(0L, limit - spent)
    }

    private val everyday = budget.everydayCategoryIds()
    private val rules = budget.rules.filter { budget.isEnvelope(it, everyday) }.associateBy { it.id }
    private val parents = budget.categories.associate { it.id to it.parentId }

    /** Последняя сверка: всё до неё уже в остатке. */
    private val check: LocalDate? = budget.adjustments.filter { it.date <= today }.maxOfOrNull { it.date }

    fun distribute(ops: List<Operation>): List<Operation> {
        val pots = arrayOfNulls<Pot>(ops.size)
        if (rules.isNotEmpty()) for ((i, op) in ops.withIndex()) {
            val rule = (if (op.source == OperationSource.RULE) rules[op.sourceId] else null) ?: continue
            val from = op.nominalDate ?: continue
            // До старта учёта — история: она в сумме на старте.
            if (op.status == OpStatus.SKIPPED || from > today || op.date <= budget.account.startDate) continue
            pots[i] = Pot(op, from, rule.schedule.nextAfter(from).plusDays(-1), rule.categoryId in everyday)
        }
        val all = pots.filterNotNull()
        if (all.isEmpty()) return ops
        val byCategory = all.groupBy { it.op.categoryId!! }
        val spending = ops.indices.filter { i ->
            ops[i].isFreeSpending && (ops[i].categoryId in byCategory || parents[ops[i].categoryId] in byCategory)
        }.sortedWith(compareBy({ ops[it].date }, { ops[it].sourceId }))
        val taken = LongArray(ops.size)
        val (before, after) = if (check == null) Pair(emptyList(), spending) else spending.partition { ops[it].date <= check }
        for (i in before) taken[i] = take(ops[i], byCategory)
        // Сверка в середине периода, а трат до неё не записывали: сколько ушло, неизвестно, но это уже в остатке.
        if (check != null) for (pot in all) {
            if (!pot.open || !pot.everyday || pot.spent > 0) continue
            if (check < maxOf(pot.op.date, pot.from) || check >= pot.to) continue
            val days = pot.to.epochDay - pot.from.epochDay + 1
            pot.limit = floorSmall(pot.limit * (pot.to.epochDay - check.epochDay) / days)
            pot.partial = true
        }
        for (i in after) taken[i] = take(ops[i], byCategory)
        return ops.mapIndexed { i, op ->
            val pot = pots[i]
            when {
                pot != null -> result(pot)
                taken[i] > 0 -> op.copy(fromPlan = Money(taken[i]))
                else -> op
            }
        }
    }

    /**
     * Из какого бюджета трата: своя статья важнее общей, поздний период — раннего (их может быть два). Из отмеченного
     * «прошло» не берём — он уже посчитан целиком; запоминаем только, сколько потратили кроме него. Ответ — сколько взято.
     */
    private fun take(op: Operation, byCategory: Map<Long, List<Pot>>): Long {
        val category = op.categoryId!!
        val fits = (byCategory[category].orEmpty() + parents[category]?.let { byCategory[it] }.orEmpty())
            .filter { op.date in it.from..it.to }
            .sortedWith(compareBy<Pot> { it.op.categoryId != category }.thenByDescending { it.from }.thenBy { it.op.sourceId })
        val open = fits.filter { it.open }
        if (open.isEmpty()) {
            fits.firstOrNull()?.let { it.spent += op.amount.kopecks }
            return 0
        }
        var rest = op.amount.kopecks
        for (pot in open) {
            val part = minOf(rest, pot.left)
            pot.spent += part
            rest -= part
        }
        // Больше бюджета — остальное сверх плана, но записано за ним же: видно, на сколько перебрали.
        if (rest > 0) open.first().spent += rest
        return op.amount.kopecks - rest
    }

    private fun result(pot: Pot): Operation {
        val op = pot.op
        val envelope = Envelope(pot.from, pot.to, op.amount, Money(pot.limit), Money(pot.spent), op.date, today, pot.partial)
        if (!pot.open) return op.copy(envelope = envelope)
        // Из бюджета ещё не брали: повседневная неделя идёт — её деньги пока на картах, и спрашивать рано. Прошла — ждёт
        // ответа в свой день. А раз в месяц (телефон) или по средам (кружок) — чаще всего платёж своего числа: про него
        // спрашиваем сразу.
        val waitsForEnd = pot.everyday && pot.to.epochDay - pot.from.epochDay < SHORT_DAYS && today > op.date && today <= pot.to
        if (!envelope.started && !waitsForEnd) return op.copy(envelope = envelope)
        // Остаток ещё на картах: он тратится с завтрашнего дня, а когда период кончился — ждёт ответа в последний его день.
        val date = maxOf(op.date, minOf(today.plusDays(1), pot.to))
        return op.copy(date = date, amount = envelope.rest, effect = -envelope.rest, envelope = envelope)
    }

    private companion object {
        const val SHORT_DAYS = 8
    }

    private fun floorSmall(kopecks: Long): Long = if (kopecks < 10_000) kopecks else kopecks - kopecks.mod(1_000L)
}
