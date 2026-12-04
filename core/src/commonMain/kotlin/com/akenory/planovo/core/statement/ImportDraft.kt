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
                answers = answers.map { (id, a) ->
                    AnswerDto(id, (a as? ImportAnswer.Spend)?.categoryId)
                },
            ),
        )

    /** Разобрать сохранённый разбор; не читается — null (разбор просто начнётся заново). */
    fun decode(text: String): Pair<List<Statement>, Map<Int, ImportAnswer>>? = runCatching {
        val dto = json.decodeFromString(DraftDto.serializer(), text)
        val statements = dto.statements.map { s ->
            Statement(s.name, s.lines.map { StatementLine(LocalDate.parse(it.date), Money(it.amount), it.text) }, Money(s.income), Money(s.expense), s.checked)
        }
        val answers = dto.answers.associate { a -> a.id to (a.category?.let { ImportAnswer.Spend(it) } ?: ImportAnswer.Skip) }
        statements to answers
    }.getOrNull()

    @Serializable
    private data class DraftDto(val statements: List<StatementDto>, val answers: List<AnswerDto> = emptyList())

    @Serializable
    private data class StatementDto(val name: String, val lines: List<LineDto>, val income: Long, val expense: Long, val checked: Boolean)

    @Serializable
    private data class LineDto(val date: String, val amount: Long, val text: String)

    @Serializable
    private data class AnswerDto(val id: Int, val category: Long? = null)
}
