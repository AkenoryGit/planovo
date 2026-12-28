package com.akenory.planovo.server

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.forgottenCategory
import com.akenory.planovo.core.edit.isEditable
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.statement.BudgetUse
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.ImportItem
import com.akenory.planovo.core.statement.ImportQuestion
import com.akenory.planovo.core.statement.ImportReview
import com.akenory.planovo.core.statement.PlanRoutes
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Route
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import com.akenory.planovo.core.statement.StatementMemory
import com.akenory.planovo.core.statement.repeatedLines
import com.akenory.planovo.core.statement.sameText
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlin.math.abs

// Разбор выписки, которую прислал помощник: что из неё — платёж по плану (план получает сумму по факту), что — покупка
// из бюджета периода, что — новая трата, что уже записано и о чём спросить человека. Чистые функции: по одним и тем же
// данным — один и тот же итог.
//
// Сверяет ядро ([Reconcile]) — то же, что в приложении, поэтому одна и та же выписка разойдётся одинаково и в чате, и на
// телефоне. Здесь — чего у приложения нет: память о строках прежних выписок, догадки помощника, ответы с номером
// операции, возвраты за давние покупки, один счёт, присланный под двумя названиями.
//
// Недельный план («Продукты, 6 500 по субботам») — это бюджет на период (этап 25): покупки записываются по одной и
// берутся из него сами. Период кончился и весь есть в выписке — остальное не потратили; ещё идёт — остаток ждёт в плане.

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

/**
 * Что решил человек по строке: статья ([category]) или сама операция ([operation]). [another] — не та, что уже записана
 * или запланирована; [unplanned] — и не из бюджета периода, а сверх него; [forgot] — не помнит, на что; [skip] — не
 * учитывать.
 */
@Serializable
data class RowAnswer(
    val category: Long? = null,
    val operation: String? = null,
    val unplanned: Boolean = false,
    val skip: Boolean = false,
    val another: Boolean = false,
    val forgot: Boolean = false,
)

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
    /** Платёж по плану (или запись, о которой спрашивали): получит сумму по факту. */ PLAN,
    /** Новая запись: покупка из бюджета периода или трата не по плану. */ NEW,
    /** Уже в бюджете. */ KNOWN,
    /** Перевод между своими счетами. */ OWN,
    /** Возврат: вычтен из покупки. */ REFUND,
    /** Та же операция есть в другой присланной выписке: считаем её один раз, там. */ REPEAT,
    /** Раньше начала учёта: в сумме на старте это уже есть. */ EARLY,
    /** Человек решил не учитывать. */ SKIP,
    /** Нужен ответ человека. */ ASK,
}

/**
 * Строка после разбора. [amount] — без знака, за вычетом возврата; [category] — статья (у новой записи null — «не
 * помню, на что»); [operation] — запись бюджета, куда она идёт или где уже есть; [budget] — бюджет периода, из которого
 * возьмётся покупка, [apart] — сверх него; [why] — почему так; [learned] — статья взята из прошлых выписок; [hint] —
 * запись, о которой спрашиваем, или план на ту же сумму с другой статьёй; [pair] — у возврата: строка покупки, у повтора:
 * строка, по которой операцию и считаем; [old] — решено ещё по прежней выписке.
 */
data class SortedRow(
    val n: Int,
    val row: StatementRow,
    val account: String,
    val fate: RowFate,
    val amount: Money,
    val category: Long? = null,
    val operation: Operation? = null,
    val budget: Operation? = null,
    val apart: Boolean = false,
    val why: String = "",
    val learned: Boolean = false,
    val hint: Operation? = null,
    val pair: Int? = null,
    val old: Boolean = false,
)

/** Платёж, который получит сумму по факту: [total] — вся сумма, [before] — сколько в ней из прошлых выписок. */
data class FilledPlan(val operation: Operation, val rows: List<SortedRow>, val total: Money, val before: Money = Money.ZERO) {
    val planned: Money get() = operation.plannedAmount ?: operation.amount
}

/**
 * Бюджет периода [operation], из которого берутся покупки [rows] на [entered]. [closes] — остальное не потратили;
 * [gap] — первых дней периода в выписках нет. [filled] — сервер 0.7.0 сложил прежние покупки в сумму самой отметки, а
 * остаток записал отдельным планом [rest]: новые покупки — сверх отметки, остаток уменьшается на них.
 */
