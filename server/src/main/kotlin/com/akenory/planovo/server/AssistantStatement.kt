package com.akenory.planovo.server

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.everydayCategoryIds
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.doneOn
import com.akenory.planovo.core.edit.isEditable
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setNote
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.schedule.nominalDates
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.ImportItem
import com.akenory.planovo.core.statement.ImportQuestion
import com.akenory.planovo.core.statement.ImportReview
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlin.math.abs

// Разбор выписки, которую прислал помощник: что из неё — запланированная трата (план получает сумму по факту), что —
// новая, что уже записано, о чём спросить человека. Чистые функции: по одним и тем же данным — один и тот же итог.
//
// Недельный план («Продукты, 6 500 по субботам») — это бюджет на период: его тратят несколькими покупками. Все они
// складываются в одну запись плана, и она получает их общую сумму. Период ещё идёт, а выписка уже кончилась —
// непотраченный остаток остаётся в плане, чтобы прогноз не обещал лишних денег.

/** Строка выписки: [kopecks] со знаком (минус — расход), [guess] — статья, которую предложил помощник. */
@Serializable
data class StatementRow(val day: LocalDate, val kopecks: Long, val text: String, val guess: Long? = null) {
    val amount: Money get() = Money(kopecks)
    val isExpense: Boolean get() = kopecks < 0
}

/**
 * Выписка одного счёта за [from]..[to]; [income] и [expense] — её собственные итоги, если они в ней есть. Счёт
 * [MANUAL] — не выписка, а сказанное в чате: такая трата идёт тем же путём.
 */
@Serializable
data class StatementPart(
    val account: String,
    val from: LocalDate,
    val to: LocalDate,
    val rows: List<StatementRow>,
    val income: Long? = null,
    val expense: Long? = null,
)

/** «Счёт» трат, о которых человек сказал в чате. */
const val MANUAL = ""

/** Что решил человек (или помощник) по строке: статья, операция плана, «не по плану» или «не учитывать». */
@Serializable
data class RowAnswer(val category: Long? = null, val operation: String? = null, val unplanned: Boolean = false, val skip: Boolean = false)

/** Присланное до записи: выписки по счетам и ответы по номерам строк (с единицы, сквозные). */
@Serializable
data class StatementDraft(val parts: List<StatementPart>, val answers: Map<Int, RowAnswer> = emptyMap()) {
    val rows: List<StatementRow> get() = parts.flatMap { it.rows }
}

/**
 * Строка прежней выписки, с которой уже решили; [target] — операция, куда она попала (null — не учитывать),
 * [action] — действие, которым её записали.
 */
data class RememberedRow(
    val account: String, val day: LocalDate, val kopecks: Long, val text: String, val category: Long?, val target: String?,
    val id: Long = 0, val action: Long? = null,
)

/** Номер операции для помощника: `r<регулярная>-<дата по расписанию>`, `o<разовая>`. */
val Operation.ref: String
    get() = when (source) {
        OperationSource.RULE -> "r$sourceId-$nominalDate"
        OperationSource.ONE_OFF -> "o$sourceId"
        OperationSource.ADJUSTMENT -> "a$sourceId"
        OperationSource.CUSHION -> "c$sourceId"
    }

/** Чем кончилась строка. */
enum class RowFate {
    /** Запланированная: план получит сумму по факту. */ PLAN,
    /** Новая трата или поступление не по плану. */ NEW,
    /** Уже в бюджете. */ KNOWN,
    /** Перевод между своими счетами. */ OWN,
    /** Возврат: вычтен из покупки. */ REFUND,
    /** Раньше начала учёта: в сумме на старте это уже есть. */ EARLY,
    /** Человек решил не учитывать. */ SKIP,
    /** Нужен ответ человека. */ ASK,
}

/**
 * Строка после разбора. [amount] — без знака, за вычетом возврата; [category] — статья; [operation] — запись бюджета,
 * куда она идёт или где уже есть; [why] — почему так; [learned] — статья взята из прошлых выписок; [hint] — план на
 * ту же сумму, но с другой статьёй; [pair] — у возврата: строка покупки; [old] — решено ещё по прежней выписке.
 */
data class SortedRow(
    val n: Int,
    val row: StatementRow,
    val account: String,
    val fate: RowFate,
    val amount: Money,
    val category: Long? = null,
    val operation: Operation? = null,
    val why: String = "",
    val learned: Boolean = false,
    val hint: Operation? = null,
    val pair: Int? = null,
    val old: Boolean = false,
)

/**
 * Запись плана, которая получит сумму по факту: [total] — вся сумма ([before] — из прошлых выписок),
 * [rest] — сколько останется в плане на [restDate], [oldRest] — прежний остаток этого же периода,
 * [gap] — начало периода, которого в выписке нет.
 */
