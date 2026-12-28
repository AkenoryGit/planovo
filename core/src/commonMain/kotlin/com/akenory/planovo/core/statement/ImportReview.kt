package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.Words

// Разобранная выписка и ответы человека (этапы 16 и 25): что внесём, что отметим и о чём спросить.

enum class ImportGroup {
    NEW, PLAN, RECORDED, OWN, QUESTION, MERGED,

    /** Та же операция есть и в другой выписке: считаем её один раз, там. */
    REPEATED,
}

/** О чём спрашиваем. */
enum class ImportQuestion {
    /** Место, которого раньше не было: какая это статья? */
    PLACE,

    /** Наличные: на что ушли. Не запоминаем — решение Дмитрия. */
    CASH,

    /** Перевод: кому и за что. */
    PERSON,

    /** Поступление не по плану. */
    INCOME,

    /** Круглая сумма как в плане: это он или просто совпало? */
    PLAN,

    /** Почти такая же трата уже записана рукой: та же или другая? */
    SAME,
}

/**
 * Строка выписки после сверки. [amount] — сумма к внесению без знака (у покупки — за вычетом возврата [refund]);
 * [merchant] — коротко, для экрана; [key] — по нему запоминаем статью и «мой счёт»; [categoryId] — статья, если её
 * уже знаем; [operation] — найденная в ленте (уже записана, по плану или о которой спрашиваем); [pair] — номер
 * встречной строки «между своими», покупки, которую вернули, или той же операции в другой выписке; [budget] — бюджет
 * периода, из которого возьмётся покупка; [hint] — план на ту же сумму, но с другой статьёй.
 */
data class ImportItem(
    val id: Int,
    val statement: Int,
    val line: StatementLine,
    val group: ImportGroup,
    val amount: Money,
    val merchant: String,
    val key: String,
    val question: ImportQuestion? = null,
    val categoryId: Long? = null,
    val operation: Operation? = null,
    val refund: Money = Money.ZERO,
    val pair: Int? = null,
    val budget: Operation? = null,
    val hint: Operation? = null,
) {
    val isExpense: Boolean get() = line.isExpense
    val kind: SectionKind get() = if (isExpense) SectionKind.EXPENSE else SectionKind.INCOME
}

/** Ответ человека по строке. */
sealed interface ImportAnswer {
    /** Внести в статью. [another] — точно не та, что уже записана: больше не спрашивать. */
    data class Spend(val categoryId: Long, val another: Boolean = false) : ImportAnswer

    /** Это она и есть — платёж по плану или запись, о которой спросили; [categoryId] — статья, если её выбирали. */
    data class Same(val categoryId: Long? = null) : ImportAnswer

    /** Не помню, на что: сумма месяца верна, а в отчётах — отдельной строкой. */
    data object Forgot : ImportAnswer

    /** Не учитывать: не трата, мой счёт. */
    data object Skip : ImportAnswer
}

/** Что станет со строкой при этих ответах. */
sealed interface ImportOutcome {
    /** Новая запись; [budget] — бюджет периода, из которого она возьмётся. */
    data class Enter(val categoryId: Long, val budget: Operation? = null) : ImportOutcome

    /** Новая запись в «Не помню, на что». */
    data object Forgotten : ImportOutcome

    /** Запись плана (или сделанная рукой) получит сумму из банка. */
    data class Mark(val operation: Operation) : ImportOutcome

    /** Ничего не записываем: уже есть, между своими, возврат, не трата. [counted] — период отмечен своей суммой, трата уже в ней. */
    data class Aside(val counted: Operation? = null) : ImportOutcome

    /** Нужен ответ; [categoryId] — статья, если её уже выбрали. */
    data class Ask(val question: ImportQuestion, val operation: Operation? = null, val categoryId: Long? = null) : ImportOutcome
}

