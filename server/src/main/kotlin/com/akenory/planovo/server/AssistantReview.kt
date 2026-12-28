package com.akenory.planovo.server

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.bottom
import com.akenory.planovo.core.calc.onCards
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.FORGOTTEN
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.abs

/**
 * Выписка в чате: помощник читает файл и присылает строки, сервер раскладывает их по планам ([StatementSorter]),
 * человек отвечает на вопросы и соглашается — тогда всё записывается одним действием. Сказанное словами («купили
 * продуктов на 3 200») проходит тем же путём.
 */
class AssistantReview(private val assistant: Assistant) {
    // --- Разбор ---

    fun review(v: AssistantView, args: Args): JsonObject {
        val id = args.id("review_id")
        val old = id?.let { assistant.review(v, it) ?: refuse("Разбора $it нет. Начните новый: без review_id") }
        if (old?.saved == true) refuse("Разбор $id уже записан. Новую выписку пришлите без review_id")
        val index = CategoryIndex(v.budget)
        val notes = ArrayList<String>()
        val before = old?.draft ?: StatementDraft(emptyList())
        val part = part(v, args, index, notes)
        val parts = when {
            part == null -> before.parts
            // Ответ потерялся, и та же часть пришла ещё раз.
            before.parts.any { it.account == part.account && it.rows == part.rows } -> before.parts.also { notes += "Эта часть уже была в разборе: второй раз не добавлена." }
            else -> before.parts + part
        }
        if (parts.isEmpty()) refuse("Пришлите строки выписки: account, from, to, rows")
        if (parts.sumOf { it.rows.size } > MAX_ROWS) refuse("В одном разборе не больше $MAX_ROWS строк: запишите этот и начните новый")
        val draft = answers(before.copy(parts = parts), args, index)
        val sorter = StatementSorter(v.budget, v.today, draft, assistant.rows(v))
        val sorted = sorter.sort()
        val saved = assistant.saveReview(v, old?.id, draft, sorted.print)
        return report(v, saved, draft, sorter, sorted, notes)
    }

    /** Присланные строки одного счёта; null — в этот раз строк нет, только ответы. */
    private fun part(v: AssistantView, args: Args, index: CategoryIndex, notes: MutableList<String>): StatementPart? {
        val items = args.objects("rows", ROWS_AT_ONCE)
        if (items.isEmpty()) return null
        val unknown = LinkedHashMap<String, MutableList<Int>>()
        val rows = items.mapIndexed { i, item ->
            val day = item.needDate("date")
            if (day > v.today) item.fail("день ещё не наступил: сегодня ${v.today}")
            val amount = item.needMoney("amount")
            if (amount == Money.ZERO) item.fail("сумма — ноль")
            val kind = if (amount.isNegative) SectionKind.EXPENSE else SectionKind.INCOME
            val guess = item.text("category")?.let { name ->
                index.find(name, kind).ifEmpty { index.find(name) }.singleOrNull()?.id.also { if (it == null) unknown.getOrPut(name) { ArrayList() } += i + 1 }
            }
            StatementRow(day, amount.kopecks, item.need("text", 1_000).replace(Regex("\\s+"), " ").take(TEXT_LIMIT), guess)
        }
        for ((name, n) in unknown.entries.take(10)) notes += "Статьи «$name» нет или их несколько (присланные строки ${n.joinToString()}): возьмите из get_categories и пришлите в changes."
        val from = args.needDate("from")
        val to = args.needDate("to")
        if (from > to) args.fail("«from» позже «to»")
        return StatementPart(
            account = args.need("account", 100),
            from = minOf(from, rows.minOf { it.day }),
            // «По 31.12», а сегодня 28-е: последних дней в выписке ещё нет.
            to = maxOf(minOf(to, v.today), rows.maxOf { it.day }),
            rows = rows,
            income = args.money("income_total")?.abs()?.kopecks,
            expense = args.money("expense_total")?.abs()?.kopecks,
        )
    }

    /** Добавить ответы человека; только номер строки, без решения, — убрать прежний ответ. */
    private fun answers(draft: StatementDraft, args: Args, index: CategoryIndex): StatementDraft {
        val answers = LinkedHashMap(draft.answers)
        val rows = draft.rows
        for (item in args.objects("changes", MAX_ROWS)) {
            val n = item.int("row") ?: item.fail("не хватает «row»")
            val row = rows.getOrNull(n - 1) ?: item.fail("строки $n нет: в разборе их ${rows.size}")
            val category = item.text("category")?.let { index.one(it, if (row.isExpense) SectionKind.EXPENSE else SectionKind.INCOME) }
            val answer = RowAnswer(category, item.text("operation"), item.flag("unplanned"), item.flag("skip"), item.flag("another"), item.flag("forgot"))
            if (answer.skip && answer != RowAnswer(skip = true)) item.fail("skip — без других решений")
            if (answer.forgot && answer != RowAnswer(forgot = true)) item.fail("forgot — без других решений")
            if (answer.operation != null && (answer.unplanned || answer.another)) item.fail("либо operation, либо unplanned и another")
            if (answer == RowAnswer()) answers -= n else answers[n] = answer
        }
        return draft.copy(answers = answers)
    }

