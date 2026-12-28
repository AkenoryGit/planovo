package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.schedule.occurrences
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

/** Откуда операция; [CUSHION] — движение подушки (этап 15б): на остаток влияет, в доходы и расходы не входит. */
enum class OperationSource { RULE, ONE_OFF, ADJUSTMENT, CUSHION }

/** Одна операция в ленте — из правила, разовая или корректировка счёта. */
data class Operation(
    val date: LocalDate,
    /** Сумма, как её вносили (обычно положительная). */
    val amount: Money,
    /** Влияние на остаток: + доход, − расход, ± корректировка. У пропущенной — 0. */
    val effect: Money,
    /** Категория; null — корректировка счёта. */
    val categoryId: Long?,
    val kind: SectionKind?,
    val status: OpStatus,
    val source: OperationSource,
    /** id правила, разовой операции или корректировки. */
    val sourceId: Long,
    /** Для вхождения правила — номинальная дата (ключ исключения). */
    val nominalDate: LocalDate? = null,
    /** Как планировали: дата и сумма; null — не планировали. */
    val plannedDate: LocalDate? = null,
    val plannedAmount: Money? = null,
    val title: String = "",
    val note: String = "",
    /** План в прошедшем дне после даты старта — «проверь». */
    val needsCheck: Boolean = false,
    /** Разовая операция покупки — её покупка («В плане» или «Куплено»). */
    val purchaseId: Long? = null,
    /** Бюджет на период (еда на неделю): [amount] и [date] у неотмеченного — остаток, а не записанное в плане. */
    val envelope: Envelope? = null,
    /** Сколько из этой траты взято из бюджета периода: на столько остаток от неё не изменился. */
    val fromPlan: Money = Money.ZERO,
    /** День до последней сверки: остаток уже взят из банка, отметка нужна только для отчётов («не проверено»). */
    val beforeCheck: Boolean = false,
)

/** Итог одного дня. Доходы и расходы — положительные суммы. */
data class DayBalance(
    val date: LocalDate,
    val income: Money,
    val expense: Money,
    val adjustments: Money,
    val balance: Money,
)

/**
 * Прогноз (ТЗ 4.4): остаток на конец каждого дня от даты старта до [horizonEnd].
 * Остатки не хранятся — прогноз каждый раз строится заново из правил и операций.
 */
