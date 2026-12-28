package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.nameOf
import com.akenory.planovo.core.edit.isEditable
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/** Сверка строк выписок с бюджетом: порядок шагов — в [Reconcile]. */
internal class StatementMatcher(
    private val budget: Budget,
    private val statements: List<Statement>,
    private val today: LocalDate,
    private val ownKeys: Set<String>,
    days: List<ClosedRange<LocalDate>>,
    memory: StatementMemory,
    repeats: Map<Int, Int>,
) {
    private class Row(val id: Int, val statement: Int, val line: StatementLine, val key: String) {
        /** Статья, в которой уверены: по прошлым выпискам и записям. */
        var category: Long? = null

        /** Догадка помощника: платёж по ней узнаём, а про перевод и поступление спрашиваем. */
        var guess: Long? = null
        val likely: Long? get() = category ?: guess
        var group: ImportGroup? = null
        var amount = line.amount.abs()
        var refund = Money.ZERO
        var pair: Int? = null
        var operation: Operation? = null
        var question: ImportQuestion? = null
        var budget: Operation? = null
        var hint: Operation? = null
        val kind = if (line.isExpense) SectionKind.EXPENSE else SectionKind.INCOME

        fun daysTo(op: Operation) = abs(op.date.epochDay - line.date.epochDay)
        fun differenceWith(op: Operation) = abs(op.amount.kopecks - amount.kopecks)
    }

    private class Match(val row: Row, val op: Operation, val sure: Boolean)

    private val rows: List<Row>
    private val routes: PlanRoutes
    private val used = HashSet<Operation>()
    private val active = budget.categories.filter { !it.archived }.mapTo(HashSet()) { it.id }

    init {
        val learned = Reconcile.learnedCategories(budget)
        rows = statements.flatMapIndexed { s, statement -> statement.lines.map { s to it } }.mapIndexed { i, (s, line) ->
            val key = Reconcile.merchantKey(line.text)
            Row(i, s, line, key).apply {
                category = (memory.category(i) ?: learned[key])?.takeIf { it.suits(kind) }
                guess = memory.guess(i)?.takeIf { it.suits(kind) }
            }
        }
        val near = if (rows.isEmpty()) emptyList() else operations(rows.minOf { it.line.date }, rows.maxOf { it.line.date })
        routes = PlanRoutes(budget, near, days, memory.isFilled)
        near.filterTo(used, memory.isTaken)
        for ((id, same) in repeats) {
            rows[id].group = ImportGroup.REPEATED
            rows[id].pair = same
        }
    }

    /** Операции рядом с днями выписки и бюджеты периодов, которые она задевает: день бюджета может быть и в конце месяца. */
    private fun operations(first: LocalDate, last: LocalDate): List<Operation> {
        val near = first.plusDays(-LOOK_BACK)..last.plusDays(LOOK_AHEAD)
        return Forecast(budget, today, maxOf(last, today).plusDays(MONTH)).operations.filter { op ->
            op.isEditable && op.categoryId != null && (op.date in near || op.envelope.let { it != null && it.from <= last && it.to >= first })
        }
    }

    private fun Long.suits(kind: SectionKind) = this in active && budget.kindOf(this) == kind

    fun review(): ImportReview {
        ownPairs()
        refunds()
        recorded()
        planned()
        words()
        routed()
        return ImportReview(statements, rows.map(::item), routes)
    }

    private fun item(row: Row) = ImportItem(
        id = row.id,
        statement = row.statement,
        line = row.line,
        group = row.group!!,
        amount = row.amount,
        merchant = Reconcile.merchant(row.line.text),
        key = row.key,
        question = row.question,
        categoryId = row.likely.takeIf { row.group != ImportGroup.OWN && row.group != ImportGroup.MERGED && row.group != ImportGroup.REPEATED },
        operation = row.operation,
        refund = row.refund,
        pair = row.pair,
        budget = row.budget,
        hint = row.hint,
    )

    /** 1. Встречные пары между выписками: ушло с одной карты и пришло на другую. Покупка в знакомом месте — не перевод. */
    private fun ownPairs() {
        for (out in rows) {
            if (out.group != null || out.kind != SectionKind.EXPENSE || out.category != null && !Reconcile.isTransfer(out.line.text)) continue
            val income = rows.firstOrNull {
                it.group == null && it.statement != out.statement && it.kind == SectionKind.INCOME && it.amount == out.amount &&
                    abs(it.line.date.epochDay - out.line.date.epochDay) <= 1
            } ?: continue
            out.group = ImportGroup.OWN
            income.group = ImportGroup.OWN
            out.pair = income.id
            income.pair = out.id
        }
    }

    /** 2. Возвраты: поступление с тем же описанием после покупки в той же выписке. */
    private fun refunds() {
        for (back in rows) {
            if (back.group != null || back.kind == SectionKind.EXPENSE || back.key.isEmpty()) continue
            val purchase = rows.filter {
                it.group == null && it.statement == back.statement && it.kind == SectionKind.EXPENSE && it.key == back.key &&
                    it.line.date <= back.line.date && it.amount >= back.amount
            }.maxByOrNull { it.line.date.epochDay } ?: continue
            purchase.amount -= back.amount
            purchase.refund += back.amount
            back.group = ImportGroup.MERGED
            back.pair = purchase.id
            if (purchase.amount == Money.ZERO) purchase.group = ImportGroup.MERGED
        }
    }

    /**
     * 3. Уже записано: та же сумма (до рубля) рядом по дню. Записанное рукой другой статьёй или за другой день на
     * круглую сумму — может быть и другой тратой: спрашиваем. Совпало до копеек — узнаём и статью этого места.
     */
    private fun recorded() {
        val facts = routes.operations.filter { it.status == OpStatus.FACT && it.amount > Money.ZERO && it !in used && !routes.isBudget(it) }
        val before = loadedBefore(facts.filter { it.isFromStatement })
        val matches = rows.filter { it.group == null }.flatMap { row -> facts.mapNotNull { op -> recordedAs(row, op, row.statement in before) } }
            .sortedWith(compareBy({ !it.sure }, { !sameText(it.op.note, it.row.line.text) }, { it.row.daysTo(it.op) }, { it.row.differenceWith(it.op) }, { it.row.id }))
        assign(matches, ImportGroup.RECORDED, ImportQuestion.SAME)
        val taught = rows.filter { it.group == ImportGroup.RECORDED && it.likely == null && it.key.isNotEmpty() && !it.amount.isRound }
            .groupBy({ it.key to it.kind }, { it.operation!!.categoryId!! }).filterValues { it.distinct().size == 1 }
        for (row in rows) if (row.group == null && row.likely == null) {
            row.category = taught[row.key to row.kind]?.first()?.takeIf { it.suits(row.kind) }
        }
    }

    /** Выписки, которые уже вносили — такой же выпиской или из уведомлений: больше половины их строк записано из банка. */
    private fun loadedBefore(facts: List<Operation>): Set<Int> {
        if (facts.isEmpty()) return emptySet()
        val known = facts.minOf { it.date }..facts.maxOf { it.date }
        return rows.filter { it.group == null }.groupBy { it.statement }.filterValues { list ->
            val days = list.minOf { it.line.date }..list.maxOf { it.line.date }
            val free = facts.filterTo(ArrayList()) { it.date.plusDays(1) >= days.start && it.date.plusDays(-1) <= days.endInclusive }
            val total = minOf(list.count { it.line.date in known }, free.size)
            val found = list.count { row -> free.firstOrNull { it.kind == row.kind && row.differenceWith(it) == 0L && row.daysTo(it) <= 1 }?.let(free::remove) == true }
            found * 2 > total
        }.keys
    }

    /** [before] — эту выписку уже вносили. */
    private fun recordedAs(row: Row, op: Operation, before: Boolean): Match? {
        val days = row.daysTo(op)
        val difference = row.differenceWith(op)
        if (op.kind != row.kind || days > RECORDED_DAYS || difference > RUBLE) return null
        if (op.isFromStatement) {
            // Внесено прошлой выпиской или из уведомления: там описание может быть другим, зато сумма — до копейки. А вот
            // 500 ₽ со второй карты семьи под другим названием — скорее другая покупка.
            val same = sameText(op.note.substringAfterLast(Reconcile.NOTE_PREFIX), row.line.text) || days <= 1 && (before || !row.amount.isTens)
            return if (difference == 0L && same) Match(row, op, sure = true) else null
        }
        val related = row.likely?.let { routes.isRelated(it, op.categoryId!!) } ?: true
        return when {
            related && (days <= 1 || !row.amount.isRound) -> Match(row, op, sure = true)
            related || days <= 1 || !row.amount.isRound -> Match(row, op, sure = false)
            else -> null
        }
    }

    /**
     * 4. По плану на ту же сумму. Совпала только круглая сумма, а в описании — ни слова о платеже: это может быть и
     * просто покупка (2 300 ₽ в супермаркете — и «Собака» на 2 300 ₽), поэтому спрашиваем. Строка, где деньги ушли в
     * банк, важнее перевода на свою же карту, с которого их взяли.
     */
    private fun planned() {
        val plans = routes.operations.filter { it.status == OpStatus.PLAN && it.amount > Money.ZERO && it !in used && !routes.isBudget(it) }
        fun matches(list: List<Row>) = list.flatMap { row -> plans.mapNotNull { op -> plannedAs(row, op) } }
            .sortedWith(compareBy({ !it.sure }, { it.row.daysTo(it.op) }, { it.row.differenceWith(it.op) }, { it.row.id }))
        assign(matches(rows.filter { it.group == null }), ImportGroup.PLAN, ImportQuestion.PLAN)
        // Перевод на свою карту с платежом такой же суммы: «между своими», пока не выяснилось другое.
        val transfers = rows.filter { it.group == ImportGroup.OWN && it.pair != null && it.kind == SectionKind.EXPENSE }
        assign(matches(transfers), ImportGroup.PLAN, ImportQuestion.PLAN)
    }

    private fun plannedAs(row: Row, op: Operation): Match? {
        if (op.kind != row.kind || row.daysTo(op) > SAME_SUM_DAYS) return null
        val difference = row.differenceWith(op)
        val close = if (row.kind == SectionKind.EXPENSE) difference <= RUBLE else difference * INCOME_SHARE <= op.amount.kopecks
        if (!close) return null
        val known = row.likely
        if (known != null) return if (routes.isRelated(known, op.categoryId!!)) Match(row, op, sure = true) else null
        val named = namesPayment(row.line.text, budget.nameOf(op) + " " + budget.category(op.categoryId!!).name)
        val exact = if (row.kind == SectionKind.EXPENSE) difference == 0L && !row.amount.isRound else !Reconcile.isTransfer(row.line.text)
        return Match(row, op, sure = named || exact)
    }

    /** Раздать пары по порядку: у строки — одна операция, у операции — одна строка. Неуверенные становятся вопросом. */
    private fun assign(matches: List<Match>, group: ImportGroup, question: ImportQuestion) {
        val done = HashSet<Row>()
        for (m in matches) {
            if (m.row in done || m.op in used) continue
            done += m.row
            used += m.op
            m.row.operation = m.op
            m.row.group = if (m.sure) group else ImportGroup.QUESTION
            m.row.question = if (m.sure) null else question
        }
    }

    /** 5–6. Между своими по словам; наличные, поступления и переводы людям — если ответа на них ещё не знаем. */
    private fun words() {
        for (row in rows) {
            if (row.group != null) continue
            val text = row.line.text
            when {
                Reconcile.isOwnTransfer(text) || row.key in ownKeys -> row.group = ImportGroup.OWN
                Reconcile.isCash(text) -> row.ask(ImportQuestion.CASH)
                row.category != null -> Unit
                row.kind == SectionKind.INCOME -> row.ask(ImportQuestion.INCOME)
                Reconcile.isTransfer(text) -> row.ask(ImportQuestion.PERSON)
                row.guess == null -> row.group = ImportGroup.NEW
            }
        }
    }

    private fun Row.ask(what: ImportQuestion) {
        group = ImportGroup.QUESTION
        question = what
    }

    /** 7. Статья известна: платёж той же статьи рядом, бюджет периода или новая трата. */
    private fun routed() {
        for (row in rows) {
            val category = row.likely
            if (row.group != null || category == null) continue
            when (val route = routes.route(row.line.date, row.amount, category) { it !in used }) {
                is Route.Enter -> {
                    row.group = ImportGroup.NEW
                    row.budget = route.budget
                }
                is Route.Payment -> {
                    row.group = ImportGroup.PLAN
                    row.operation = route.operation
                    used += route.operation
                }
                is Route.Similar -> {
                    row.ask(ImportQuestion.SAME)
                    row.operation = route.operation
                    used += route.operation
                }
                is Route.Counted -> {
                    row.group = ImportGroup.RECORDED
                    row.operation = route.operation
                }
            }
        }
        for (row in rows) if (row.likely != null && (row.group == ImportGroup.NEW || row.question == ImportQuestion.PERSON)) row.hint = sameSum(row)
    }

    /** План на ту же сумму, но с другой статьёй: внесём покупкой, а план останется ждать. */
    private fun sameSum(row: Row): Operation? =
        routes.operations.filter {
            it.status == OpStatus.PLAN && it !in used && !routes.isBudget(it) && it.kind == row.kind &&
                row.daysTo(it) <= SAME_SUM_DAYS && row.differenceWith(it) <= RUBLE
        }.minByOrNull { row.daysTo(it) }

    private companion object {
        const val RECORDED_DAYS = 3
        const val SAME_SUM_DAYS = 5

        /** Поступление узнаём и по другой сумме: до пятой части. */
        const val INCOME_SHARE = 5
        const val LOOK_BACK = 15
        const val LOOK_AHEAD = 12
        const val MONTH = 31

        /** Рубль: на столько сумма в банке может отличаться от записанной. */
        const val RUBLE = 100L

        /** Круглая — до сотни рублей: так пишут планы и так совпадают случайно. */
        val Money.isRound: Boolean get() = kopecks % 10_000 == 0L

        /** До десятки рублей: у двух карт за месяц таких совпадений несколько. */
        val Money.isTens: Boolean get() = kopecks % 1_000 == 0L
    }
}
