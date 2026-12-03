package com.akenory.planovo.core.edit

import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind

// Меню «Категории» (ТЗ 4.1, 5.5): разделы, статьи и подкатегории.
// Тип раздела (доход / расход) решает знак операций, поэтому статью можно перенести
// только в раздел того же типа — иначе все её операции молча сменили бы знак.

/** Новый раздел — в конец списка разделов этого типа. */
fun Budget.addSection(name: String, kind: SectionKind): Change {
    val id = nextSectionId()
    val order = (sections.maxOfOrNull { it.order } ?: -1) + 1
    return Change(sections = mapOf(id to Section(id, name.trim(), kind, order)))
}

fun Budget.renameSection(id: Long, name: String): Change =
    Change(sections = mapOf(id to section(id).copy(name = name.trim())))

/** Удалить можно только пустой раздел: статьи сначала переносят или удаляют. */
fun Budget.canDeleteSection(id: Long): Boolean = categories.none { it.sectionId == id }

fun Budget.deleteSection(id: Long): Change {
    require(canDeleteSection(id)) { "В разделе есть статьи — сначала перенесите или удалите их" }
    return Change(sections = mapOf(id to null))
}

/**
 * Новая статья в разделе [sectionId] или подкатегория статьи [parentId] — в конец своего списка.
 * [icon] — имя иконки, [color] — цвет ARGB; null — по умолчанию.
 */
fun Budget.addCategory(
    sectionId: Long,
    name: String,
    parentId: Long? = null,
    icon: String? = null,
    color: Long? = null,
): Change {
    val parent = parentId?.let { category(it) }
    require(parent == null || parent.parentId == null) { "Подкатегория бывает только у статьи верхнего уровня" }
    val section = parent?.sectionId ?: sectionId
    val siblings = categories.filter { it.parentId == parentId && (parentId != null || it.sectionId == section) }
    val id = nextCategoryId()
    val order = (siblings.maxOfOrNull { it.order } ?: -1) + 1
    return Change(categories = mapOf(id to Category(id, section, name.trim(), parentId, icon, color, order)))
}

/** Название, иконка и цвет статьи. */
fun Budget.updateCategory(id: Long, name: String, icon: String?, color: Long?): Change =
    Change(categories = mapOf(id to category(id).copy(name = name.trim(), icon = icon, color = color)))

/** Разделы, куда можно перенести статью: того же типа, кроме её собственного. */
fun Budget.sectionsForMove(id: Long): List<Section> {
    val c = category(id)
    val kind = section(c.sectionId).kind
    return sections.filter { it.kind == kind && it.id != c.sectionId }.sortedBy { it.order }
}

/** Перенести статью в другой раздел (того же типа) — вместе с подкатегориями, в конец списка. */
fun Budget.moveCategory(id: Long, sectionId: Long): Change {
    val c = category(id)
    require(c.parentId == null) { "Подкатегория переносится вместе со своей статьёй" }
    require(section(sectionId).kind == section(c.sectionId).kind) {
        "Статью можно перенести только в раздел того же типа (доходы или расходы)"
    }
    val order = (categories.filter { it.parentId == null && it.sectionId == sectionId }.maxOfOrNull { it.order } ?: -1) + 1
    val moved = mutableMapOf<Long, Category?>(id to c.copy(sectionId = sectionId, order = order))
    categories.filter { it.parentId == id }.forEach { moved[it.id] = it.copy(sectionId = sectionId) }
    return Change(categories = moved)
}

/**
 * Новый порядок статей одного уровня (перетаскивание): порядок = место в списке.
 * Если что-то сдвинулось, записываются места всех статей списка: при одновременной перестановке
 * на двух телефонах остаётся более поздний порядок целиком, а не смесь двух.
 */
fun Budget.reorderCategories(ids: List<Long>): Change {
    val all = ids.withIndex().associate { (index, id) -> id to category(id).copy(order = index) }
    if (all.all { (id, c) -> category(id).order == c.order }) return Change()
    return Change(categories = LinkedHashMap<Long, Category?>(all))
}

/** Убрать в архив или вернуть: в архиве статья не предлагается при вводе, операции остаются. */
fun Budget.setArchived(id: Long, archived: Boolean): Change =
    Change(categories = mapOf(id to category(id).copy(archived = archived)))

/** Сколько записей ссылаются на статью и её подкатегории: регулярные, разовые, покупки. */
fun Budget.usage(id: Long): Int {
    val ids = setOf(id) + categories.filter { it.parentId == id }.map { it.id }
    return rules.count { it.categoryId in ids } + oneOffs.count { it.categoryId in ids } + purchases.count { it.categoryId in ids }
}

/** Куда можно перенести операции удаляемой статьи: статьи того же типа, кроме неё и её подкатегорий. */
fun Budget.moveTargets(id: Long): List<Category> {
    val kind = sectionOf(id).kind
    val own = setOf(id) + categories.filter { it.parentId == id }.map { it.id }
    val sectionIds = sections.filter { it.kind == kind }.map { it.id }.toSet()
    return categories.filter { it.id !in own && it.sectionId in sectionIds && !it.archived }
}

/**
 * Удалить статью (ТЗ 5.5): её операции — регулярные, разовые и покупки, включая операции подкатегорий, —
 * переносятся в [moveTo]; сами подкатегории удаляются вместе со статьёй.
 * Если операций нет, [moveTo] не нужен. Долг статьи («Цели») удаляется вместе с ней: остаток вписан для неё.
 */
fun Budget.deleteCategory(id: Long, moveTo: Long?): Change {
    val own = setOf(id) + categories.filter { it.parentId == id }.map { it.id }
    val used = usage(id) > 0
    require(!used || moveTo != null) { "У статьи есть операции — выберите, куда их перенести" }
    if (moveTo != null) {
        require(moveTo !in own) { "Нельзя перенести операции в удаляемую статью" }
        require(sectionOf(moveTo).kind == sectionOf(id).kind) { "Операции можно перенести только в статью того же типа" }
    }
    val target = moveTo ?: 0L
    return Change(
        rules = rules.filter { it.categoryId in own }.associate { it.id to it.copy(categoryId = target) },
        oneOffs = oneOffs.filter { it.categoryId in own }.associate { it.id to it.copy(categoryId = target) },
        purchases = purchases.filter { it.categoryId in own }.associate { it.id to it.copy(categoryId = target) },
        debts = debts.filter { it.categoryId in own }.associate { it.id to null },
        categories = own.associateWith { null },
    )
}
