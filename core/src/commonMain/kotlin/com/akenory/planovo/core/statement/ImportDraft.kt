package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Незаконченный разбор выписки (04.12): прочитанные выписки и ответы человека — текстом, чтобы разбор пережил
 * сворачивание приложения (система может выгрузить его из памяти). Хранится только в телефоне, в копию и семью
 * не идёт. Номера строк ([ImportItem.id]) — места в выписках по порядку: при тех же выписках ответы находят свои
 * строки сами, а когда выписок стало больше, их переносит [moved].
 */
object ImportDraft {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    fun encode(statements: List<Statement>, answers: Map<Int, ImportAnswer>): String =
        json.encodeToString(
            DraftDto.serializer(),
            DraftDto(
                statements = statements.map { s ->
                    StatementDto(s.name, s.lines.map { LineDto(it.date.toString(), it.amount.kopecks, it.text) }, s.income.kopecks, s.expense.kopecks, s.checked)
                },
                answers = answers.map { (id, a) -> encode(id, a) },
            ),
        )

    /** Разобрать сохранённый разбор; не читается — null (разбор просто начнётся заново). */
    fun decode(text: String): Pair<List<Statement>, Map<Int, ImportAnswer>>? = runCatching {
        val dto = json.decodeFromString(DraftDto.serializer(), text)
        val statements = dto.statements.map { s ->
            Statement(s.name, s.lines.map { StatementLine(LocalDate.parse(it.date), Money(it.amount), it.text) }, Money(s.income), Money(s.expense), s.checked)
        }
        statements to dto.answers.associate { it.id to decode(it) }
    }.getOrNull()

    /** Выписки разбора вместе с новыми [more]: уведомления — к уведомлениям, ту же выписку второй раз не берём. */
    fun added(statements: List<Statement>, more: List<Statement>): List<Statement> {
        val all = statements.toMutableList()
        for (st in more) {
            val notices = if (st.name == BankNotice.NAME) all.indexOfFirst { it.name == BankNotice.NAME } else -1
            when {
                notices >= 0 -> all[notices] = BankNotice.statement(all[notices].lines + st.lines)
                all.none { it.name == st.name && it.lines == st.lines } -> all += st
            }
        }
        return all
    }

    /**
     * Ответы [answers] на строки выписок [from] — на тех же строках в [to]. Новое уведомление встаёт по дате, и номера
     * остальных строк сдвигаются: без переноса ответ достался бы чужой трате.
     */
    fun moved(answers: Map<Int, ImportAnswer>, from: List<Statement>, to: List<Statement>): Map<Int, ImportAnswer> {
        val places = places(from, to)
        return answers.mapNotNull { (id, answer) -> places[id]?.let { it to answer } }.toMap()
    }

    /**
     * Вернуть разбор [statements] с ответами [answers], каким он был до внесения, — вместе с тем, что пришло после:
     * [now] и ответы на него [since].
     */
    fun returned(
        statements: List<Statement>, answers: Map<Int, ImportAnswer>, now: List<Statement>, since: Map<Int, ImportAnswer>,
    ): Pair<List<Statement>, Map<Int, ImportAnswer>> {
        val all = added(statements, now)
        val before = places(statements, all).values.toSet()
        return all to moved(since, now, all).filterKeys { it !in before } + moved(answers, statements, all)
    }

    /** Номер строки в [from] → её номер в [to]. Одинаковые строки идут по порядку. */
    private fun places(from: List<Statement>, to: List<Statement>): Map<Int, Int> {
        val free = HashMap<Pair<String, StatementLine>, ArrayDeque<Int>>()
        numbered(to).forEachIndexed { place, line -> free.getOrPut(line) { ArrayDeque() } += place }
        return numbered(from).mapIndexedNotNull { id, line -> free[line]?.removeFirstOrNull()?.let { id to it } }.toMap()
    }

    private fun numbered(statements: List<Statement>): List<Pair<String, StatementLine>> = statements.flatMap { st -> st.lines.map { st.name to it } }

    private fun encode(id: Int, answer: ImportAnswer): AnswerDto = when (answer) {
        is ImportAnswer.Spend -> AnswerDto(id, answer.categoryId, if (answer.another) ANOTHER else null)
        is ImportAnswer.Same -> AnswerDto(id, answer.categoryId, SAME)
        ImportAnswer.Forgot -> AnswerDto(id, kind = FORGOT)
        ImportAnswer.Skip -> AnswerDto(id)
    }

    /** Без [AnswerDto.kind] — разбор, начатый до этапа 25: статья или «не учитывать». */
    private fun decode(a: AnswerDto): ImportAnswer = when {
        a.kind == SAME -> ImportAnswer.Same(a.category)
        a.kind == FORGOT -> ImportAnswer.Forgot
        a.category != null -> ImportAnswer.Spend(a.category, another = a.kind == ANOTHER)
        else -> ImportAnswer.Skip
    }

    private const val SAME = "same"
    private const val ANOTHER = "another"
    private const val FORGOT = "forgot"

    @Serializable
    private data class DraftDto(val statements: List<StatementDto>, val answers: List<AnswerDto> = emptyList())

    @Serializable
    private data class StatementDto(val name: String, val lines: List<LineDto>, val income: Long, val expense: Long, val checked: Boolean)

    @Serializable
    private data class LineDto(val date: String, val amount: Long, val text: String)

    @Serializable
    private data class AnswerDto(val id: Int, val category: Long? = null, val kind: String? = null)
}
