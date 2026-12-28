package com.akenory.planovo.core.io

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.MonthReport
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.PlanFactLine
import com.akenory.planovo.core.calc.isUsedUp
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate

/**
 * Экспорт в CSV для Excel (ТЗ 9): операции за период и отчёт месяца. Разделитель «;», дробная часть
 * через запятую, даты «08.10.2026», в начале — метка UTF-8, чтобы русский Excel открыл файл без вопросов.
 */
object CsvExport {
    private const val SEP = ";"
    private const val BOM = "﻿"

    /** Операции с [from] по [to] включительно, по датам: доходы с плюсом, расходы с минусом. */
    fun operations(f: Forecast, from: LocalDate, to: LocalDate): String {
        val budget = f.budget
        val rows = ArrayList<List<String>>()
        rows += listOf("Дата", "Раздел", "Статья", "Подкатегория", "Название", "Сумма", "Статус", "По плану", "Заметка")
        for (op in f.operations) {
            // Израсходованный бюджет периода — не строка: видны сами покупки.
            if (op.date < from || op.date > to || op.isUsedUp) continue
            val categoryId = op.categoryId
            val category = categoryId?.let { budget.category(it) }
            val root = category?.parentId?.let { budget.category(it) } ?: category
            fun signedOf(m: Money): Money = if (op.kind == SectionKind.EXPENSE) -m else m
            // Пропущенная в остаток не входит: в «Сумме» 0 (столбец можно сложить), сумма по плану — рядом.
            val skipped = op.status == OpStatus.SKIPPED
            val amount = when {
                skipped -> Money.ZERO
                op.kind == null -> op.effect
                else -> signedOf(op.amount)
            }
            val planned = (op.plannedAmount ?: op.amount.takeIf { skipped })?.let(::signedOf)
            rows += listOf(
                Words.date(op.date),
                text(categoryId?.let { budget.sectionOf(it).name } ?: ""),
                text(root?.name ?: (if (op.source == OperationSource.ADJUSTMENT) "Сверка с банком" else "")),
                text(category?.takeIf { it.parentId != null }?.name ?: ""),
                text(op.title),
                number(amount),
                status(op.status, op.needsCheck),
                planned?.let(::number) ?: "",
                text(op.note),
            )
        }
        return encode(rows)
    }

    /** Отчёт месяца: по статьям и подкатегориям план, план к дате, факт, разница; итоги разделов; корректировки. */
    fun monthReport(r: MonthReport, budget: Budget): String {
        val rows = ArrayList<List<String>>()
        // «Отчёт за октябрь 2026», а не «Октябрь 2026» — иначе Excel примет заголовок за дату.
        rows += listOf("Отчёт за ${Words.month(r.summary.month).lowercase()}")
        rows += listOf("Раздел", "Статья", "Подкатегория", "План", "План к дате", "Факт", "Разница", "Не отмечено")
        for (s in r.sections) {
            for (line in s.lines) {
                rows += reportRow(text(s.section.name), text(budget.category(line.categoryId).name), "", line)
                for (sub in line.subs) {
                    rows += reportRow(text(s.section.name), text(budget.category(line.categoryId).name), text(budget.category(sub.categoryId).name), sub)
                }
            }
            rows += listOf(
                text(s.section.name), "Итого", "", number(s.plan), number(s.planToDate), number(s.fact), number(s.difference), number(s.unchecked),
            )
        }
        if (r.adjustments.isNotEmpty()) {
            rows += listOf<String>()
            rows += listOf("Сверки с банком")
            r.adjustments.forEach { rows += listOf(Words.date(it.date), number(it.effect)) }
        }
        rows += listOf<String>()
        rows += listOf("Пришло", number(r.summary.income))
        rows += listOf("Ушло", number(r.summary.expense))
        rows += listOf("Итог", number(r.summary.net))
        r.summary.endBalance?.let { rows += listOf("Остаток на конец", number(it)) }
        return encode(rows)
    }

    private fun reportRow(section: String, category: String, sub: String, l: PlanFactLine): List<String> = listOf(
        section, category, sub, number(l.plan), number(l.planToDate), number(l.fact), number(l.difference), number(l.unchecked),
    )

    private fun status(s: OpStatus, needsCheck: Boolean): String = when {
        needsCheck -> "проверь"
        s == OpStatus.FACT -> "прошло"
        s == OpStatus.SKIPPED -> "пропущено"
        else -> "план"
    }

    /** «-1234,50» — число, которое Excel поймёт: без пробелов, минус обычный, копейки через запятую. */
    fun number(m: Money): String {
        val abs = if (m.kopecks < 0) -m.kopecks else m.kopecks
        val sign = if (m.kopecks < 0) "-" else ""
        return "$sign${abs / 100},${(abs % 100).toString().padStart(2, '0')}"
    }

    /**
     * Текст, который Excel не примет за формулу: «+доставка», «=…», «-скидка», «@…» — с пробелом впереди
     * (иначе в ячейке будет #ИМЯ?, а сам текст пропадёт).
     */
    private fun text(s: String): String = if (s.isNotEmpty() && s[0] in "=+-@") " $s" else s

    private fun cell(text: String): String =
        if (text.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"" + text.replace("\"", "\"\"") + "\"" else text

    private fun encode(rows: List<List<String>>): String =
        BOM + rows.joinToString("\r\n") { row -> row.joinToString(SEP) { cell(it) } } + "\r\n"
}
