package com.akenory.planovo.core.sync

import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.key
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.Settings

// Слияние правок двух телефонов (шаг 9.3 ТЗ «Planovo для двоих»): по каждой записи побеждает
// правка с более поздней меткой гибридных часов, потом — проверка целостности и починка.
// Всё здесь — чистые функции: одинаковые данные дают одинаковый итог на Android и iPhone.

/**
 * Последняя правка записи на этом телефоне: метка, удалена ли и — у удалённой — её последний вид
 * (правка с одной этой записью), чтобы было из чего вернуть статью, на которую в это время внесли трату.
 * [clearedAt] — у регулярной: когда её удаляли последний раз. Удаление регулярной уносит все её отметки,
 * сделанные раньше, — даже те, что придут с другого телефона потом, и даже если саму регулярную потом
 * вернули («Отменить») или поправили позже.
 */
data class Version(
    val hlc: Hlc,
    val deleted: Boolean = false,
    val lastValue: Change? = null,
    val clearedAt: Hlc? = null,
)

/**
 * Итог приёма чужих правок: [budget] — бюджет после них, [applied] — что из них применено
 * (записать в базу), [versions] — новые метки записей, [repair] — починка целостности: её телефон
 * записывает как свою обычную правку (с новой меткой), и она так же уходит на другие телефоны.
 */
data class MergeResult(
    val budget: Budget,
    val applied: Change,
    val versions: Map<String, Version>,
    val repair: Change,
)

/**
 * Принять чужие правки [entries] (в любом порядке и пачками — итог тот же).
 * [versions] — метки записей этого телефона; записи без метки (правленые до версии 0.9) — самые ранние.
 * По каждой записи побеждает правка с более поздней меткой; удаление регулярной уносит её отметки,
 * сделанные раньше удаления (см. [Version.clearedAt]).
 */
fun Budget.merge(entries: List<JournalEntry>, versions: Map<String, Version>): MergeResult {
    var budget = this
    val known = HashMap(versions)
    val changed = LinkedHashMap<String, Version>()
    var applied = Change()
    // Отметки позже удаления своей регулярной: регулярной нет — они уходят явной правкой (починкой).
    val laterThanRemoval = LinkedHashSet<EditKey>()
    fun version(key: String) = known[key]?.hlc ?: Hlc.ZERO
    fun clearedAt(ruleId: Long) = known[RecordKey.rule(ruleId)]?.clearedAt ?: Hlc.ZERO
    fun remember(key: String, v: Version) {
        known[key] = v
        changed[key] = v
    }
    for (entry in entries.sortedBy { it.hlc }) {
        val removedRules = entry.change.rules.filterValues { it == null }.keys
        // Удаление регулярной помним, даже если сама регулярная у нас правлена позже.
        for (r in removedRules) {
            val key = RecordKey.rule(r)
            val cleared = maxOf(clearedAt(r), entry.hlc)
            remember(key, known[key]?.copy(clearedAt = cleared) ?: Version(Hlc.ZERO, clearedAt = cleared))
        }
        val won = entry.keys.filterTo(LinkedHashSet()) { key -> entry.hlc > version(key) }
        // Отметка, сделанная раньше удаления своей регулярной, не возвращается.
        for ((k, v) in entry.change.edits) if (v != null && entry.hlc < clearedAt(k.ruleId)) won -= RecordKey.edit(k)
        // Свои отметки удалённой регулярной, о которых тот телефон не знал: раньше удаления — удаляются с ней,
        // позже — остаются, пока регулярная есть.
        val killed = LinkedHashMap<EditKey, Nothing?>()
        for (e in budget.edits) {
            if (e.ruleId !in removedRules) continue
            val key = RecordKey.edit(e.key)
            if (key in won) continue
            if (entry.hlc > version(key)) {
                killed[e.key] = null
                won += key
            } else if (RecordKey.rule(e.ruleId) in won) {
                // Отметку правили позже удаления, но регулярной не будет — отметка уйдёт вместе с ней.
                laterThanRemoval += e.key
            }
        }
        if (won.isEmpty()) continue
        var part = entry.change.only(won)
        if (killed.isNotEmpty()) part = part.copy(edits = part.edits + killed)
        part.settings?.let { part = part.copy(settings = budget.settings.takeFrom(it, won)) }
        val deleted = part.records(budget).filterValues { it }.keys
        val inverse = budget.inverse(part)
        budget = budget.apply(part)
        for (key in won) {
            val gone = key in deleted
            remember(key, Version(entry.hlc, gone, if (gone) inverse.only(setOf(key)).takeUnless { it.isEmpty } else null, known[key]?.clearedAt))
        }
        applied += part
    }
    val dropped = laterThanRemoval.filter { k -> budget.edits.none { it.key == k } }
    val repair = budget.repair(known)
    return MergeResult(budget, applied, changed, if (dropped.isEmpty()) repair else repair + Change(edits = dropped.associateWith { null }))
}