data class UsedBudget(
    val operation: Operation,
    val rows: List<SortedRow>,
    val entered: Money,
    val closes: Boolean,
    val gap: Boolean = false,
    val filled: Boolean = false,
    val rest: OneOff? = null,
) {
    private val open: Boolean get() = operation.status == OpStatus.PLAN
    private val unspent: Money get() = maxOf(Money.ZERO, (if (filled) rest?.amount ?: Money.ZERO else operation.amount) - entered)
    val planned: Money get() = if (open) operation.envelope!!.whole else operation.plannedAmount ?: operation.amount

    /** Сколько останется в плане до конца периода. */
    val left: Money get() = if (closes || !open && !filled) Money.ZERO else unspent

    /** Сколько потратили за период — вместе с внесённым раньше и с тем, что отметили без покупок. */
    val spent: Money
        get() = operation.envelope!!.spent + entered + when {
            filled -> operation.amount
            open || closes -> Money.ZERO
            else -> unspent
        }
}

/** Итог разбора: строки, платежи с суммой по факту, бюджеты периодов и планы этих дней, которых в выписке нет. */
data class SortedStatement(val rows: List<SortedRow>, val plans: List<FilledPlan>, val budgets: List<UsedBudget>, val missing: List<Operation>) {
    fun of(fate: RowFate): List<SortedRow> = rows.filter { it.fate == fate }

    /** Новое, что ни в один бюджет периода не вошло: не по плану. */
    val unplanned: List<SortedRow>
        get() {
            val inBudgets = budgets.flatMapTo(HashSet()) { b -> b.rows.map { it.n } }
            return of(RowFate.NEW).filter { it.n !in inBudgets }
        }

    /** Отпечаток: то же ли самое получится при записи, что показали человеку. */
    val print: String
        get() = rows.joinToString(";") { "${it.n}:${it.fate}:${(it.operation ?: it.budget)?.ref}:${it.category}:${it.amount.kopecks}" } +
            "|" + plans.joinToString(";") { "${it.operation.ref}:${it.total.kopecks}" } +
            "|" + budgets.joinToString(";") { "${it.operation.ref}:${it.spent.kopecks}:${it.left.kopecks}" }
}

/**
 * Что записать: правка бюджета, строки в память и номера прежних строк, которые больше не верны; [targets] — в какую
 * операцию попала строка с этим номером.
 */
class StatementChange(val change: Change, val remember: List<RememberedRow>, val forget: List<Long>, val targets: Map<Int, String>)

/**
 * Разобрать [draft] по бюджету на [today]; [saved] — строки прежних выписок. [keepRest] — остаток бюджетов: null —
 * закрыть, если период весь в выписке; true — оставить в плане; false — больше не потратят, закрыть и нынешний.
 */