    // --- Запись ---

    fun save(v: AssistantView, args: Args): Outcome {
        val id = args.id("review_id") ?: args.fail("не хватает «review_id»")
        val old = assistant.review(v, id) ?: refuse("Разбора $id нет: он хранится неделю. Пришлите выписку ещё раз")
        if (old.saved) refuse("Разбор $id уже записан. Отменить запись — undo, новая выписка — review_statement без review_id")
        val rows = assistant.rows(v)
        val changed = StatementSorter(v.budget, v.today, old.draft, rows).sort().print != old.shown
        val draft = answers(old.draft, args, CategoryIndex(v.budget))
        val sorter = StatementSorter(v.budget, v.today, draft, rows, keepRest = args.flagOrNull("keep_rest"))
        val sorted = sorter.sort()
        val stop = when {
            changed -> "Не записано: после разбора бюджет изменился, и строки легли иначе. Покажите человеку новый разбор и запишите после согласия."
            sorted.of(RowFate.ASK).isNotEmpty() && !args.flag("leave_unclear") ->
                "Не записано: остались вопросы. Спросите человека и пришлите ответы в changes; записать без этих строк — leave_unclear."
            else -> null
        }
        if (stop != null) {
            val shown = StatementSorter(v.budget, v.today, draft, rows)
            val again = shown.sort()
            assistant.saveReview(v, id, draft, again.print)
            return Outcome.Answer(
                buildJsonObject {
                    put("saved", false)
                    put("why", stop)
                    report(v, id, draft, shown, again, emptyList()).forEach { (k, value) -> put(k, value) }
                },
            )
        }
        val change = sorter.change(sorted)
        return Outcome.Edit(title(draft), change.change, summary(v, sorted), change, id)
    }

    private fun title(draft: StatementDraft): String {
        val accounts = draft.parts.distinctBy { StatementSorter.accountKey(it.account) }.joinToString { it.account }
        val days = "${Words.short(draft.parts.minOf { it.from })}–${Words.short(draft.parts.maxOf { it.to })}"
        val n = draft.rows.size
        return "Выписка $accounts, $days: $n ${Words.plural(n, "строка", "строки", "строк")}"
    }

    // --- Ответы ---

    /** Разбор для помощника: что куда ляжет и о чём спросить. */
    private fun report(v: AssistantView, id: Long, draft: StatementDraft, sorter: StatementSorter, sorted: SortedStatement, notes: List<String>) = buildJsonObject {
        val index = CategoryIndex(v.budget)
        put("review_id", id.toString())
        if (notes.isNotEmpty()) putJsonArray("notes") { notes.forEach { add(it) } }
        putJsonArray("statements") {
            for (parts in draft.parts.groupBy { StatementSorter.accountKey(it.account) }.values) addJsonObject { totals(parts) }
        }
        putJsonArray("planned") { sorted.plans.forEach { plan -> addJsonObject { filled(plan, index); putJsonArray("rows") { plan.rows.forEach { add(line(it)) } } } } }
        putJsonArray("budgets") { sorted.budgets.forEach { used -> addJsonObject { used(used, index); putJsonArray("rows") { used.rows.forEach { add(line(it)) } } } } }
        putJsonArray("unplanned") {
            for ((category, rows) in sorted.unplanned.groupBy { it.category }.entries.sortedByDescending { (_, rows) -> rows.sumOf { it.amount.kopecks } }) addJsonObject {
                put("category", index.name(category))
                put("type", kindName(category?.let(v.budget::kindOf) ?: SectionKind.EXPENSE))
                put("total", rub(rows.sumOfMoney { it.amount }))
                putJsonArray("rows") { rows.forEach { add(line(it)) } }
            }
        }
        putJsonArray("questions") {
            for (row in sorted.of(RowFate.ASK)) addJsonObject {
                put("row", row.n)
                put("date", row.row.day.toString())
                put("amount", rub(row.row.amount))
                put("text", row.row.text)
                put("question", row.why)
                row.category?.let { put("guess", index.path(it)) }
                row.hint?.let { op -> putJsonObject("similar") { brief(this, op, index) } }
            }
        }
        // Дальше — то, что в бюджет не попадёт: коротко, чтобы человек мог поправить.
        putJsonArray("already_in_budget") {
            for ((why, rows) in sorted.of(RowFate.KNOWN).groupBy { it.why }) addJsonObject {
                put("why", why)
                put("count", rows.size)
                putJsonArray("rows") { rows.forEach { add(it.n) } }
            }
        }
        putJsonArray("not_counted") {
            for (row in sorted.rows.filter { it.fate in ASIDE }) add("${line(row)} — ${row.why}")
        }
        sorted.of(RowFate.REPEAT).takeIf { it.isNotEmpty() }?.let { rows ->
            putJsonObject("repeated") {
                put("why", "Те же операции есть и в другой присланной выписке: считаем один раз. Это разные покупки — another и category")
                putJsonArray("rows") { rows.forEach { add("${it.n} = ${it.pair}") } }
            }
        }
        missing(sorted, index)
        effect(v.forecast, Forecast(v.budget.apply(sorter.change(sorted).change), v.today))
        put(
            "next",
            "Ничего ещё не записано. Покажите человеку: платежи по плану → по факту, бюджеты (сколько ушло из скольких), новое по статьям, вопросы. " +
                "Вопросы об одном месте задайте одним. Ответы и поправки — changes, не помнит — forgot. Согласен — save_statement.",
        )
    }