/** Настройки: из чужих — только те, что победили, остальные свои. */
private fun Settings.takeFrom(remote: Settings, won: Set<String>) = Settings(
    horizonMonths = if (RecordKey.HORIZON in won) remote.horizonMonths else horizonMonths,
    minimum = if (RecordKey.MINIMUM in won) remote.minimum else minimum,
    largeOperation = if (RecordKey.LARGE_OPERATION in won) remote.largeOperation else largeOperation,
)

/**
 * Проверка целостности и починка (ТЗ «Planovo для двоих», «Правила при одновременных правках»).
 * Пустая правка — всё в порядке. Правила (одинаковые на всех телефонах, при равенстве — по номеру):
 * - статья нужна операциям, регулярным, покупкам или подкатегориям, а её удалили — возвращается в архив
 *   в последнем виде (не из чего вернуть — «Удалённая статья» в архиве); раздел — так же;
 * - подкатегория подкатегории становится статьёй; подкатегория — в разделе своей статьи;
 * - отметка вхождения удалённой регулярной убирается;
 * - разовая ссылается на удалённую покупку — ссылка убирается; у покупки две разовые — остаётся
 *   прошедшая, потом более поздняя; статус покупки — по её разовой;
 * - две корректировки на один день — остаётся более поздняя;
 * - два долга у одной статьи (вписали на двух телефонах сразу) — остаётся более поздний.
 */
