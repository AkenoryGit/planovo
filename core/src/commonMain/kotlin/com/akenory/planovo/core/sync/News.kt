package com.akenory.planovo.core.sync

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate

// «Траты партнёра» (ТЗ «Planovo для двоих», шаг 11.2): что из принятых правок других участников семьи стоит
// показать уведомлением. По умолчанию уведомления выключены, включаются в настройках — только крупные.

/** Новая трата другого участника семьи: кто ([author] — человек), когда, сколько и на что. */
data class PartnerSpend(
    val author: Long,
    val oneOffId: Long,
    val date: LocalDate,
    val amount: Money,
    val category: String,
)

/**
 * Новые крупные траты других участников в принятых правках [entries]: разовые расходы, которых до приёма
 * не было ([before]), которые остались после слияния ([after]) и не меньше порога крупной операции.
 * Свои правки (автор [me]), отметки регулярных, правки старых трат, пропущенные и доходы — не новости.
 */
fun partnerSpends(before: Budget, after: Budget, entries: List<JournalEntry>, me: Long): List<PartnerSpend> {
    val existed = before.oneOffs.mapTo(HashSet()) { it.id }
    val now = after.oneOffs.associateBy { it.id }
    val large = after.settings.largeOperation
    val out = LinkedHashMap<Long, PartnerSpend>()
    for (entry in entries) {
        if (entry.author == me) continue
        for ((id, put) in entry.change.oneOffs) {
            if (put == null || id in existed || id in out) continue
            val op = now[id] ?: continue
            if (op.status == OpStatus.SKIPPED || op.amount < large) continue
            val category = after.categories.firstOrNull { it.id == op.categoryId } ?: continue
            if (after.sections.firstOrNull { it.id == category.sectionId }?.kind != SectionKind.EXPENSE) continue
            out[id] = PartnerSpend(entry.author, id, op.date, op.amount, category.name)
        }
    }
    return out.values.sortedBy { it.date }
}

/**
 * Уведомление о тратах партнёра: [publicText] — для заблокированного экрана, без сумм и имён; [date] — на какой
 * день открыть ленту. «Внёс» или «внесла» по имени не угадать — поэтому имя с двоеточием.
 */
data class PartnerNotice(val title: String, val text: String, val publicText: String, val date: LocalDate)

/**
 * «Марина: −12 000 ₽» / «Ремонт» (не сегодня — «Ремонт · пт 16 окт»); несколько трат — одним уведомлением:
 * «Марина: 3 крупные траты» / «−40 500 ₽: Ремонт, Отпуск, Подарки». Имя — [name] по номеру человека.
 */
fun partnerNotice(spends: List<PartnerSpend>, today: LocalDate, name: (Long) -> String): PartnerNotice? {
    if (spends.isEmpty()) return null
    val names = spends.map { name(it.author) }.distinct()
    val who = names.joinToString(" и ")
    val first = spends.first()
    if (spends.size == 1) {
        val text = if (first.date == today) first.category else "${first.category} · ${Words.relativeDay(first.date, today)}"
        return PartnerNotice("$who: ${(-first.amount).format()}", text, "Новая трата в семье", first.date)
    }
    val total = Money(spends.sumOf { it.amount.kopecks })
    val categories = spends.map { it.category }.distinct()
    val list = categories.take(3).joinToString(", ") + if (categories.size > 3) " и ещё ${categories.size - 3}" else ""
    val count = "${spends.size} ${Words.plural(spends.size, "крупная трата", "крупные траты", "крупных трат")}"
    return PartnerNotice("$who: $count", "${(-total).format()}: $list", "Новые траты в семье", first.date)
}