data class FilledPlan(
    val operation: Operation,
    val rows: List<SortedRow>,
    val total: Money,
    val before: Money = Money.ZERO,
    val period: ClosedRange<LocalDate>? = null,
    val rest: Money? = null,
    val restDate: LocalDate? = null,
    val oldRest: OneOff? = null,
    val gap: Boolean = false,
) {
    val planned: Money get() = operation.plannedAmount ?: operation.amount
}

/** Итог разбора: строки, записи плана с суммой по факту и планы периода, которых в выписке нет. */
data class SortedStatement(val rows: List<SortedRow>, val plans: List<FilledPlan>, val missing: List<Operation>) {
    fun of(fate: RowFate): List<SortedRow> = rows.filter { it.fate == fate }

    /** Отпечаток: то же ли самое получится при записи, что показали человеку. */
    val print: String
        get() = rows.joinToString(";") { "${it.n}:${it.fate}:${it.operation?.ref}:${it.category}:${it.amount.kopecks}" } +
            "|" + plans.joinToString(";") { "${it.operation.ref}:${it.total.kopecks}:${it.rest?.kopecks}:${it.restDate}" }
}

/**
 * Что записать: правка бюджета, строки в память и номера прежних строк, которые больше не верны; [targets] — в какую
 * операцию попала строка с этим номером.
 */
class StatementChange(val change: Change, val remember: List<RememberedRow>, val forget: List<Long>, val targets: Map<Int, String>)