fun Budget.repair(versions: Map<String, Version>): Change {
    fun hlc(key: String) = versions[key]?.hlc ?: Hlc.ZERO
    var fix = Change()
    var b = this

    // Статьи и разделы, на которые ссылаются: вернуть удалённые. Вернувшаяся статья может сама
    // потребовать раздел или статью-родителя — поэтому по кругу, пока есть что возвращать.
    repeat(4) {
        val sectionIds = b.sections.mapTo(HashSet()) { it.id }
        val categoryIds = b.categories.mapTo(HashSet()) { it.id }
        val needCategories = (b.oneOffs.map { it.categoryId } + b.rules.map { it.categoryId } +
            b.purchases.map { it.categoryId } + b.debts.map { it.categoryId } + b.categories.mapNotNull { it.parentId })
            .filter { it !in categoryIds }.distinct().sorted()
        val needSections = b.categories.map { it.sectionId }.filter { it !in sectionIds }.distinct().sorted()
        if (needCategories.isEmpty() && needSections.isEmpty()) return@repeat
        val back = Change(
            sections = needSections.associateWith { id ->
                versions[RecordKey.section(id)]?.lastValue?.sections?.get(id)
                    ?: Section(id, "Удалённый раздел", SectionKind.EXPENSE, (b.sections.maxOfOrNull { it.order } ?: 0) + 1)
            },
            categories = needCategories.associateWith { id ->
                val last = versions[RecordKey.category(id)]?.lastValue?.categories?.get(id)
                (last ?: Category(id, b.fallbackSection(), "Удалённая статья")).copy(archived = true)
            },
        )
        fix += back
        b = b.apply(back)
    }

    // Дерево статей: два уровня, подкатегория — в разделе родителя; родителя нет — своя статья.
    val byId = b.categories.associateBy { it.id }
    val tree = b.categories.mapNotNull { c ->
        val parent = c.parentId?.let(byId::get)
        val fixed = when {
            c.parentId == null -> c
            parent == null || parent.parentId != null -> c.copy(parentId = null)
            parent.sectionId != c.sectionId -> c.copy(sectionId = parent.sectionId)
            else -> c
        }
        fixed.takeIf { it != c }?.let { it.id to it }
    }.toMap()
    if (tree.isNotEmpty()) {
        val c = Change(categories = tree)
        fix += c
        b = b.apply(c)
    }

    // Отметки вхождений удалённых регулярных.
    val ruleIds = b.rules.mapTo(HashSet()) { it.id }
    val orphanEdits = b.edits.filter { it.ruleId !in ruleIds }.associate { it.key to null }

    // Покупки и их разовые.
    val purchaseIds = b.purchases.mapTo(HashSet()) { it.id }
    val oneOffFix = LinkedHashMap<Long, OneOff?>()
    b.oneOffs.filter { it.purchaseId != null && it.purchaseId !in purchaseIds }.forEach { oneOffFix[it.id] = it.copy(purchaseId = null) }
    val purchaseFix = LinkedHashMap<Long, Purchase>()
    val opsByPurchase = b.oneOffs.filter { it.purchaseId in purchaseIds }.groupBy { it.purchaseId!! }
    for (p in b.purchases) {
        val ops = opsByPurchase[p.id].orEmpty()
        val keep = ops.maxWithOrNull(
            compareBy<OneOff>({ it.status == OpStatus.FACT }, { hlc(RecordKey.oneOff(it.id)) }, { it.id }),
        )
        ops.filter { it !== keep }.forEach { oneOffFix[it.id] = null }
        // Покупка и её разовая разошлись — побеждает то, что правили позже; купленное (факт) не отменяется.
        val purchaseLater = keep != null && hlc(RecordKey.purchase(p.id)) > hlc(RecordKey.oneOff(keep.id))
        var status = p.status
        when {
            keep == null -> if (p.status == PurchaseStatus.PLANNED || p.status == PurchaseStatus.BOUGHT) status = PurchaseStatus.WANT
            keep.status == OpStatus.FACT -> status = PurchaseStatus.BOUGHT
            p.status == PurchaseStatus.PLANNED -> Unit
            p.status == PurchaseStatus.BOUGHT -> if (purchaseLater) oneOffFix[keep.id] = keep.copy(status = OpStatus.FACT) else status = PurchaseStatus.PLANNED
            else -> if (purchaseLater) oneOffFix[keep.id] = null else status = PurchaseStatus.PLANNED
        }
        if (status != p.status) purchaseFix[p.id] = p.copy(status = status)
    }

    // Одна корректировка в день — более поздняя.
    val adjustmentFix = b.adjustments.groupBy { it.date }.values.filter { it.size > 1 }.flatMap { same ->
        val keep = same.maxWith(compareBy({ hlc(RecordKey.adjustment(it.id)) }, { it.id }))
        same.filter { it !== keep }.map { it.id }
    }.associateWith { null }

    // Один долг на статью — более поздний.
    val debtFix = b.debts.groupBy { it.categoryId }.values.filter { it.size > 1 }.flatMap { same ->
        val keep = same.maxWith(compareBy({ hlc(RecordKey.debt(it.id)) }, { it.id }))
        same.filter { it !== keep }.map { it.id }
    }.associateWith { null }

    val rest = Change(edits = orphanEdits, oneOffs = oneOffFix, purchases = purchaseFix, adjustments = adjustmentFix, debts = debtFix)
    return if (rest.isEmpty) fix else fix + rest
}

/** Раздел для статьи, которую не из чего вернуть: первый раздел расходов (или любой). */
private fun Budget.fallbackSection(): Long =
    (sections.filter { it.kind == SectionKind.EXPENSE }.minByOrNull { it.order } ?: sections.minByOrNull { it.order })?.id ?: 0L