/** Вопрос на экране: про одно место — один, сколько бы раз там ни платили. [operation] — о какой записи спрашиваем. */
data class ImportCard(val question: ImportQuestion, val items: List<ImportItem>, val operation: Operation? = null, val categoryId: Long? = null) {
    val ids: List<Int> get() = items.map { it.id }
    val total: Money get() = items.sumOfMoney { it.amount }
    val isExpense: Boolean get() = items.first().isExpense
}

/** Место, статья которого известна: [items] — покупки в нём. */
data class ImportPlace(val categoryId: Long, val items: List<ImportItem>) {
    val ids: List<Int> get() = items.map { it.id }
    val total: Money get() = items.sumOfMoney { it.amount }
}

/**
 * Бюджет периода [operation], из которого берутся покупки выписки: [entered] — на сколько; [covered] — весь период в
 * выписке и вопросов по нему не осталось: чего в ней нет, того не тратили.
 */
data class BudgetUse(val operation: Operation, val entered: Money, val covered: Boolean) {
    /** Сколько в нём останется. */
    val left: Money get() = maxOf(Money.ZERO, operation.amount - entered)
}

class ImportReview(val statements: List<Statement>, val items: List<ImportItem>, private val routes: PlanRoutes) {
    fun group(g: ImportGroup): List<ImportItem> = items.filter { it.group == g }
    val newCount: Int get() = items.count { it.group == ImportGroup.NEW }
    val planCount: Int get() = items.count { it.group == ImportGroup.PLAN }
    val recordedCount: Int get() = items.count { it.group == ImportGroup.RECORDED }
    val repeatedCount: Int get() = items.count { it.group == ImportGroup.REPEATED }
    val ownCount: Int get() = items.count { it.group == ImportGroup.OWN }
    val questionCount: Int get() = items.count { it.group == ImportGroup.QUESTION }
    val lineCount: Int get() = statements.sumOf { it.lines.size }
    val allChecked: Boolean get() = statements.all { it.checked }

    /** Что станет с каждой строкой при ответах [answers]. */
    fun outcomes(answers: Map<Int, ImportAnswer>): Map<Int, ImportOutcome> {
        // Операция, которую строка нашла сама, другим строкам не достанется — пока человек не сказал «не она».
        val taken = items.filter { it.group == ImportGroup.RECORDED || answers[it.id] == null || answers[it.id] is ImportAnswer.Same }
            .mapNotNullTo(HashSet()) { it.operation }
        return items.associate { it.id to outcome(it, answers[it.id], taken) }
    }

    private fun outcome(item: ImportItem, answer: ImportAnswer?, taken: MutableSet<Operation>): ImportOutcome {
        if (item.group == ImportGroup.MERGED || item.group == ImportGroup.REPEATED) return ImportOutcome.Aside()
        // Уже записана — например, выписку успел внести другой телефон: прежний ответ второй раз её не внесёт.
        if (item.group == ImportGroup.RECORDED) return unanswered(item)
        return when (answer) {
            null -> unanswered(item)
            ImportAnswer.Skip -> ImportOutcome.Aside()
            ImportAnswer.Forgot -> if (item.isExpense) ImportOutcome.Forgotten else ImportOutcome.Aside()
            is ImportAnswer.Same -> {
                val op = item.operation?.takeIf { answer.categoryId == null }
                    ?: answer.categoryId?.let { (route(item, it, taken) as? Route.Similar)?.operation }
                when {
                    op != null -> ImportOutcome.Mark(op).also { taken += op }
                    // Записи, о которой спрашивали, больше нет: трату не теряем.
                    answer.categoryId != null -> entered(item, answer.categoryId)
                    else -> unanswered(item)
                }
            }
            is ImportAnswer.Spend -> if (answer.another) entered(item, answer.categoryId) else when (val route = route(item, answer.categoryId, taken)) {
                is Route.Enter -> ImportOutcome.Enter(answer.categoryId, route.budget)
                is Route.Payment -> ImportOutcome.Mark(route.operation).also { taken += route.operation }
                is Route.Similar -> ImportOutcome.Ask(ImportQuestion.SAME, route.operation, answer.categoryId).also { taken += route.operation }
                is Route.Counted -> ImportOutcome.Aside(route.operation)
            }
        }
    }