/** Разобрать [draft] по бюджету на [today]; [saved] — строки прежних выписок; [keepRest] — оставлять остаток в плане. */
class StatementSorter(
    private val budget: Budget,
    private val today: LocalDate,
    private val draft: StatementDraft,
    saved: List<RememberedRow>,
    private val keepRest: Boolean = true,
) {
    private class Line(val n: Int, val account: String, val row: StatementRow)

    /** Выписка одного счёта целиком: длинную помощник присылает частями. */
    private class Sheet(val key: String, val from: LocalDate, val to: LocalDate, val lines: List<Line>)

    private val lines = draft.parts.flatMap { part -> part.rows.map { part.account to it } }.mapIndexed { i, (account, row) -> Line(i + 1, account, row) }
    private val sheets = draft.parts.groupBy { accountKey(it.account) }.map { (key, parts) ->
        Sheet(key, parts.minOf { it.from }, parts.maxOf { it.to }, lines.filter { accountKey(it.account) == key })
    }
    private val from = draft.parts.minOf { it.from }
    private val to = draft.parts.maxOf { it.to }
    private val rules: Map<Long, Rule> = budget.rules.associateBy { it.id }
    private val everyday = budget.everydayCategoryIds()

    private val operations: List<Operation> =
        Forecast(budget, today, maxOf(to, today).plusDays(ENVELOPE_DAYS)).operations.filter { it.isEditable }
    private val byRef = operations.associateBy { it.ref }

    /** Прежние решения. Отметку «прошло» с тех пор сняли — строки этой записи разбираем заново. */
    private val memory: List<RememberedRow>
    private val outdated: List<RememberedRow>

    init {
        val (valid, stale) = saved.partition { r -> r.target == null || byRef[r.target].let { it == null || it.status == OpStatus.FACT } }
        memory = valid
        outdated = stale
    }

    /** Сколько по каждой операции уже набралось из прежних выписок. */
    private val filled: Map<String, Money> = memory.filter { it.target != null }.groupBy { it.target!! }
        .mapValues { (ref, rows) -> Money(rows.sumOf { it.kopecks }).let { if (byRef[ref]?.kind == SectionKind.INCOME) it else -it } }

    private val out = HashMap<Int, SortedRow>()
    private val matched = HashMap<Int, RememberedRow>()
    private val envelopes = LinkedHashMap<String, MutableList<SortedRow>>()
    private val singles = LinkedHashMap<String, MutableList<SortedRow>>()

    fun sort(): SortedStatement {
        draft.answers.keys.firstOrNull { it !in 1..lines.size }?.let { refuse("Строки $it нет: в разборе их ${lines.size}") }
        for (line in lines) if (line.row.day <= budget.account.startDate) {
            place(line, RowFate.EARLY, why = "раньше начала учёта (${Words.date(budget.account.startDate)}): в сумме на старте это уже есть")
        }
        remembered()
        answered()
        reconciled()
        val plans = plans()
        val touched = plans.mapTo(HashSet()) { it.operation.ref } + plans.mapNotNull { p -> p.oldRest?.let { "o${it.id}" } }
        val missing = operations.filter {
            it.status == OpStatus.PLAN && it.date in from..minOf(to, today) && it.date > budget.account.startDate && it.ref !in touched &&
                (!isEnvelope(it) || periodOf(it).endInclusive <= to)
        }
        return SortedStatement(lines.map { out.getValue(it.n) }, plans, missing)
    }

    private fun place(
        line: Line, fate: RowFate, amount: Money = line.row.amount.abs(), category: Long? = null, operation: Operation? = null,
        why: String = "", learned: Boolean = false, hint: Operation? = null, pair: Int? = null, old: Boolean = false,
    ): SortedRow =
        SortedRow(line.n, line.row, line.account, fate, amount, category, operation, why, learned, hint, pair, old).also { out[line.n] = it }

    // --- 1. Уже решённое по прежним выпискам ---

    /**
     * Та же выписка второй раз или пересекающаяся. Счета сравниваем не только по названию (помощник может назвать
     * иначе): если большая часть строк прежней выписки за эти дни нашлась и здесь — это тот же счёт. Поэтому
     * одинаковый билет на автобус у мужа и у жены не сольётся в один. Сказанное в чате узнаём по сумме и дню:
     * «продукты» там — это «PYATEROCHKA 1234» здесь.
     */
    private fun remembered() {
        val groups = memory.groupBy { it.action to accountKey(it.account) }
        val used = HashSet<RememberedRow>()
        for (sheet in sheets.filter { it.key != MANUAL }) for ((group, rows) in groups.entries.sortedBy { it.key.second == MANUAL }) {
            val inside = rows.filter { it.day in sheet.from..sheet.to && it !in used }
            if (inside.isEmpty()) continue
            val said = group.second == MANUAL
            val waiting = sheet.lines.filter { it.n !in out }
            val exact = match(waiting, inside, said) { a, b -> a.day == b.day }
            if (!said && group.second != sheet.key && exact.size * 2 < inside.size) continue
            // Банк мог перенести дату на день-другой: недостающее ищем рядом, но только среди строк этих же дней.
            val near = match(waiting - exact.keys, inside - exact.values.toSet(), said) { a, b -> abs(a.day.epochDay - b.day.epochDay) <= SHIFT_DAYS }
            for ((line, old) in exact + near) {
                used += old
                known(line, old)
            }
        }
    }

    private fun match(
        waiting: List<Line>, rows: List<RememberedRow>, anyText: Boolean, near: (StatementRow, RememberedRow) -> Boolean,
    ): Map<Line, RememberedRow> {
        val free = rows.toMutableList()
        val found = LinkedHashMap<Line, RememberedRow>()
        for (line in waiting) {
            val old = free.filter { it.kopecks == line.row.kopecks && near(line.row, it) && (anyText || sameText(it.text, line.row.text)) }
                .minByOrNull { abs(it.day.epochDay - line.row.day.epochDay) } ?: continue
            free.remove(old)
            found[line] = old
        }
        return found
    }

    private fun known(line: Line, old: RememberedRow) {
        val op = old.target?.let(byRef::get)
        val why = when {
            old.target == null -> "в прошлый раз решили не учитывать"
            op == null -> "уже вносили, но записи больше нет: похоже, её удалили в приложении"
            old.account == MANUAL -> "уже записано с ваших слов"
            else -> "уже внесено из выписки"
        }
        matched[line.n] = old
        place(line, RowFate.KNOWN, category = old.category, operation = op, why = why, old = true)
    }

    // --- 2. Ответы человека ---

    private fun answered() {
        if (draft.answers.isEmpty()) return
        val refunds = refunds()
        for (line in lines) {
            val answer = draft.answers[line.n] ?: continue
            if (out[line.n]?.fate == RowFate.EARLY) continue
            out[line.n]?.takeIf { it.old && it.operation != null }?.let {
                refuse("Строка ${line.n} уже внесена (${it.operation!!.ref}). Исправить можно саму операцию: update_operations")
            }
            // Спрашивали о покупке уже без возврата — и ответ о ней же, а не о полной сумме.
            val back = refunds[line.n].orEmpty().filter { it.n !in draft.answers }
            val amount = line.row.amount.abs() - Money(back.sumOf { it.row.kopecks })
            if (answer.skip) {
                place(line, RowFate.SKIP, why = "решили не учитывать")
                back.forEach { place(it, RowFate.SKIP, why = "возврат по строке ${line.n}, которую не учитываем", pair = line.n) }
                continue
            }
            back.forEach { place(it, RowFate.REFUND, why = "возврат по строке ${line.n}", pair = line.n) }
            if (amount == Money.ZERO) {
                place(line, RowFate.REFUND, amount, why = RETURNED)
                continue
            }
            if (answer.category != null && answer.category !in parents) refuse("Строка ${line.n}: такой статьи нет")
            val category = answer.category ?: learned[Reconcile.merchantKey(line.row.text)] ?: line.row.guess
            val ref = answer.operation
            when {
                // Человек назвал саму операцию: её сумма — из выписки, даже если отметили вручную другой.
                ref != null -> {
                    val op = byRef[ref] ?: refuse("Строка ${line.n}: операции $ref нет рядом с этими днями")
                    val returned = op.kind == SectionKind.EXPENSE && !line.row.isExpense
                    if (op.kind != line.kind && !returned) refuse("Строка ${line.n} — расход, а $ref — поступление")
                    if (!returned && isEnvelope(op) && op.status == OpStatus.FACT && !isOpen(op)) place(line, RowFate.KNOWN, amount, answer.category ?: op.categoryId, op, BY_HAND)
                    else toPlan(line, op, answer.category, if (returned) -amount else amount, if (returned) "возврат денег за покупку" else DECIDED)
                }
                category == null -> refuse("Строка ${line.n}: нужна статья")
                answer.unplanned -> place(line, RowFate.NEW, amount, category, why = DECIDED)
                else -> route(line, amount, category, DECIDED)
            }
        }
    }

    /** Какие поступления — возврат за какую строку. Ищем по всем строкам сразу: ответ про покупку её возврат не отменяет. */
    private fun refunds(): Map<Int, List<Line>> {
        val (flat, review) = reviewed(lines.filter { it.n !in out }, budget)
        return review.items.filter { it.group == ImportGroup.MERGED && it.pair != null }.groupBy({ flat[it.pair!!].n }, { flat[it.id] })
    }

    /** Сверка ядра по строкам [waiting]: номер строки в её ответе — место в первом списке. */
    private fun reviewed(waiting: List<Line>, budget: Budget): Pair<List<Line>, ImportReview> {
        val sheets = waiting.groupBy { accountKey(it.account) }
        val statements = sheets.map { (key, rows) ->
            Statement(key, rows.map { StatementLine(it.row.day, it.row.amount, it.row.text) }, Money.ZERO, Money.ZERO, checked = false)
        }
        return sheets.values.flatten() to Reconcile.review(budget, statements, today, notCounted)
    }

    // --- 3. Остальное: сверка, как при загрузке выписки в приложении, и статьи ---

    private fun reconciled() {
        val waiting = lines.filter { it.n !in out }
        if (waiting.isEmpty()) return
        taken += envelopes.keys + singles.keys
        val (flat, review) = reviewed(waiting, budget.without(taken))
        fun category(item: ImportItem): Long? = (learned[item.key] ?: flat[item.id].row.guess)?.takeIf { it in active }
        fun fits(item: ImportItem, op: Operation) = category(item).let { it == null || related(it, op.categoryId!!) }

        // Деньги на ипотеку сначала перевели на другую свою карту: платёж — та строка, где они ушли в банк.
        val payments = HashMap<Int, Operation>()
        val transfers = HashSet<Int>()
        for (item in review.items) {
            val op = item.operation?.takeIf { item.group == ImportGroup.PLAN && item.pair != null } ?: continue
            val payment = review.items.firstOrNull {
                it.id !in payments && it.pair == null && (it.group == ImportGroup.NEW || it.group == ImportGroup.QUESTION) && flat[it.id].row.isExpense && fits(it, op) &&
                    abs(it.amount.kopecks - op.amount.kopecks) <= 100 && abs(it.line.date.epochDay - op.date.epochDay) <= SAME_SUM_DAYS
            } ?: continue
            payments[payment.id] = op
            transfers += item.id
        }
        // Точное совпадение важнее похожего: эти операции другим строкам уже не достанутся.
        taken += payments.values.map { it.ref }
        for (item in review.items) {
            val op = item.operation ?: continue
            if (item.group == ImportGroup.RECORDED || item.group == ImportGroup.PLAN && fits(item, op)) taken += op.ref
        }

        for (item in review.items) {
            val line = flat[item.id]
            val history = learned[item.key]?.takeIf { it in active }
            val category = category(item)
            val op = item.operation
            when {
                item.id in payments -> toPlan(line, payments.getValue(item.id), category, item.amount, SAME_SUM)
                item.id in transfers -> place(line, RowFate.OWN, why = OWN)
                // Не учли деньги, которые человек вернул, — это не значит, что и перевод ему не трата.
                item.group == ImportGroup.OWN && item.pair == null && !Reconcile.isOwnTransfer(line.row.text) && decisions[item.key]?.let { it.kopecks > 0 == line.row.isExpense } == true ->
                    place(line, RowFate.ASK, item.amount, category, why = QUESTIONS.getValue(if (line.row.isExpense) ImportQuestion.PERSON else ImportQuestion.INCOME))
                item.group == ImportGroup.OWN ->
                    // Помощник видит в строке покупку, а такая же сумма в тот же день пришла на другую карту: совпадение или перевод?
                    if (item.pair != null && history == null && line.row.guess != null) {
                        place(line, RowFate.ASK, category = category, why = "Столько же в тот же день прошло по другой вашей карте. Это перевод между своими (skip) или нет?")
                    } else {
                        place(line, RowFate.OWN, why = if (item.key in notCounted) "не учитываем, как в прошлый раз" else OWN)
                    }
                item.group == ImportGroup.RECORDED -> {
                    val own = op!!.note.startsWith(Reconcile.NOTE_PREFIX) && sameText(op.note.removePrefix(Reconcile.NOTE_PREFIX), line.row.text)
                    if (own || fits(item, op)) place(line, RowFate.KNOWN, category = op.categoryId, operation = op, why = "уже записано в приложении")
                    else place(line, RowFate.ASK, item.amount, category, why = "Такая сумма уже записана с другой статьёй. Это она (operation) или другая (unplanned)?", hint = op)
                }
                item.group == ImportGroup.MERGED -> {
                    val pair = item.pair?.let { flat[it].n }
                    place(line, RowFate.REFUND, amount = item.amount, why = if (pair == null) RETURNED else "возврат по строке $pair", pair = pair)
                }
                item.group == ImportGroup.PLAN && fits(item, op!!) -> toPlan(line, op, category, item.amount, SAME_SUM)
                item.group == ImportGroup.PLAN && !line.row.isExpense -> place(line, RowFate.ASK, category = category, why = QUESTIONS.getValue(ImportQuestion.INCOME), hint = op)
                // Наличные каждый раз на своё; переводы и поступления, которые человек уже объяснял, — как тогда.
                item.group == ImportGroup.QUESTION && (history == null || item.question == ImportQuestion.CASH) ->
                    place(line, RowFate.ASK, item.amount, category, why = QUESTIONS.getValue(item.question!!), learned = history != null)
                // Кому и за что перевели, знает только человек; статья от помощника здесь — подсказка.
                history == null && line.row.isExpense && isTransfer(line.row.text) -> place(line, RowFate.ASK, item.amount, category, why = "Перевод: кому и за что?", hint = op)
                category == null -> place(line, RowFate.ASK, amount = item.amount, why = "Какая это статья?")
                else -> route(line, item.amount, category, if (history != null) "как в прошлых выписках" else "", history != null, hint = op)
            }
        }
    }

    private val active = budget.categories.filter { !it.archived }.mapTo(HashSet()) { it.id }
    private val parents = budget.categories.associate { it.id to it.parentId }

    /** Статья и её подкатегория — одно и то же для плана. */
    private fun related(a: Long, b: Long) = a == b || parents[a] == b || parents[b] == a

    /** Последнее решение по каждому описанию из прежних выписок. */
    private val decisions: Map<String, RememberedRow> =
        memory.sortedWith(compareBy({ it.day }, { it.id })).associateBy { Reconcile.merchantKey(it.text) }.filterKeys { it.isNotEmpty() }

    /** Статья по описанию: из прошлых выписок — внесённых и приложением, и помощником. */
    private val learned: Map<String, Long> =
        Reconcile.learnedCategories(budget) + decisions.mapNotNull { (key, row) -> row.category?.let { key to it } }

    /** Что в прошлый раз решили не учитывать (перевод жене, на вклад) — теперь само; наличные спрашиваем каждый раз. */
    private val notCounted: Set<String> =
        decisions.filterValues { it.target == null && it.category == null && !CASH.containsMatchIn(it.text) }.keys

    // --- Куда идёт строка со статьёй ---

    private val Line.kind: SectionKind get() = if (row.isExpense) SectionKind.EXPENSE else SectionKind.INCOME

    /** Строка со статьёй [category]: бюджет периода → разовый или обычный план этой статьи → новая трата. */
    private fun route(line: Line, amount: Money, category: Long, why: String, learned: Boolean = false, hint: Operation? = null) {
        val back = budget.kindOf(category) == SectionKind.EXPENSE && !line.row.isExpense
        if (budget.kindOf(category) != line.kind && !back) {
            place(line, RowFate.ASK, amount, category, why = "Это расход, а статья — доход. К какой статье расходов его отнести?")
            return
        }
        val envelope = envelopeFor(line.row.day, category)
        if (envelope != null) {
            if (isOpen(envelope)) toPlan(line, envelope, category, if (back) -amount else amount, why, learned, hint)
            else place(line, RowFate.KNOWN, amount, category, envelope, BY_HAND, learned)
            return
        }
        if (back) {
            // Приложение хранит суммы без знака, поэтому возврат уменьшает саму покупку — какую, знает человек.
            place(line, RowFate.ASK, amount, category, why = "Похоже на возврат. За какую покупку? (operation — её id; или skip)")
            return
        }
        val single = singleFor(line.row.day, amount, category)
        val similar = if (single == null) similarTo(line.row.day, amount, category) else null
        when {
            single != null -> toPlan(line, single, category, amount, why, learned, hint)
            similar != null -> place(line, RowFate.ASK, amount, category, why = "Похоже, это уже записано вручную. Та же операция или другая?", learned = learned, hint = similar)
            else -> place(line, RowFate.NEW, amount, category, why = why, learned = learned, hint = hint)
        }
    }

    /** Операции, которые уже заняты: из прежних выписок и те, что нашлись в этой точно. */
    private val taken: MutableSet<String> = memory.mapNotNullTo(HashSet()) { it.target }

    private fun toPlan(
        line: Line, op: Operation, category: Long?, amount: Money = line.row.amount.abs(), why: String = "", learned: Boolean = false, hint: Operation? = null,
    ) {
        val row = place(line, RowFate.PLAN, amount, category ?: op.categoryId, op, why, learned, hint)
        (if (isEnvelope(op)) envelopes else singles).getOrPut(op.ref) { ArrayList() } += row
    }

    /** Бюджет на период: недельная или ежедневная регулярная и любая повседневная, кроме ежегодной. */
    private fun isEnvelope(op: Operation): Boolean {
        if (op.source != OperationSource.RULE || op.kind != SectionKind.EXPENSE) return false
        val rule = rules[op.sourceId] ?: return false
        return rule.schedule is Schedule.Weekly || rule.schedule == Schedule.Daily || rule.categoryId in everyday && rule.schedule !is Schedule.Yearly
    }

    /** Период бюджета: от его дня по расписанию до дня перед следующим. */
    private fun periodOf(op: Operation): ClosedRange<LocalDate> {
        val start = op.nominalDate!!
        val next = rules.getValue(op.sourceId).let { r -> r.schedule.nominalDates(r.start).first { it > start } }
        return start..next.plusDays(-1)
    }

    private val periods: List<Pair<Operation, ClosedRange<LocalDate>>> =
        operations.filter { isEnvelope(it) && it.status != OpStatus.SKIPPED && it.nominalDate!! in from.plusDays(-ENVELOPE_DAYS)..to }
            .map { it to periodOf(it) }

    private fun envelopeFor(day: LocalDate, category: Long): Operation? =
        periods.filter { (op, period) -> day in period && op.categoryId.let { it == category || it == parents[category] } }
            .maxWithOrNull(compareBy({ (op, _) -> op.categoryId == category }, { (op, _) -> isOpen(op) }, { (op, _) -> op.nominalDate!! }))?.first

    /**
     * Можно ли добавлять к записи плана: не отмечена; или её сумма целиком из прежних выписок; или отмечена вручную
     * «как в плане», а выписка покрывает весь период — тогда точнее сумма из неё. Сумму, вписанную рукой, не трогаем.
     */
    private fun isOpen(op: Operation): Boolean = when (op.status) {
        OpStatus.PLAN -> true
        OpStatus.SKIPPED -> false
        OpStatus.FACT -> isFilled(op) || isEnvelope(op) && op.amount == op.plannedAmount && periodOf(op).let { it.start >= from && it.endInclusive <= to }
    }

    private fun isFilled(op: Operation) = filled[op.ref]?.let { it > Money.ZERO && it == op.amount } == true

    /**
     * Обычный план этой статьи рядом по дате и сумме: счёт пришёл чуть другой или оплатили на днях раньше. Отметили
     * вручную «как в плане» — тоже он: выписка знает точную сумму.
     */
    private fun singleFor(day: LocalDate, amount: Money, category: Long): Operation? =
        near(day, amount, category, SINGLE_DAYS, SINGLE_PERCENT) { it.status == OpStatus.PLAN || it.status == OpStatus.FACT && it.amount == it.plannedAmount }

    /** Запись этой статьи, сделанная рукой почти на ту же сумму: «560» вместо 559,90. Не вторая ли это та же трата? */
    private fun similarTo(day: LocalDate, amount: Money, category: Long): Operation? =
        near(day, amount, category, SIMILAR_DAYS, SIMILAR_PERCENT) { it.status == OpStatus.FACT && !it.note.startsWith(Reconcile.NOTE_PREFIX) }

    private fun near(day: LocalDate, amount: Money, category: Long, days: Int, percent: Int, fits: (Operation) -> Boolean): Operation? =
        operations.filter { op ->
            fits(op) && !isEnvelope(op) && !isRest(op) && op.ref !in singles && op.ref !in taken && related(category, op.categoryId!!) &&
                abs(op.date.epochDay - day.epochDay) <= days && abs(op.amount.kopecks - amount.kopecks) * 100 <= op.amount.kopecks * percent
        }.minWithOrNull(compareBy({ it.status == OpStatus.FACT }, { abs(it.date.epochDay - day.epochDay) }, { abs(it.amount.kopecks - amount.kopecks) }))

    // --- 4. Записи плана с суммой по факту ---

    private fun plans(): List<FilledPlan> = (envelopes + singles).map { (ref, rows) ->
        val op = byRef.getValue(ref)
        val before = before(op, rows)
        val total = before + Money(rows.sumOf { it.amount.kopecks })
        if (total < Money.ZERO) refuse("Возвраты больше самих трат: строки ${rows.joinToString { it.n.toString() }}. Возврат за прошлую покупку отнесите к ней (operation) или не учитывайте")
        if (ref in singles) return@map FilledPlan(op, rows, total, before)
        val period = periodOf(op)
        val left = (op.plannedAmount ?: op.amount) - total
        val open = keepRest && period.endInclusive > to && left > Money.ZERO
        FilledPlan(
            op, rows, total, before, period,
            rest = left.takeIf { open },
            restDate = period.endInclusive.takeIf { open },
            oldRest = budget.oneOffs.firstOrNull { it.isRest && it.categoryId == op.categoryId && it.date == period.endInclusive },
            gap = before == Money.ZERO && period.start < from,
        )
    }.sortedBy { it.operation.date }

    /** К чему прибавляются строки: к сумме из прежних выписок, а возврат вычитается и из суммы, вписанной рукой. */
    private fun before(op: Operation, rows: List<SortedRow>): Money = when {
        op.status != OpStatus.FACT -> Money.ZERO
        rows.all { it.amount < Money.ZERO } -> op.amount
        isEnvelope(op) -> filled[op.ref] ?: Money.ZERO
        op.ref in filled -> op.amount
        else -> Money.ZERO
    }

    private fun isRest(op: Operation) = op.source == OperationSource.ONE_OFF && budget.oneOffs.any { it.id == op.sourceId && it.isRest }

    // --- Запись ---

    /** Правка бюджета и память о строках: что куда попало. */
    fun change(sorted: SortedStatement): StatementChange {
        var b = budget
        var total = Change()
        fun add(c: Change) {
            total += c
            b = b.apply(c)
        }
        val targets = HashMap<Int, String>()
        for (plan in sorted.plans) {
            val op = plan.operation
            val done = op.copy(status = OpStatus.FACT)
            if (plan.period != null) {
                // День бюджета сдвинули с выходных вперёд, а тратить уже начали: прошедшее не бывает завтрашним.
                add(if (op.date > today) b.doneOn(op, plan.rows.maxOf { it.row.day }) else b.setStatus(op, OpStatus.FACT))
                if (!b.hasOwnNote(op)) add(b.setNote(done, note(plan)))
            } else if (op.status != OpStatus.FACT) {
                add(b.doneOn(op, plan.rows.maxOf { it.row.day }))
            }
            add(b.setAmount(done, plan.total))
            val rest = plan.rest
            val old = plan.oldRest
            when {
                rest == null && old != null -> add(Change(oneOffs = mapOf(old.id to null)))
                rest != null && old != null -> add(Change(oneOffs = mapOf(old.id to old.copy(amount = rest))))
                rest != null -> {
                    val id = Ids.next()
                    val note = REST_NOTE + Words.short(op.nominalDate!!) + " — " + Words.short(plan.restDate!!)
                    add(Change(oneOffs = mapOf(id to OneOff(id, plan.restDate, rest, op.categoryId!!, OpStatus.PLAN, note = note))))
                }
            }
            plan.rows.forEach { targets[it.n] = op.ref }
        }
        for (row in sorted.of(RowFate.NEW)) {
            val id = Ids.next()
            val note = (if (row.account == MANUAL) "" else Reconcile.NOTE_PREFIX) + row.row.text.take(NOTE_LIMIT)
            add(Change(oneOffs = mapOf(id to OneOff(id, row.row.day, row.amount, row.category!!, OpStatus.FACT, note = note))))
            targets[row.n] = "o$id"
        }
        for (row in sorted.of(RowFate.REFUND)) targets[row.pair ?: continue]?.let { targets[row.n] = it }
        val decided = sorted.rows.filter { !it.old && it.fate != RowFate.ASK && it.fate != RowFate.EARLY }
        val remember = decided.map { RememberedRow(it.account, it.row.day, it.row.kopecks, it.row.text, it.category, targets[it.n] ?: it.operation?.ref) }
        // Строку разобрали заново — прежняя запись о ней больше не верна, иначе сумма посчиталась бы дважды.
        val forget = decided.mapNotNull { matched[it.n]?.id } +
            outdated.filter { old -> decided.any { it.row.kopecks == old.kopecks && abs(it.row.day.epochDay - old.day.epochDay) <= SHIFT_DAYS } }.map { it.id }
        return StatementChange(total, remember, forget, targets)
    }

    private fun note(plan: FilledPlan): String {
        val old = budget.edits.firstOrNull { it.ruleId == plan.operation.sourceId && it.originalDate == plan.operation.nominalDate }?.note
            ?.takeIf { plan.before > Money.ZERO && it.startsWith(PLAN_NOTE) }?.removePrefix(PLAN_NOTE)
        val parts = listOfNotNull(old) + plan.rows.sortedBy { it.row.day }.map { "${Words.short(it.row.day)} ${Reconcile.merchant(it.row.text)} ${it.amount.format()}".replace("  ", " ") }
        val text = StringBuilder(PLAN_NOTE)
        for ((i, part) in parts.withIndex()) {
            if (text.length + part.length > PLAN_NOTE_LIMIT) return text.append("ещё ").append(parts.size - i).toString()
            if (i > 0) text.append("; ")
            text.append(part)
        }
        return text.toString()
    }

    private fun Budget.hasOwnNote(op: Operation): Boolean =
        edits.firstOrNull { it.ruleId == op.sourceId && it.originalDate == op.nominalDate }?.note?.let { it.isNotBlank() && !it.startsWith(PLAN_NOTE) } == true

    companion object {
        /** Заметка у плана, сумма которого сложилась из покупок. Не [Reconcile.NOTE_PREFIX]: по той учатся статьи. */
        const val PLAN_NOTE = "Траты: "
        const val REST_NOTE = "Остаток плана "
        private const val NOTE_LIMIT = 120
        private const val PLAN_NOTE_LIMIT = 300
        private const val ENVELOPE_DAYS = 40
        private const val SHIFT_DAYS = 3
        private const val SINGLE_DAYS = 10
        private const val SINGLE_PERCENT = 35
        private const val SIMILAR_DAYS = 2
        private const val SIMILAR_PERCENT = 5
        private const val SAME_SUM_DAYS = 5
        private const val SAME_SUM = "та же сумма по плану"
        private const val OWN = "между своими счетами"
        private const val DECIDED = "решение человека"
        private const val RETURNED = "покупку вернули полностью"
        private const val BY_HAND = "уже учтено: эту неделю или месяц отметили вручную своей суммой"
        private val CASH = Regex("налич|банкомат|\\batm\\b|cash", RegexOption.IGNORE_CASE)
        private val TRANSFER = Regex("перевод|perevod|p2p|c2c|card2card", RegexOption.IGNORE_CASE)
        private val FEE = Regex("комисси|komissi|fee", RegexOption.IGNORE_CASE)
        private fun isTransfer(text: String) = Reconcile.isPersonTransfer(text) || TRANSFER.containsMatchIn(text) && !FEE.containsMatchIn(text)
        private val QUESTIONS = mapOf(
            ImportQuestion.CASH to "Наличные: на что потратили?",
            ImportQuestion.PERSON to "Перевод человеку: за что?",
            ImportQuestion.INCOME to "Поступление не по плану: что это?",
        )

        /** Непотраченный остаток бюджета периода, который помощник оставил в плане. */
        val OneOff.isRest: Boolean get() = status == OpStatus.PLAN && plannedAmount == null && note.startsWith(REST_NOTE)

        /** Бюджет без операций [refs]: они уже объяснены своими строками и к другим не подходят. */
        private fun Budget.without(refs: Set<String>): Budget {
            val ones = refs.filter { it.startsWith("o") }.mapNotNullTo(HashSet()) { it.drop(1).toLongOrNull() }
            val skipped = refs.filter { it.startsWith("r") }.mapNotNull { ref ->
                val (rule, date) = ref.drop(1).split('-', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                EditKey(rule.toLongOrNull() ?: return@mapNotNull null, runCatching { LocalDate.parse(date) }.getOrNull() ?: return@mapNotNull null)
            }.toSet()
            return copy(
                oneOffs = oneOffs.filter { it.id !in ones },
                edits = edits.filter { EditKey(it.ruleId, it.originalDate) !in skipped } +
                    skipped.map { OccurrenceEdit(it.ruleId, it.originalDate, status = OpStatus.SKIPPED) },
            )
        }

        /** Название счёта без пробелов и знаков: «Синий банк *1234» и «синий банк ·1234» — один счёт. */
        fun accountKey(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

        /** Одно ли место: банк и помощник пишут его по-разному («PYATEROCHKA 1234» и «Пятёрочка»). */
        fun sameText(a: String, b: String): Boolean {
            val x = skeletons(a)
            val y = skeletons(b)
            if (x.isEmpty() || y.isEmpty()) return true
            return x.any { i -> y.any { j -> i == j || minOf(i.length, j.length) >= 3 && (i.startsWith(j) || j.startsWith(i)) } }
        }

        /** Слова латиницей, без гласных и удвоений: «Пятёрочка» и «pyaterochka», «Такси» и «TAXI» дают одно и то же. */
        private fun skeletons(text: String): Set<String> =
            text.lowercase().split(Regex("[^a-zа-яё]+")).filter { it.length > 2 }.mapNotNullTo(LinkedHashSet()) { word ->
                val latin = word.map { LATIN[it] ?: it.toString() }.joinToString("")
                    .replace("sch", "6").replace("sh", "6").replace("ch", "4").replace("zh", "5").replace("ph", "f").replace("x", "ks")
                val key = StringBuilder()
                for (ch in latin) {
                    val c = when (ch) { 'w' -> 'v'; 'z' -> 's'; 'c', 'q' -> 'k'; else -> ch }
                    if (c !in "aeiouyjh" && key.lastOrNull() != c) key.append(c)
                }
                key.toString().ifEmpty { null }
            }

        private val LATIN: Map<Char, String> = mapOf(
            'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y",
            'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f",
            'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
        )
    }
}