class Forecast(
    val budget: Budget,
    val today: LocalDate,
    val horizonEnd: LocalDate = defaultHorizonEnd(today, budget.settings.horizonMonths),
) {
    val startDate: LocalDate = budget.account.startDate

    /** Все операции до конца горизонта (включая те, что раньше старта, — для отчётов), по дате. */
    val operations: List<Operation>

    private val firstDay = startDate.epochDay
    private val dayCount = maxOf(0, horizonEnd.epochDay - firstDay + 1)
    private val income = LongArray(dayCount)
    private val expense = LongArray(dayCount)
    private val adjust = LongArray(dayCount)
    private val moves = LongArray(dayCount)
    private val balance = LongArray(dayCount)

    init {
        val covered = budget.adjustments.filter { it.date in startDate..today }.maxOfOrNull { it.date }
        val planned = EnvelopeBook(budget, today).distribute(collectOperations()).map { op ->
            val waits = op.status == OpStatus.PLAN && op.amount != Money.ZERO && op.date > startDate && op.date < today
            if (waits) op.copy(needsCheck = true, beforeCheck = covered != null && op.date <= covered) else op
        }
        for (op in planned) {
            val i = op.date.epochDay - firstDay
            if (i < 0 || i >= dayCount || op.status == OpStatus.SKIPPED) continue
            if (op.kind == SectionKind.INCOME) income[i] += op.amount.kopecks else expense[i] += op.amount.kopecks
        }
        for (m in budget.cushionMoves) {
            val i = m.date.epochDay - firstDay
            if (i in 1 until dayCount) moves[i] += m.amount.kopecks
        }
        // Корректировка (ТЗ 4.6) — якорь: на конец своего дня остаток равен сумме из банка, что бы ни
        // поменяли в днях до неё. Её операция — разница с расчётом без неё. Одна на день: берём последнюю.
        val anchors = HashMap<Int, Adjustment>()
        for (adj in budget.adjustments) {
            val i = adj.date.epochDay - firstDay
            if (i !in 0 until dayCount) continue
            val other = anchors[i]
            if (other == null || adj.id > other.id) anchors[i] = adj
        }
        if (dayCount > 0) {
            // Остаток дня старта — введённая сумма: его операции уже в ней учтены.
            for (i in 0 until dayCount) {
                val raw = if (i == 0) budget.account.startBalance.kopecks else balance[i - 1] + income[i] - expense[i] + moves[i]
                val anchor = anchors[i]
                balance[i] = anchor?.actual?.kopecks ?: raw
                adjust[i] = balance[i] - raw
            }
        }
        operations = (planned + adjustmentOperations(anchors) + cushionOperations())
            .sortedWith(compareBy({ it.date }, { it.source }, { it.sourceId }))
    }

    /** Есть ли расчёт остатка на эту дату. */
    operator fun contains(date: LocalDate): Boolean = date.epochDay - firstDay in 0 until dayCount

    /** Остаток на конец дня; null — дата раньше старта или за горизонтом. */
    fun balanceOn(date: LocalDate): Money? {
        val i = date.epochDay - firstDay
        return if (i in 0 until dayCount) Money(balance[i]) else null
    }

    fun day(date: LocalDate): DayBalance? {
        val i = date.epochDay - firstDay
        if (i !in 0 until dayCount) return null
        return DayBalance(date, Money(income[i]), Money(expense[i]), Money(adjust[i]), Money(balance[i]))
    }

    /** Итоги всех дней от даты старта до горизонта. */
    val days: List<DayBalance> by lazy {
        List(dayCount) { i -> day(LocalDate.fromEpochDays(firstDay + i))!! }
    }

    fun operationsOn(date: LocalDate): List<Operation> = operationsByDate[date].orEmpty()

    private val operationsByDate: Map<LocalDate, List<Operation>> by lazy { operations.groupBy { it.date } }

    /** Остатки в виде массива копеек: индекс 0 — дата старта. Для быстрых показателей. */
    internal fun balanceArray(): LongArray = balance

    internal fun indexOf(date: LocalDate): Int = date.epochDay - firstDay

    internal fun dateAt(index: Int): LocalDate = LocalDate.fromEpochDays(firstDay + index)

    private fun collectOperations(): List<Operation> {
        val result = ArrayList<Operation>()
        val calendar = budget.workCalendar
        val editsByRule: Map<Long, Map<LocalDate, OccurrenceEdit>> =
            budget.edits.groupBy { it.ruleId }.mapValues { (_, list) -> list.associateBy { it.originalDate } }

        for (rule in budget.rules) {
            val kind = budget.kindOf(rule.categoryId)
            for (occ in rule.occurrences(horizonEnd, editsByRule[rule.id].orEmpty(), calendar)) {
                if (occ.date > horizonEnd) continue
                // Запас: прошедший день без отметки «прошло» — не потратили, деньги остались.
                if (rule.reserve && occ.date < today && occ.status != OpStatus.FACT) continue
                result += Operation(
                    date = occ.date,
                    amount = occ.amount,
                    effect = effectOf(kind, occ.amount, occ.status),
                    categoryId = rule.categoryId,
                    kind = kind,
                    status = occ.status,
                    source = OperationSource.RULE,
                    sourceId = rule.id,
                    nominalDate = occ.nominalDate,
                    plannedDate = occ.plannedDate,
                    plannedAmount = occ.plannedAmount,
                    title = rule.title,
                    note = occ.edit?.note ?: rule.note,
                )
            }
        }
        val purchaseTitles = budget.purchases.associate { it.id to it.title }
        for (op in budget.oneOffs) {
            if (op.date > horizonEnd) continue
            val kind = budget.kindOf(op.categoryId)
            result += Operation(
                date = op.date,
                amount = op.amount,
                effect = effectOf(kind, op.amount, op.status),
                categoryId = op.categoryId,
                kind = kind,
                status = op.status,
                source = OperationSource.ONE_OFF,
                sourceId = op.id,
                plannedDate = if (op.plannedAmount != null) op.date else null,
                plannedAmount = op.plannedAmount,
                title = op.purchaseId?.let { purchaseTitles[it] }.orEmpty(),
                note = op.note,
                purchaseId = op.purchaseId,
            )
        }
        return result
    }

    /**
     * Корректировки — операциями на разницу с расчётом. Вне расчёта (раньше старта) и повторная
     * в тот же день на остаток не влияют — у них разница на момент ввода и нулевое влияние.
     */
    private fun adjustmentOperations(anchors: Map<Int, Adjustment>): List<Operation> =
        budget.adjustments.filter { it.date <= horizonEnd }.map { adj ->
            val i = adj.date.epochDay - firstDay
            val anchored = anchors[i]?.id == adj.id
            val difference = if (anchored) Money(adjust[i]) else adj.difference
            Operation(
                date = adj.date,
                amount = difference,
                effect = if (anchored) difference else Money.ZERO,
                categoryId = null,
                kind = null,
                status = if (anchored) OpStatus.FACT else OpStatus.SKIPPED,
                source = OperationSource.ADJUSTMENT,
                sourceId = adj.id,
                title = "Сверка с банком",
                note = adj.note,
            )
        }

    /** Движения подушки — операциями без статьи: «Из подушки» (+) и «В подушку» (−); позже сегодня — план. */
    private fun cushionOperations(): List<Operation> =
        budget.cushionMoves.filter { it.date <= horizonEnd }.map { m ->
            val counted = m.date.epochDay - firstDay in 1 until dayCount
            Operation(
                date = m.date,
                amount = m.amount.abs(),
                effect = if (counted) m.amount else Money.ZERO,
                categoryId = null,
                kind = null,
                status = if (m.date > today) OpStatus.PLAN else OpStatus.FACT,
                source = OperationSource.CUSHION,
                sourceId = m.id,
                title = if (m.taken) "Из подушки" else "В подушку",
                note = m.note,
            )
        }

    /**
     * Расчётный остаток на конец [date] без корректировки этого дня — с ним сравнивается сумма из банка.
     * null — дата раньше старта или за горизонтом.
     */
    fun calculatedOn(date: LocalDate): Money? {
        val i = date.epochDay - firstDay
        return if (i in 0 until dayCount) Money(balance[i] - adjust[i]) else null
    }

    private fun effectOf(kind: SectionKind, amount: Money, status: OpStatus): Money = when {
        status == OpStatus.SKIPPED -> Money.ZERO
        kind == SectionKind.INCOME -> amount
        else -> -amount
    }

    companion object {
        /** Конец горизонта: последний день месяца через [months] месяцев от [today]. */
        fun defaultHorizonEnd(today: LocalDate, months: Int): LocalDate =
            today.yearMonth.plusMonths(months).lastDay
    }
}
