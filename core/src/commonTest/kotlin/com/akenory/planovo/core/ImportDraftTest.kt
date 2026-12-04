package com.akenory.planovo.core

import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportDraft
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Незаконченный разбор выписки переживает выгрузку приложения (04.12). */
class ImportDraftTest {
    @Test
    fun roundTrip() {
        val st = Statement(
            "Выписка.pdf",
            listOf(StatementLine(d("2026-10-07"), rub(-1_250), "Кафе «Ромашка»"), StatementLine(d("2026-10-08"), rub(30_000), "Зарплата")),
            income = rub(30_000), expense = rub(1_250), checked = true,
        )
        val answers = mapOf(0 to ImportAnswer.Spend(21), 1 to ImportAnswer.Skip)
        val (list, back) = ImportDraft.decode(ImportDraft.encode(listOf(st), answers))!!
        assertEquals(listOf(st), list)
        assertEquals(answers, back)
    }

    @Test
    fun brokenTextIsIgnored() {
        assertNull(ImportDraft.decode("не json"))
    }
}