    private fun unanswered(item: ImportItem): ImportOutcome = when (item.group) {
        ImportGroup.PLAN -> ImportOutcome.Mark(item.operation!!)
        ImportGroup.NEW -> item.categoryId?.let { ImportOutcome.Enter(it, item.budget) } ?: ImportOutcome.Ask(ImportQuestion.PLACE)
        ImportGroup.QUESTION -> ImportOutcome.Ask(item.question!!, item.operation, item.categoryId)
        ImportGroup.RECORDED -> ImportOutcome.Aside(item.operation?.takeIf { it.envelope != null })
        ImportGroup.OWN, ImportGroup.MERGED, ImportGroup.REPEATED -> ImportOutcome.Aside()
    }

    private fun entered(item: ImportItem, categoryId: Long) = ImportOutcome.Enter(categoryId, routes.budgetOf(item.line.date, categoryId))

    /** Куда ляжет строка со статьёй [categoryId]; операция, про которую сказали «не она», не подходит. */
    private fun route(item: ImportItem, categoryId: Long, taken: Set<Operation>): Route =
        routes.route(item.line.date, item.amount, categoryId) { it !in taken && it != item.operation }

    /**
     * Вопросы, крупные первыми. Отвеченные остаются на своих местах; ответ может вызвать новый вопрос («похоже, это
     * уже записано») — он появится отдельно.
     */
    fun cards(answers: Map<Int, ImportAnswer>): List<ImportCard> {
        val asked = items.mapNotNull { item -> (unanswered(item) as? ImportOutcome.Ask)?.let { item to it } }
        val first = asked.groupBy { (item, ask) ->
            when (ask.question) {
                ImportQuestion.CASH -> "cash"
                ImportQuestion.PLAN, ImportQuestion.SAME -> "#${item.id}"
                else -> if (item.key.isEmpty()) "#${item.id}" else "${ask.question} ${item.isExpense} ${item.key}"
            }
        }.values.map { list -> list.first().second.let { ImportCard(it.question, list.map { (item) -> item }, it.operation, it.categoryId) } }
        val outcomes = outcomes(answers)
        val next = items.filter { answers[it.id] != null }.mapNotNull { item ->
            (outcomes.getValue(item.id) as? ImportOutcome.Ask)?.let { ImportCard(it.question, listOf(item), it.operation, it.categoryId) }
        }
        return (first + next).sortedWith(compareByDescending<ImportCard> { it.total }.thenBy { it.items.first().id })
    }

    /**
     * Ответы после того, как разбор внесли: внесённое второй раз не вносим, даже если запись потом удалят или исправят.
     * Вопросы без ответа остаются вопросами.
     */
    fun afterSaving(answers: Map<Int, ImportAnswer>): Map<Int, ImportAnswer> =
        answers + outcomes(answers)
            .filterValues { it is ImportOutcome.Enter || it == ImportOutcome.Forgotten || it is ImportOutcome.Mark }
            .mapValues { ImportAnswer.Skip }

    /** Ответ по уведомлению переходит к той же операции в выписке, которую загрузили позже. */
    fun carried(answers: Map<Int, ImportAnswer>): Map<Int, ImportAnswer> {
        val repeated = items.filter { it.group == ImportGroup.REPEATED && it.id in answers }
        return answers - repeated.mapTo(HashSet()) { it.id } +
            repeated.filter { it.pair !in answers }.associate { it.pair!! to answers.getValue(it.id) }
    }

    /** Сколько строк ещё ждут: их внесём или о них спросим. */
    fun waiting(answers: Map<Int, ImportAnswer>): Int = outcomes(answers).values.count { it !is ImportOutcome.Aside }

    /** Вопросы, на которые ещё не ответили. */
    fun unanswered(answers: Map<Int, ImportAnswer>): List<ImportCard> {
        val outcomes = outcomes(answers)
        return cards(answers).filter { card -> card.items.any { (outcomes.getValue(it.id) as? ImportOutcome.Ask)?.question == card.question } }
    }

