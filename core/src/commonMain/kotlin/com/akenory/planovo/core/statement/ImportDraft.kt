package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Незаконченный разбор выписки (04.12): прочитанные выписки и ответы человека — текстом, чтобы разбор пережил
 * сворачивание приложения (система может выгрузить его из памяти). Хранится только в телефоне, в копию и семью
 * не идёт. Номера строк ([ImportItem.id]) — места в выписках по порядку, поэтому ответы при тех же выписках
 * находят свои строки.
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