    private fun JsonObjectBuilder.totals(parts: List<StatementPart>) {
        val rows = parts.flatMap { it.rows }
        val income = rows.filter { !it.isExpense }.sumOf { it.kopecks }
        val expense = -rows.filter { it.isExpense }.sumOf { it.kopecks }
        put("account", parts[0].account)
        put("from", parts.minOf { it.from }.toString())
        put("to", parts.maxOf { it.to }.toString())
        put("rows", rows.size)
        put("income", rub(Money(income)))
        put("expense", rub(Money(expense)))
        val wrong = listOfNotNull(
            parts.mapNotNull { it.income }.lastOrNull()?.let { it - income }?.takeIf { it != 0L }?.let { "поступлений ${gap(it)}" },
            parts.mapNotNull { it.expense }.lastOrNull()?.let { it - expense }?.takeIf { it != 0L }?.let { "расходов ${gap(it)}" },
        )
        if (wrong.isNotEmpty()) {
            put("check", "Не сходится с итогами выписки: ${wrong.joinToString()}. Если прислали ещё не все строки — пришлите остальные; если все — перечитайте файл, запись будет неверной.")
        } else if (parts.any { it.income != null || it.expense != null }) {
            put("check", "Сходится с итогами выписки")
        }
    }

    private fun gap(difference: Long) = (if (difference > 0) "не хватает на " else "лишние ") + plain(Money(abs(difference)))

    /** Что записалось: суммы по планам и статьям, без строк. */
    private fun summary(v: AssistantView, sorted: SortedStatement) = buildJsonObject {
        val index = CategoryIndex(v.budget)
        put("saved", true)
        putJsonArray("planned") { sorted.plans.forEach { plan -> addJsonObject { filled(plan, index) } } }
        putJsonArray("budgets") { sorted.budgets.forEach { used -> addJsonObject { used(used, index) } } }
        putJsonObject("unplanned") {
            sorted.unplanned.groupBy { index.name(it.category) }.forEach { (name, rows) -> put(name, rub(rows.sumOfMoney { it.amount })) }
        }
        sorted.of(RowFate.ASK).takeIf { it.isNotEmpty() }?.let { rows ->
            putJsonArray("left_unclear") { rows.forEach { add("${line(it)} — ${it.why}") } }
        }
        missing(sorted, index)
    }

    /** Планы этих дней, которых в выписке нет: сами они не отметятся — решает человек. */
    private fun JsonObjectBuilder.missing(sorted: SortedStatement, index: CategoryIndex) {
        if (sorted.missing.isEmpty()) return
        putJsonObject("planned_but_not_found") {
            put(
                "about",
                "По плану должны были пройти, но в выписке их нет. Спросите, были ли они (наличные, другая карта): были — update_operations status done, не было — skipped. " +
                    "Бюджет периода (days): сколько ушло всего — done и amount, не тратили — skipped.",
            )
            putJsonArray("operations") { sorted.missing.take(LIST_LIMIT).forEach { op -> addJsonObject { brief(this, op, index) } } }
            if (sorted.missing.size > LIST_LIMIT) put("more", sorted.missing.size - LIST_LIMIT)
        }
    }