    /** Места, статью которых знаем: по прошлым выпискам и записям. Крупные первыми. */
    fun places(answers: Map<Int, ImportAnswer>): List<ImportPlace> {
        val outcomes = outcomes(answers)
        return items.filter { it.group == ImportGroup.NEW && it.categoryId != null && answers[it.id] != ImportAnswer.Skip }
            .groupBy { item -> item.key.ifEmpty { "#${item.id}" } to ((outcomes.getValue(item.id) as? ImportOutcome.Enter)?.categoryId ?: item.categoryId!!) }
            .map { (place, list) -> ImportPlace(place.second, list) }
            .sortedWith(compareByDescending<ImportPlace> { it.total }.thenBy { it.items.first().id })
    }

    /** Бюджеты периодов, из которых берутся покупки, — и законченные раньше, если выписка закрывает их последние дни. */
    fun budgets(answers: Map<Int, ImportAnswer>): List<BudgetUse> {
        val outcomes = outcomes(answers)
        val entered = items.mapNotNull { item -> (outcomes[item.id] as? ImportOutcome.Enter)?.budget?.let { it to item.amount } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, list) -> list.sumOfMoney { it } }
        return routes.budgets(entered, open = items.filter { it.isExpense && outcomes[it.id] is ImportOutcome.Ask }.map { it.line.date })
    }

    /** Сколько в бюджетах закрытых выпиской периодов осталось: по выписке этого не тратили. */
    fun leftInBudgets(answers: Map<Int, ImportAnswer>): Money = budgets(answers).filter { it.covered }.sumOfMoney { it.left }

    /** Сколько трат и поступлений внесём. */
    fun entering(answers: Map<Int, ImportAnswer>): Int = entries(outcomes(answers)).size

    /** Сколько записей плана получат сумму из банка. */
    fun marking(answers: Map<Int, ImportAnswer>): Int = outcomes(answers).values.count { it is ImportOutcome.Mark }

    private fun entries(outcomes: Map<Int, ImportOutcome>): List<ImportItem> =
        items.filter { item -> outcomes.getValue(item.id).let { it is ImportOutcome.Enter || it == ImportOutcome.Forgotten } }

    /** Кнопка: «Внести 52 траты и отметить 4». Есть и доходы — «операции». */
    fun buttonText(answers: Map<Int, ImportAnswer>): String {
        val outcomes = outcomes(answers)
        val list = entries(outcomes)
        val n = list.size
        val m = outcomes.values.count { it is ImportOutcome.Mark }
        val what = if (list.all { it.isExpense }) Words.plural(n, "трату", "траты", "трат") else Words.plural(n, "операцию", "операции", "операций")
        return when {
            // Неразрывный пробел: число не остаётся одно на новой строке.
            n > 0 && m > 0 -> "Внести $n $what и отметить\u00A0$m"
            n > 0 -> "Внести $n $what"
            m > 0 -> "Отметить $m ${Words.plural(m, "операцию", "операции", "операций")} «прошло»"
            else -> "Готово"
        }
    }

    /** Подсказка с «Отменить», когда внесли: «Внесены 52 траты, отмечено 4». */
    fun savedText(answers: Map<Int, ImportAnswer>): String {
        val outcomes = outcomes(answers)
        val list = entries(outcomes)
        val n = list.size
        val m = outcomes.values.count { it is ImportOutcome.Mark }
        val what = if (list.all { it.isExpense }) Words.plural(n, "трата", "траты", "трат") else Words.plural(n, "операция", "операции", "операций")
        val entered = "${Words.plural(n, "Внесена", "Внесены", "Внесено")} $n $what"
        return when {
            n > 0 && m > 0 -> "$entered, отмечено $m"
            n > 0 -> entered
            m > 0 -> "Отмечено «прошло»: $m"
            else -> "Остальное не потратили"
        }
    }
}