class StatementSorter(
    private val budget: Budget,
    private val today: LocalDate,
    private val draft: StatementDraft,
    saved: List<RememberedRow>,
    private val keepRest: Boolean? = null,
) {
    private class Line(val n: Int, val account: String, val row: StatementRow) {
        val day: LocalDate get() = row.day
        val isManual: Boolean get() = accountKey(account) == MANUAL
        val kind: SectionKind get() = if (row.isExpense) SectionKind.EXPENSE else SectionKind.INCOME
    }

    /** Выписка одного счёта целиком: длинную помощник присылает частями. */
    private class Sheet(val key: String, val from: LocalDate, val to: LocalDate, val lines: List<Line>)

    /** Деньги за покупку вернули: [line] на [amount], статья — [category]; [from] — бюджет, который назвал человек. */
    private class Return(val line: Line, val amount: Money, val category: Long, val from: Operation? = null)

    private val lines = draft.parts.flatMap { part -> part.rows.map { part.account to it } }.mapIndexed { i, (account, row) -> Line(i + 1, account, row) }
    private val sheets = draft.parts.groupBy { accountKey(it.account) }.map { (key, parts) ->
        Sheet(key, parts.minOf { it.from }, parts.maxOf { it.to }, lines.filter { accountKey(it.account) == key })
    }
    private val from = draft.parts.minOf { it.from }
    private val to = draft.parts.maxOf { it.to }

    /** Дни, за которые выписки полные; пусто — это не выписка, а слова из чата. */
    private val days: List<ClosedRange<LocalDate>> = draft.parts.filter { accountKey(it.account) != MANUAL }.map { it.from..it.to }

    private val operations: List<Operation> =
        Forecast(budget, today, maxOf(to, today).plusDays(AHEAD_DAYS)).operations.filter { it.isEditable && it.categoryId != null }
    private val byRef = operations.associateBy { it.ref }
    private val active = budget.categories.filter { !it.archived }.mapTo(HashSet()) { it.id }

    /** Прежние решения. Отметку «прошло» с тех пор сняли — строки этой записи разбираем заново. */
    private val memory: List<RememberedRow>
    private val outdated: List<RememberedRow>

    init {
        val (valid, stale) = saved.partition { r -> r.target == null || byRef[r.target].let { it == null || it.status == OpStatus.FACT } }
        memory = valid
        outdated = stale
    }

    /** Сколько по каждой операции уже набралось из прежних строк. */
    private val filled: Map<String, Money> = memory.filter { it.target != null }.groupBy { it.target!! }
        .mapValues { (ref, rows) -> Money(rows.sumOf { it.kopecks }).let { if (byRef[ref]?.kind == SectionKind.INCOME) it else -it } }

    /** Сумма отметки сложена из прежних строк — так бюджеты периодов заполнял сервер 0.7.0. */
    private fun isFilled(op: Operation) = op.status == OpStatus.FACT && filled[op.ref]?.let { it > Money.ZERO && it == op.amount } == true

    private val routes = PlanRoutes(budget, operations, days, ::isFilled)

    /**
     * Операции, у которых уже есть своя строка: другим не подходят. Сказанное в чате свою строку в выписке ещё ждёт —
     * пока её не нашли, похожая сумма станет вопросом.
     */
    private val taken: MutableSet<String> = memory.filter { days.isEmpty() || accountKey(it.account) != MANUAL }.mapNotNullTo(HashSet()) { it.target }

    /** Последнее решение по каждому описанию из прежних выписок. */
    private val decisions: Map<String, RememberedRow> =
        memory.sortedWith(compareBy({ it.day }, { it.id })).associateBy { Reconcile.merchantKey(it.text) }.filterKeys { it.isNotEmpty() }

    /** Статья по описанию: из прошлых выписок — внесённых и приложением, и помощником. */
    private val learned: Map<String, Long> =
        Reconcile.learnedCategories(budget) + decisions.mapNotNull { (key, row) -> row.category?.let { key to it } }

    /** Что в прошлый раз решили не учитывать (перевод жене, на вклад) — теперь само; наличные спрашиваем каждый раз. */
    private val notCounted: Set<String> =
        decisions.filterValues { it.target == null && it.category == null && !Reconcile.isCash(it.text) }.keys

    private val out = HashMap<Int, SortedRow>()
    private val matched = HashMap<Int, RememberedRow>()
    private val payments = LinkedHashMap<String, MutableList<SortedRow>>()
    private val returns = ArrayList<Return>()

    fun sort(): SortedStatement {
        draft.answers.keys.firstOrNull { it !in 1..lines.size }?.let { refuse("Строки $it нет: в разборе их ${lines.size}") }
        for (line in lines) if (line.day <= budget.account.startDate) {
            place(line, RowFate.EARLY, why = "раньше начала учёта (${Words.date(budget.account.startDate)}): в сумме на старте это уже есть")
        }
        repeated()
        remembered()
        answered()
        reconciled()
        returned()
        val rows = lines.map { out.getValue(it.n) }
        val plans = plans()
        val budgets = budgets(rows)
        return SortedStatement(rows, plans, budgets, missing(plans, budgets))
    }

    private fun place(
        line: Line, fate: RowFate, amount: Money = line.row.amount.abs(), category: Long? = null, operation: Operation? = null, budget: Operation? = null,
        apart: Boolean = false, why: String = "", learned: Boolean = false, hint: Operation? = null, pair: Int? = null, old: Boolean = false,
    ): SortedRow =
        SortedRow(line.n, line.row, line.account, fate, amount, category, operation, budget, apart, why, learned, hint, pair, old).also { out[line.n] = it }

    private fun toPlan(line: Line, op: Operation, category: Long?, amount: Money) {
        payments.getOrPut(op.ref) { ArrayList() } += place(line, RowFate.PLAN, amount, category ?: op.categoryId, op)
        taken += op.ref
    }

    /**
     * Новая запись статьи [category]; из бюджета периода она возьмётся сама. Период уже отметили — сказанное в чате сверх
     * отметки, а выписка уточняет её саму.
     */
    private fun enter(line: Line, amount: Money, category: Long) {
        val from = routes.budgetOf(line.day, category)?.takeIf { it.status == OpStatus.PLAN || !line.isManual || isFilled(it) }
        place(line, RowFate.NEW, amount, category, budget = from?.let(::mine))
    }

    /** Та же операция из своего списка: ядро считает её на другой срок вперёд. */
    private fun mine(op: Operation): Operation = byRef[op.ref] ?: op

    // --- 1. Повторы в присланном и уже решённое по прежним выпискам ---

    /**
     * Месяц и неделя из него, один счёт под двумя названиями: общие строки считаем один раз. Части одной длинной
     * выписки граничат одним днём — одинаковые билеты в нём не повтор, а две поездки.
     */
    private fun repeated() {
        val starts = draft.parts.runningFold(0) { sum, part -> sum + part.rows.size }
        val parts = draft.parts.indices.filter { accountKey(draft.parts[it].account) != MANUAL }.map { lines.subList(starts[it], starts[it + 1]) }
        val flat = parts.flatMapIndexed { part, rows -> rows.map { part to it } }
        val pairs = repeatedLines(parts.map { statement("", it) }).map { (again, first) -> flat[again] to flat[first] }
        for (rows in pairs.groupBy { (again, first) -> again.first to first.first }.values) {
            val (later, earlier) = rows.first().let { (again, first) -> again.second to first.second }
            if (accountKey(later.account) == accountKey(earlier.account) && rows.distinctBy { (again) -> again.second.day }.size < 2) continue
            for ((again, first) in rows) if (again.second.n !in out) place(again.second, RowFate.REPEAT, pair = first.second.n, why = "есть и в строке ${first.second.n}")
        }
    }

    private fun statement(name: String, rows: List<Line>) =
        Statement(name, rows.map { StatementLine(it.day, it.row.amount, it.row.text) }, Money.ZERO, Money.ZERO, checked = false)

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
                .minByOrNull { abs(it.day.epochDay - line.day.epochDay) } ?: continue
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
            accountKey(old.account) == MANUAL -> "уже записано с ваших слов"
            else -> "уже внесено из выписки"
        }
        matched[line.n] = old
        old.target?.let { taken += it }
        place(line, RowFate.KNOWN, category = old.category, operation = op, why = why, old = true)
    }

    // --- 2. Ответы человека ---

    private fun answered() {
        if (draft.answers.isEmpty()) return
        val (flat, review) = reviewed(lines.filter { it.n !in out })
        // Спрашивали о покупке уже без возврата — и ответ о ней же, а не о полной сумме.
        val refunds = review.items.filter { it.group == ImportGroup.MERGED && it.pair != null }.groupBy({ flat[it.pair!!].n }, { flat[it.id] })
        // Операцию, которую строка без ответа нашла сама, ответ о другой строке не займёт.
        val found = review.items.filter { flat[it.id].n !in draft.answers }.mapNotNullTo(HashSet()) { it.operation?.ref }
        for (line in lines) {
            val answer = draft.answers[line.n] ?: continue
            if (out[line.n]?.fate == RowFate.EARLY) continue
            if (out[line.n]?.fate == RowFate.REPEAT && !answer.another) continue
            out[line.n]?.takeIf { it.old && it.operation != null }?.let {
                refuse("Строка ${line.n} уже внесена (${it.operation!!.ref}). Исправить можно саму операцию: update_operations")
            }
            val back = refunds[line.n].orEmpty().filter { it.n !in draft.answers }
            val amount = line.row.amount.abs() - Money(back.sumOf { it.row.kopecks })
            if (answer.skip) {
                place(line, RowFate.SKIP, why = "решили не учитывать")
                back.forEach { place(it, RowFate.SKIP, why = "возврат по строке ${line.n}, которую не учитываем", pair = line.n) }
                continue
            }
            back.forEach { place(it, RowFate.REFUND, why = "возврат по строке ${line.n}", pair = line.n) }
            when {
                amount == Money.ZERO -> place(line, RowFate.REFUND, amount, why = RETURNED)
                answer.operation != null -> {
                    val op = byRef[answer.operation] ?: refuse("Строка ${line.n}: операции ${answer.operation} нет рядом с этими днями")
                    decided(line, op, answer.category, amount)
                }
                answer.forgot -> {
                    if (!line.row.isExpense) refuse("Строка ${line.n} — поступление: назовите статью или не учитывайте (skip)")
                    place(line, RowFate.NEW, amount)
                }
                else -> {
                    val category = answer.category ?: history(line) ?: line.row.guess ?: refuse("Строка ${line.n}: нужна статья")
                    if (category !in active) refuse("Строка ${line.n}: такой статьи нет")
                    if (line.row.isExpense && budget.kindOf(category) == SectionKind.INCOME) refuse("Строка ${line.n} — расход, а статья — доход")
                    when {
                        budget.kindOf(category) != line.kind -> giveBack(line, amount, category)
                        answer.unplanned -> place(line, RowFate.NEW, amount, category, apart = routes.budgetOf(line.day, category) != null)
                        answer.another -> enter(line, amount, category)
                        else -> route(line, amount, category) { it.ref !in taken && it.ref !in found }
                    }
                }
            }
        }
    }

    /** Человек назвал саму операцию. У платежа сумма — из выписки, даже если отметили другой; у бюджета это покупка из него. */
    private fun decided(line: Line, op: Operation, category: Long?, amount: Money) {
        val back = op.kind == SectionKind.EXPENSE && !line.row.isExpense
        if (op.kind != line.kind && !back) refuse("Строка ${line.n} — расход, а ${op.ref} — поступление")
        val of = category ?: op.categoryId!!
        when {
            !routes.isBudget(op) -> toPlan(line, op, category, if (back) -amount else amount)
            back -> giveBack(line, amount, of, op)
            routes.isCounted(op) -> place(line, RowFate.KNOWN, amount, of, op, why = BY_HAND)
            else -> enter(line, amount, of)
        }
    }

    /** Статью назвал человек: платёж той же статьи рядом, бюджет периода или новая трата. */
    private fun route(line: Line, amount: Money, category: Long, free: (Operation) -> Boolean) {
        // Неделю уже отметили, а теперь говорят о покупке: входит она в отметку или сверх неё, знает только человек.
        val marked = if (!line.isManual) null else routes.budgetOf(line.day, category)?.takeIf { it.status == OpStatus.FACT && it.amount > Money.ZERO && !isFilled(it) }
        if (marked != null) {
            place(line, RowFate.KNOWN, amount, category, mine(marked), why = BY_HAND)
            return
        }
        when (val route = routes.route(line.day, amount, category, free)) {
            is Route.Enter -> enter(line, amount, category)
            is Route.Payment -> toPlan(line, mine(route.operation), category, amount)
            is Route.Similar -> {
                place(line, RowFate.ASK, amount, category, why = QUESTIONS.getValue(ImportQuestion.SAME), hint = mine(route.operation))
                taken += route.operation.ref
            }
            is Route.Counted -> place(line, RowFate.KNOWN, amount, category, mine(route.operation), why = BY_HAND)
        }
    }

    private fun history(line: Line): Long? = learned[Reconcile.merchantKey(line.row.text)]?.takeIf { it in active }

    // --- 3. Остальное: сверка ядра ---

    /** Сверка по строкам [waiting]: номер строки в её ответе — место в первом списке. */
    private fun reviewed(waiting: List<Line>): Pair<List<Line>, ImportReview> {
        val sheets = waiting.groupBy { accountKey(it.account) }
        val statements = sheets.map { (key, rows) -> statement(key, rows) }
        val flat = sheets.values.flatten()
        val known = StatementMemory(category = { history(flat[it]) }, guess = { flat[it].row.guess }, isTaken = { it.ref in taken }, isFilled = ::isFilled)
        // Повторы уже отложены: одинаковые строки, которые остались, — разные операции.
        return flat to Reconcile.review(budget, statements, today, notCounted, days, known, repeats = emptyMap())
    }

    private fun reconciled() {
        val (flat, review) = reviewed(lines.filter { it.n !in out })
        for (item in review.items) {
            val line = flat[item.id]
            val op = item.operation?.let(::mine)
            when (item.group) {
                ImportGroup.OWN -> own(line, item)
                ImportGroup.QUESTION -> question(line, item)
                ImportGroup.PLAN -> toPlan(line, op!!, item.categoryId, item.amount)
                ImportGroup.RECORDED ->
                    place(line, RowFate.KNOWN, category = op!!.categoryId, operation = op, why = if (op.envelope == null) "уже записано в приложении" else BY_HAND)
                ImportGroup.MERGED -> {
                    val pair = item.pair?.let { flat[it].n }
                    place(line, RowFate.REFUND, item.amount, why = if (pair == null) RETURNED else "возврат по строке $pair", pair = pair)
                }
                ImportGroup.REPEATED -> error("Повторы откладывает repeated()")
                ImportGroup.NEW ->
                    if (item.categoryId == null) place(line, RowFate.ASK, item.amount, why = QUESTIONS.getValue(ImportQuestion.PLACE))
                    else place(
                        line, RowFate.NEW, item.amount, item.categoryId, budget = item.budget?.let(::mine),
                        learned = item.categoryId == history(line), hint = item.hint?.let(::mine),
                    )
            }
        }
    }

    private fun own(line: Line, item: ImportItem) {
        val text = line.row.text
        val decision = decisions[item.key]?.takeIf { item.pair == null && item.key in notCounted && !Reconcile.isOwnTransfer(text) }
        when {
            // Не учли деньги, которые человек вернул, — это не значит, что и перевод ему не трата.
            decision != null && decision.kopecks > 0 == line.row.isExpense -> question(line, item.copy(question = if (line.row.isExpense) ImportQuestion.PERSON else ImportQuestion.INCOME))
            // Помощник видит в строке покупку, а такая же сумма в тот же день пришла на другую карту: совпадение или перевод?
            item.pair != null && line.row.isExpense && line.row.guess != null && !Reconcile.isTransfer(text) ->
                place(line, RowFate.ASK, category = line.row.guess, why = "Столько же в тот же день пришло на другую вашу карту. Это перевод между своими (skip) или трата (category)?")
            else -> place(line, RowFate.OWN, why = if (decision != null) "не учитываем, как в прошлый раз" else "между своими счетами")
        }
    }

    private fun question(line: Line, item: ImportItem) {
        val hint = (item.operation ?: item.hint)?.let(::mine)
        // Пришли деньги, а статья — расходы: вернули за покупку. В знакомом месте найдём её сами, в остальных спросим.
        val back = (history(line) ?: line.row.guess)?.takeIf { item.question == ImportQuestion.INCOME && it in active && budget.kindOf(it) == SectionKind.EXPENSE }
        when {
            back == null -> place(line, RowFate.ASK, item.amount, item.categoryId, why = QUESTIONS.getValue(item.question!!), learned = item.categoryId != null && item.categoryId == history(line), hint = hint)
            history(line) != null && !Reconcile.isTransfer(line.row.text) -> giveBack(line, item.amount, back)
            else -> place(line, RowFate.ASK, item.amount, back, why = "Поступление: это вернули деньги за покупку (category или operation) или что-то другое?", hint = hint)
        }
    }

    // --- 4. Возвраты за покупки: из этой же выписки под другим названием или внесённые раньше ---

    private fun giveBack(line: Line, amount: Money, category: Long, from: Operation? = null) {
        place(line, RowFate.ASK, amount, category, why = "Похоже на возврат. За какую покупку? (operation — её id; или skip)")
        returns += Return(line, amount, category, from)
    }

    private class Purchase(val day: LocalDate, val text: String, val budget: Operation?, val row: SortedRow? = null, val op: Operation? = null)

    /**
     * Приложение хранит суммы без знака, поэтому возврат уменьшает саму покупку: в том же месте, иначе — из того же
     * бюджета, иначе — последнюю этой статьи. Не нашлась — о какой речь, скажет человек.
     */
    private fun returned() {
        for (r in returns) {
            fun fits(category: Long?, day: LocalDate, amount: Money) =
                category != null && routes.isRelated(r.category, category) && day in r.line.day.plusDays(-RETURN_DAYS)..r.line.day && amount >= r.amount
            val here = out.values.filter { it.fate == RowFate.NEW && it.row.isExpense && fits(it.category, it.row.day, it.amount) }
                .map { Purchase(it.row.day, it.row.text, it.budget, row = it) }
            val before = operations.filter { it.status == OpStatus.FACT && it.kind == SectionKind.EXPENSE && !routes.isBudget(it) && it.ref !in payments && fits(it.categoryId, it.date, it.amount) }
                .map { Purchase(it.date, it.note.substringAfterLast(Reconcile.NOTE_PREFIX), routes.budgetOf(it.date, it.categoryId!!), op = it) }
            val budget = r.from ?: routes.budgetOf(r.line.day, r.category)
            val best = (here + before)
                .filter { r.from == null || it.budget?.ref == r.from.ref }
                .maxWithOrNull(compareBy({ it.text.isNotBlank() && sameText(it.text, r.line.row.text) }, { budget != null && it.budget?.ref == budget.ref }, { it.day }, { it.row != null })) ?: continue
            val purchase = best.row
            if (purchase == null) {
                toPlan(r.line, best.op!!, r.category, -r.amount)
                continue
            }
            val left = purchase.amount - r.amount
            out[purchase.n] = if (left > Money.ZERO) purchase.copy(amount = left) else purchase.copy(fate = RowFate.REFUND, amount = left, budget = null, why = RETURNED)
            place(r.line, RowFate.REFUND, r.amount, r.category, why = "возврат по строке ${purchase.n}", pair = purchase.n)
        }
    }

    // --- 5. Платежи, бюджеты и чего не нашлось ---

    private fun plans(): List<FilledPlan> = payments.map { (ref, rows) ->
        val op = byRef.getValue(ref)
        // Прибавляем к сумме из прежних выписок (платили частями), а возврат вычитаем из любой.
        val before = if (op.status == OpStatus.FACT && (rows.all { it.amount.isNegative } || memory.any { it.target == ref && accountKey(it.account) != MANUAL })) op.amount else Money.ZERO
        val total = before + Money(rows.sumOf { it.amount.kopecks })
        if (total < Money.ZERO) refuse("Возвраты больше самих трат: строки ${rows.joinToString { it.n.toString() }}. Возврат за прошлую покупку отнесите к ней (operation) или не учитывайте")
        FilledPlan(op, rows, total, before)
    }.sortedBy { it.operation.date }

    private fun budgets(rows: List<SortedRow>): List<UsedBudget> {
        val purchases = rows.filter { it.fate == RowFate.NEW && !it.apart && it.budget != null }.groupBy { it.budget!! }
        val entered = purchases.mapValues { (_, list) -> list.sumOfMoney { it.amount } }
        val open = rows.filter { it.fate == RowFate.ASK && it.row.isExpense }.map { it.row.day }
        val used = routes.budgets(entered, open).map { use ->
            UsedBudget(
                use.operation, purchases[use.operation].orEmpty(), use.entered,
                closes = !(keepRest ?: !use.covered),
                gap = !routes.covers(use.operation) && routes.ends(use.operation),
            )
        }
        // Срок уже закрыли («остальное не потратили»), а нашлись ещё покупки: выписку второй карты прислали позже.
        val closed = entered.filterKeys { it.isClosed }.map { (op, sum) -> UsedBudget(op, purchases.getValue(op), sum, closes = true) }
        return (used + closed + filled(entered, purchases, open)).sortedWith(compareBy({ it.operation.envelope!!.from }, { it.operation.sourceId }))
    }

    private val Operation.isClosed: Boolean get() = status == OpStatus.FACT && envelope != null && amount == Money.ZERO

    /** Бюджеты, которые заполнил сервер 0.7.0: его остаток уменьшают новые покупки и убирает конец периода. */
    private fun filled(entered: Map<Operation, Money>, purchases: Map<Operation, List<SortedRow>>, open: List<LocalDate>): List<UsedBudget> {
        val rests = budget.oneOffs.filter { it.isRest }
        return operations.filter { it.envelope != null && isFilled(it) }.mapNotNull { op ->
            val e = op.envelope!!
            val rest = rests.firstOrNull { it.categoryId == op.categoryId && it.date == e.to }
            val sum = entered[op]
            val ended = routes.ends(op) && open.none { it in e.from..e.to }
            if (sum == null && (rest == null || !ended)) null
            else UsedBudget(op, purchases[op].orEmpty(), sum ?: Money.ZERO, closes = !(keepRest ?: !ended), filled = true, rest = rest)
        }
    }

    /** Планы этих дней, которых в выписке нет; бюджет — если его срок кончился, а из него ничего не взяли. */
    private fun missing(plans: List<FilledPlan>, budgets: List<UsedBudget>): List<Operation> {
        val touched = plans.mapTo(HashSet()) { it.operation.ref } + budgets.map { it.operation.ref } + budgets.mapNotNull { b -> b.rest?.let { "o${it.id}" } }
        val end = minOf(to, today)
        return operations.filter { op ->
            val e = op.envelope
            op.status == OpStatus.PLAN && op.ref !in touched && op.date > budget.account.startDate &&
                if (routes.isBudget(op)) e != null && e.spent == Money.ZERO && e.to in from..end else op.date in from..end
        }
    }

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
            // Доплатили или вернули часть — день и заметка прежние; иначе всё по банку.
            if (plan.before > Money.ZERO) add(b.setAmount(op, plan.total))
            else add(with(Reconcile) { b.confirm(op, plan.rows.maxOf { it.row.day }, plan.total, note(plan.rows.last())) })
            plan.rows.forEach { targets[it.n] = op.ref }
        }
        val bought = sorted.of(RowFate.NEW)
        val forgotten = if (bought.none { it.category == null }) null else b.forgottenCategory().also { add(it.change) }.categoryId
        for (row in bought) {
            val id = Ids.next()
            // Трата сверх бюджета записывается со своей суммой «по плану» — как «Отдельно» в приложении.
            val own = row.amount.takeIf { row.apart }
            add(Change(oneOffs = mapOf(id to OneOff(id, row.row.day, row.amount, row.category ?: forgotten!!, OpStatus.FACT, plannedAmount = own, note = note(row)))))
            targets[row.n] = "o$id"
        }
        for (used in sorted.budgets) when {
            used.operation.isClosed -> Unit
            !used.filled -> add(with(Reconcile) { b.settle(BudgetUse(used.operation, used.entered, used.closes), used.closes) })
            used.rest != null -> add(Change(oneOffs = mapOf(used.rest.id to if (used.left > Money.ZERO) used.rest.copy(amount = used.left) else null)))
        }
        for (row in sorted.of(RowFate.REFUND)) targets[row.pair ?: continue]?.let { targets[row.n] = it }
        // Повтор не запоминаем: ту же операцию узнаем по строке, с которой её посчитали.
        val decided = sorted.rows.filter { !it.old && it.fate != RowFate.ASK && it.fate != RowFate.EARLY && it.fate != RowFate.REPEAT }
        val remember = decided.map { RememberedRow(it.account, it.row.day, it.row.kopecks, it.row.text, it.category, targets[it.n] ?: it.operation?.ref) }
        // Строку разобрали заново или запись с ваших слов получила сумму из банка — прежняя память о ней больше не верна.
        val replaced = sorted.plans.filter { it.before == Money.ZERO }.mapTo(HashSet()) { it.operation.ref }
        val forget = decided.mapNotNull { matched[it.n]?.id } + memory.filter { it.target in replaced }.map { it.id } +
            outdated.filter { old -> decided.any { it.row.kopecks == old.kopecks && abs(it.row.day.epochDay - old.day.epochDay) <= SHIFT_DAYS } }.map { it.id }
        return StatementChange(total, remember, forget.distinct(), targets)
    }

    private fun note(row: SortedRow): String = if (accountKey(row.account) == MANUAL) row.row.text else Reconcile.bankNote(row.row.text)

    companion object {
        /** Заметка у плана, сумму которого сервер 0.7.0 сложил из покупок, и у остатка, который он оставил в плане. */
        const val REST_NOTE = "Остаток плана "
        private const val AHEAD_DAYS = 40
        private const val SHIFT_DAYS = 3

        /** Возврат ищет свою покупку за месяц. */
        private const val RETURN_DAYS = 31
        private const val RETURNED = "покупку вернули полностью"
        private const val BY_HAND = "уже учтено: этот срок отметили «прошло» своей суммой, трата в неё входит"
        private val QUESTIONS = mapOf(
            ImportQuestion.PLACE to "Какая это статья?",
            ImportQuestion.CASH to "Наличные: на что потратили?",
            ImportQuestion.PERSON to "Перевод: кому и за что?",
            ImportQuestion.INCOME to "Поступление не по плану: что это?",
            ImportQuestion.PLAN to "Столько же стоит в плане (similar). Это он (operation) или другое (category)?",
            ImportQuestion.SAME to "Похоже, это уже записано (similar). Та же операция (operation) или другая (another)?",
        )

        /** Непотраченный остаток бюджета периода, который оставил в плане сервер 0.7.0. */
        val OneOff.isRest: Boolean get() = status == OpStatus.PLAN && plannedAmount == null && note.startsWith(REST_NOTE)

        /** Название счёта без пробелов и знаков: «Синий банк *1234» и «синий банк ·1234» — один счёт. */
        fun accountKey(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }
    }
}