    private fun JsonObjectBuilder.filled(plan: FilledPlan, index: CategoryIndex) {
        val op = plan.operation
        named(op, index)
        put("date", op.date.toString())
        put("planned", rub(plan.planned))
        put("actual", rub(plan.total))
        if (plan.before != Money.ZERO) put("entered_before", rub(plan.before))
    }

    /** Бюджет периода: сколько ушло из скольких и сколько ещё ждёт в плане. */
    private fun JsonObjectBuilder.used(used: UsedBudget, index: CategoryIndex) {
        val e = used.operation.envelope!!
        named(used.operation, index)
        put("days", "${e.from}..${e.to}")
        put("planned", rub(used.planned))
        put("spent", rub(used.spent))
        if (used.left > Money.ZERO) {
            put("left_in_plan", rub(used.left))
            put("left_until", e.to.toString())
        }
        if (used.gap) put("attention", "Первых дней этого срока в выписках нет: сумма может быть неполной")
    }

    private fun JsonObjectBuilder.named(op: Operation, index: CategoryIndex) {
        put("operation", op.ref)
        put("category", index.path(op.categoryId!!))
        if (op.title.isNotBlank()) put("title", op.title)
    }

    /** Название статьи; null — про эту трату не вспомнили. */
    private fun CategoryIndex.name(category: Long?): String = category?.let(::path) ?: FORGOTTEN

    private fun line(row: SortedRow): String = buildString {
        append(row.n).append(". ").append(row.row.day).append(' ').append(Reconcile.merchant(row.row.text).ifBlank { row.row.text }).append(' ').append(plain(row.amount))
        if (row.apart) append(" (сверх бюджета)")
        if (row.learned && row.fate == RowFate.NEW) append(" (статья как в прошлый раз)")
        row.hint?.takeIf { row.fate != RowFate.ASK }?.let { append(" (та же сумма у плана ").append(it.ref).append(')') }
    }

    // --- Сказанное в чате ---

    private class Item(val day: LocalDate, val amount: Money, val category: Long, val note: String, val kind: SectionKind)

    /**
     * «Купили продуктов на 3 200»: прошедшее — тем же путём, что и строка выписки, поэтому попадает в свой план или
     * бюджет, а позже не задвоится самой выпиской; будущее — новый план.
     */
    fun add(v: AssistantView, args: Args): Outcome {
        val index = CategoryIndex(v.budget)
        val another = args.flag("another")
        val items = args.objects("items", ITEMS_AT_ONCE).map {
            val category = index.one(it.need("category"))
            Item(it.date("date") ?: v.today, it.needAmount(), category, it.text("note", TEXT_LIMIT).orEmpty(), v.budget.kindOf(category))
        }
        if (items.isEmpty()) refuse("Нечего добавлять: пришлите items")
        val (done, planned) = items.partition { it.day <= v.today }
        if (done.any { it.day <= v.budget.account.startDate }) refuse("Учёт начат ${v.budget.account.startDate}: более ранние траты уже в сумме на старте")
        val rows = assistant.rows(v)
        if (!another) done.firstNotNullOfOrNull { twin(it, rows) }?.let { (item, row) ->
            return question("${plain(item.amount)} — ${index.path(item.category)} за ${row.day} уже записано (${row.text.ifBlank { "из чата" }}). Это та же операция или другая?")
        }
        var change = Change()
        var statement: StatementChange? = null
        val report = ArrayList<JsonObject>()
        if (done.isNotEmpty()) {
            val lines = done.map { StatementRow(it.day, if (it.kind == SectionKind.INCOME) it.amount.kopecks else -it.amount.kopecks, it.note) }
            val part = StatementPart(MANUAL, done.minOf { it.day }, done.maxOf { it.day }, lines)
            fun sorter(others: Set<Int>) = StatementSorter(
                v.budget, v.today, StatementDraft(listOf(part), done.withIndex().associate { (i, item) -> i + 1 to RowAnswer(item.category, another = i + 1 in others) }), rows,
            )
            var sorter = sorter(emptySet())
            var sorted = sorter.sort()
            val unclear = sorted.rows.filter { it.fate == RowFate.ASK || it.fate == RowFate.KNOWN }
            if (unclear.isNotEmpty()) {
                if (!another) return question(unclear.joinToString(" ") { doubt(it, index) })
                sorter = sorter(unclear.mapTo(HashSet()) { it.n })
                sorted = sorter.sort()
            }
            statement = sorter.change(sorted)
            change = statement.change
            sorted.plans.forEach { plan -> report += buildJsonObject { put("went_to", "plan"); filled(plan, index) } }
            val budgets = sorted.budgets.flatMap { used -> used.rows.map { it.n to used } }.toMap()
            for (row in sorted.of(RowFate.NEW)) {
                val used = budgets[row.n]
                report += buildJsonObject {
                    put("went_to", if (used == null) "new" else "budget")
                    put("operation", statement.targets[row.n])
                    put("category", index.name(row.category))
                    put("date", row.row.day.toString())
                    put("amount", rub(row.amount))
                    used?.let { putJsonObject("budget") { used(it, index) } }
                }
            }
        }
        for (item in planned) {
            val one = v.budget.addOneOff(item.day, item.amount, item.category, item.note, v.today)
            change += one
            report += buildJsonObject {
                put("went_to", "future_plan")
                put("operation", "o${one.oneOffs.keys.single()}")
                put("category", index.path(item.category))
                put("date", item.day.toString())
                put("amount", rub(item.amount))
            }
        }
        val first = items.first()
        val title = if (items.size == 1) "Добавлено: ${index.path(first.category)} ${plain(first.amount)} ₽, ${Words.short(first.day)}" else "Добавлено: ${Words.operations(items.size)}"
        return Outcome.Edit(title, change, buildJsonObject { putJsonArray("items") { report.forEach { add(it) } } }, statement)
    }

