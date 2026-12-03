package com.akenory.planovo.core.sync

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words

/**
 * «История изменений» (ТЗ «Planovo для двоих», шаг 11.3): что сделала правка — коротко, по-русски.
 * В журнале хранится только сама правка (что поставить и что убрать), поэтому «добавлена» и «изменена»
 * не различаем: пишем, какой запись стала. Названия статей и регулярных — из нынешнего бюджета: удалённых
 * в нём уже нет — тогда просто «статья», «регулярная».
 */
object History {
    /** Правка больше этого числа записей — «данные целиком» (создание семьи, загрузка файла, копия). */
    const val BULK = 40

    /** По пункту на запись, самые заметные первыми. Суммы — через [money] (при «глазе» — скрытые). */
    fun items(change: Change, budget: Budget, money: (Money) -> String): List<String> {
        val total = change.rules.size + change.edits.size + change.oneOffs.size + change.sections.size +
            change.categories.size + change.purchases.size + change.adjustments.size + change.earners.size + change.calendar.size +
            change.debts.size + change.cushionMoves.size
        if (total > BULK) return listOf("Данные целиком: $total ${Words.plural(total, "запись", "записи", "записей")}")
        val out = ArrayList<String>()
        fun category(id: Long) = budget.categories.firstOrNull { it.id == id }
        fun ruleName(rule: Rule?) = rule?.title?.takeIf { it.isNotBlank() } ?: rule?.let { category(it.categoryId)?.name } ?: "регулярная"
        fun kindWord(categoryId: Long, expense: String, income: String): String {
            val c = category(categoryId) ?: return expense
            return if (budget.sections.firstOrNull { it.id == c.sectionId }?.kind == SectionKind.INCOME) income else expense
        }

        for ((_, rule) in change.rules) {
            out += if (rule == null) "Удалена регулярная" else "Регулярная «${ruleName(rule)}» ${money(rule.amount)}"
        }
        for ((_, op) in change.oneOffs) {
            if (op == null) {
                out += "Удалена разовая операция"
                continue
            }
            val what = kindWord(op.categoryId, "Трата", "Доход")
            val where = category(op.categoryId)?.name ?: "статья"
            val note = op.note.takeIf { it.isNotBlank() }?.let { " «${it.take(30)}»" } ?: ""
            val status = if (op.status == OpStatus.SKIPPED) " — пропущена" else ""
            out += "$what ${money(op.amount)} · $where · ${Words.short(op.date)}$note$status"
        }
        for ((key, edit) in change.edits) {
            val name = ruleName(budget.rules.firstOrNull { it.id == key.ruleId })
            val day = Words.short(key.originalDate)
            if (edit == null) {
                out += "$name $day: как по плану"
                continue
            }
            val parts = listOfNotNull(
                "прошло".takeIf { edit.status == OpStatus.FACT },
                "пропущено".takeIf { edit.status == OpStatus.SKIPPED },
                edit.newDate?.let { "перенос на ${Words.short(it)}" },
                edit.newAmount?.let { "сумма ${money(it)}" },
                "заметка".takeIf { !edit.note.isNullOrBlank() },
            )
            out += "$name $day: ${parts.ifEmpty { listOf("в план") }.joinToString(", ")}"
        }
        for ((_, p) in change.purchases) {
            if (p == null) {
                out += "Удалена покупка"
                continue
            }
            val status = when (p.status) {
                PurchaseStatus.WANT -> ""
                PurchaseStatus.PLANNED -> " — в плане"
                PurchaseStatus.BOUGHT -> " — куплено"
                PurchaseStatus.CANCELLED -> " — отменена"
            }
            out += "Покупка «${p.title}» ${money(p.amount)}$status"
        }
        for ((_, a) in change.adjustments) {
            out += if (a == null) "Удалена сверка с банком" else "Сверка с банком на ${Words.short(a.date)}: ${money(a.actual)}"
        }
        for ((_, d) in change.debts) {
            out += if (d == null) "Удалён долг" else "Долг «${category(d.categoryId)?.name ?: "долг"}»: ${money(d.balance)} на ${Words.short(d.date)}"
        }
        change.cushion?.let { out += "Подушка: ${money(it.amount)}" }
        for ((_, m) in change.cushionMoves) {
            out += when {
                m == null -> "Удалено движение подушки"
                m.taken -> "Из подушки ${money(m.amount)} на ${Words.short(m.date)}"
                else -> "В подушку ${money(-m.amount)} на ${Words.short(m.date)}"
            }
        }
        change.path?.let { p ->
            if (p.rank > 0) out += "Ранг ${p.rank}" + (p.rankDate?.let { " с ${Words.short(it)}" } ?: "")
        }
        for ((_, c) in change.categories) {
            out += when {
                c == null -> "Удалена статья"
                c.parentId != null -> "Подкатегория «${c.name}»" + if (c.archived) " — в архиве" else ""
                else -> "Статья «${c.name}»" + if (c.archived) " — в архиве" else ""
            }
        }
        for ((_, s) in change.sections) {
            out += if (s == null) "Удалён раздел" else "Раздел «${s.name}»"
        }
        if (change.account != null) out += "Сумма на старте и лимиты"
        if (change.settings != null) out += "Настройки расчёта"
        if (change.earners.isNotEmpty()) out += "Заработок"
        if (change.calendar.isNotEmpty()) out += "Праздники и переносы"
        return out
    }

    /** Первые [max] пунктов через «; » и «и ещё N». */
    fun summary(change: Change, budget: Budget, money: (Money) -> String, max: Int = 2): String {
        val all = items(change, budget, money)
        if (all.isEmpty()) return "Без изменений"
        val shown = all.take(max).joinToString("; ")
        return if (all.size > max) "$shown и ещё ${all.size - max}" else shown
    }
}