    /** Та же сумма и статья в тот же день или рядом уже пришла из выписки или из чата. */
    private fun twin(item: Item, rows: List<RememberedRow>): Pair<Item, RememberedRow>? = rows.firstOrNull {
        it.target != null && abs(it.kopecks) == item.amount.kopecks && it.category == item.category && abs(it.day.epochDay - item.day.epochDay) <= 1
    }?.let { item to it }

    /** Что смущает: похожая запись уже есть или эти дни уже отметили одной суммой. */
    private fun doubt(row: SortedRow, index: CategoryIndex): String {
        val hint = row.hint
        if (hint != null) return "${line(row)} — похоже, это уже записано: ${hint.ref}, ${hint.date}, ${plain(hint.amount)}. Это та же операция или другая?"
        val marked = row.operation!!
        return "${line(row)} — ${index.path(marked.categoryId!!)} за эти дни уже отметили: ${plain(marked.amount)} (${marked.ref}). Эта трата в неё входит или была сверх?"
    }

    private fun question(text: String) = Outcome.Answer(
        buildJsonObject {
            put("saved", false)
            put("question", "$text Спросите человека. Другая или сверх — повторите с another: true; та же или входит — записывать нечего.")
        },
    )

    companion object {
        private const val ROWS_AT_ONCE = 500
        private const val MAX_ROWS = 2_000
        private const val ITEMS_AT_ONCE = 100
        private const val TEXT_LIMIT = 200
        private const val LIST_LIMIT = 60
        private val ASIDE = setOf(RowFate.OWN, RowFate.REFUND, RowFate.EARLY, RowFate.SKIP)
    }
}

/**
 * Операция одной строкой ответа: номер, день, сумма, статья. У бюджета периода без отметки сумма — остаток: рядом —
 * сколько отводили и сколько уже потратили отдельными покупками.
 */
internal fun brief(out: JsonObjectBuilder, op: Operation, index: CategoryIndex) = with(out) {
    put("operation", op.ref)
    put("date", op.date.toString())
    put("amount", rub(op.amount))
    op.envelope?.let { e ->
        put("days", "${e.from}..${e.to}")
        if (op.status == OpStatus.PLAN) put("budget", rub(e.whole))
        if (e.spent > Money.ZERO) put("spent", rub(e.spent))
    }
    op.categoryId?.let { put("category", index.path(it)) }
    if (op.title.isNotBlank()) put("title", op.title)
    if (op.note.isNotBlank()) put("note", op.note.take(100))
}

/** Прогноз до правки и после: сколько на картах (как «На картах» в приложении) и самый низкий день впереди. */
internal fun JsonObjectBuilder.effect(before: Forecast, now: Forecast) {
    putJsonObject("forecast") {
        before.onCards()?.takeIf { it != now.onCards() }?.let { put("balance_today_before", rub(it)) }
        now.onCards()?.let { put("balance_today", rub(it)) }
        lowest(before)?.takeIf { it != lowest(now) }?.let { put("lowest_before", it) }
        lowest(now)?.let { put("lowest", it) }
    }
}

/** Самый низкий остаток впереди. */
internal fun lowest(forecast: Forecast): JsonObject? = forecast.bottom()?.let {
    buildJsonObject {
        put("date", it.date.toString())
        put("balance", rub(it.balance))
    }
}
