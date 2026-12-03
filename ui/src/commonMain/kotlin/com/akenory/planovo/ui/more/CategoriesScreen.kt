@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addSection
import com.akenory.planovo.core.edit.canDeleteSection
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.deleteSection
import com.akenory.planovo.core.edit.moveCategory
import com.akenory.planovo.core.edit.moveTargets
import com.akenory.planovo.core.edit.renameSection
import com.akenory.planovo.core.edit.reorderCategories
import com.akenory.planovo.core.edit.sectionsForMove
import com.akenory.planovo.core.edit.setArchived
import com.akenory.planovo.core.edit.usage
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.CategoryIcons
import com.akenory.planovo.ui.components.IconBadge
import com.akenory.planovo.ui.components.LetterBadge
import com.akenory.planovo.ui.components.PlanovoIcons
import com.akenory.planovo.ui.components.categoryColor
import com.akenory.planovo.ui.components.iconOf
import com.akenory.planovo.ui.components.initialOf
import com.akenory.planovo.ui.edit.CategoryDraft
import com.akenory.planovo.ui.edit.Choice
import com.akenory.planovo.ui.edit.ChoiceDialog
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.NoteDialog
import com.akenory.planovo.ui.components.PaperSheet
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.handCircled
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.components.hand
import androidx.compose.foundation.gestures.detectTapGestures
import com.akenory.planovo.ui.components.SaveLine
import com.akenory.planovo.ui.components.selectedWords

/** Что спрашиваем на экране категорий. */
private sealed interface Ask {
    data object NewSection : Ask
    data class RenameSection(val id: Long) : Ask
    data class NewCategory(val sectionId: Long) : Ask
    data class NewSubcategory(val parentId: Long) : Ask
    data class Reorder(val sectionId: Long?, val parentId: Long?) : Ask
}

private fun subsOf(budget: Budget, id: Long, archived: Boolean = false) =
    budget.categories.filter { it.parentId == id && it.archived == archived }.sortedWith(compareBy({ it.order }, { it.id }))

private fun topOf(budget: Budget, sectionId: Long, archived: Boolean) =
    budget.categories.filter { it.parentId == null && it.sectionId == sectionId && it.archived == archived }
        .sortedWith(compareBy({ it.order }, { it.id }))

/**
 * Меню «Категории» (ТЗ 5.5, ТЗ дизайна 7): разделы — заголовки Caveat, статьи — строки со значком в кружке
 * и ручкой перетаскивания (порядок меняется прямо в списке; TalkBack — действия «Выше» и «Ниже»).
 * Касание статьи — шторка: название, значок, цвет, подкатегории, перенос, архив, удаление.
 */
@Composable
fun CategoriesContent(budget: Budget, editor: Editor) {
    var ask by remember { mutableStateOf<Ask?>(null) }

    Text(
        "Разделы и статьи доходов и расходов. Касание статьи — название, значок, цвет, подкатегории, перенос и удаление. " +
            "Порядок — перетащите статью за ручку справа.",
        style = MaterialTheme.typography.bodyMedium,
        color = LocalNotebook.current.pencil,
    )
    budget.sections.sortedBy { it.order }.forEach { section ->
        SectionBlock(budget, section, editor, onAsk = { ask = it })
    }
    OutlineButton(onClick = { ask = Ask.NewSection }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Text("Новый раздел", modifier = Modifier.padding(start = 8.dp))
    }

    when (val a = ask) {
        Ask.NewSection -> NameDialog("Новый раздел", "", withKind = true, onDismiss = { ask = null }) { name, income ->
            ask = null
            editor.apply("Раздел добавлен", null) { addSection(name, if (income) SectionKind.INCOME else SectionKind.EXPENSE) }
        }
        is Ask.RenameSection -> NameDialog("Название раздела", budget.section(a.id).name, onDismiss = { ask = null }) { name, _ ->
            ask = null
            editor.apply("Раздел переименован", null) { renameSection(a.id, name) }
        }
        is Ask.NewCategory -> NameDialog("Новая статья · ${budget.section(a.sectionId).name}", "", onDismiss = { ask = null }) { name, _ ->
            ask = null
            editor.apply("Статья добавлена", null) { addCategory(a.sectionId, name) }
        }
        is Ask.NewSubcategory -> NameDialog("Подкатегория · ${budget.category(a.parentId).name}", "", onDismiss = { ask = null }) { name, _ ->
            ask = null
            editor.apply("Подкатегория добавлена", null) { addCategory(budget.category(a.parentId).sectionId, name, parentId = a.parentId) }
        }
        is Ask.Reorder -> {
            val items = if (a.parentId != null) subsOf(budget, a.parentId) else topOf(budget, a.sectionId!!, archived = false)
            ReorderDialog(budget, items, onDismiss = { ask = null }) { ids ->
                ask = null
                editor.apply("Порядок изменён", null) { reorderCategories(ids) }
            }
        }
        null -> Unit
    }
}

/**
 * Раздел: заголовок Caveat, справа «+» и меню; статьи — строками на бумаге, у каждой статьи её подкатегории.
 * Статью (вместе с подкатегориями) можно перетащить за ручку: порядок сохраняется, когда палец отпущен.
 */
@Composable
private fun SectionBlock(budget: Budget, section: Section, editor: Editor, onAsk: (Ask) -> Unit) {
    val n = LocalNotebook.current
    var menu by remember { mutableStateOf(false) }
    var showArchive by rememberSaveable(section.id) { mutableStateOf(false) }
    val active = topOf(budget, section.id, archived = false)
    val archived = budget.categories.filter { it.sectionId == section.id && it.archived }
    val ids = active.map { it.id }
    val currentIds by rememberUpdatedState(ids)
    // Порядок на время перетаскивания; после сохранения бюджет обновится и порядок возьмётся из него.
    var order by remember(ids) { mutableStateOf(ids) }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Long, Int>() }
    val save: (List<Long>) -> Unit = { ids2 -> if (ids2 != currentIds) editor.apply("Порядок изменён", null) { reorderCategories(ids2) } }

    Column {
        SectionTitle(section.name) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onAsk(Ask.NewCategory(section.id)) }) {
                    Icon(Icons.Filled.Add, contentDescription = "Новая статья в разделе ${section.name}", tint = n.ink)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Действия с разделом", tint = n.ink) }
                    DropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        shape = RoundedCornerShape(4.dp),
                        containerColor = n.sheet,
                        tonalElevation = 0.dp,
                        border = BorderStroke(1.5.dp, n.ink),
                    ) {
                        DropdownMenuItem(text = { Text("Переименовать") }, onClick = { menu = false; onAsk(Ask.RenameSection(section.id)) })
                        DropdownMenuItem(
                            text = { Text("Порядок статей") },
                            enabled = active.size > 1,
                            onClick = { menu = false; onAsk(Ask.Reorder(section.id, null)) },
                        )
                        DropdownMenuItem(
                            text = { Text(if (budget.canDeleteSection(section.id)) "Удалить раздел" else "Удалить — сначала уберите статьи") },
                            enabled = budget.canDeleteSection(section.id),
                            onClick = { menu = false; editor.apply("Раздел удалён", null) { deleteSection(section.id) } },
                        )
                    }
                }
            }
        }
        Text(
            (if (section.kind == SectionKind.INCOME) "доходы" else "расходы") + " · " + Words.plural(active.size, "статья", "статьи", "статей").let { "${active.size} $it" },
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
        if (active.isEmpty()) {
            Text("Статей нет — «+» справа от названия раздела", style = MaterialTheme.typography.bodyMedium, color = n.pencil, modifier = Modifier.padding(vertical = 12.dp))
        }
        order.forEach { id ->
            val c = budget.categories.firstOrNull { it.id == id }
            if (c != null) key(id) {
                val isDragged = dragging == id
                Column(
                    Modifier
                        .onSizeChanged { heights[id] = it.height }
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragged) offset else 0f }
                        .then(if (isDragged) Modifier.background(n.highlight, RoundedCornerShape(4.dp)) else Modifier),
                ) {
                    CategoryRow(
                        budget, c, indent = false,
                        handle = {
                            DragHandle(
                                name = c.name,
                                canUp = order.indexOf(id) > 0,
                                canDown = order.indexOf(id) < order.lastIndex,
                                onStep = { step ->
                                    val i = order.indexOf(id)
                                    val j = i + step
                                    if (j in order.indices) save(order.toMutableList().apply { add(j, removeAt(i)) })
                                },
                                onDragStart = { dragging = id; offset = 0f },
                                onDrag = { dy ->
                                    offset += dy
                                    val i = order.indexOf(id)
                                    if (offset > 0 && i < order.lastIndex) {
                                        val h = heights[order[i + 1]] ?: 0
                                        if (h > 0 && offset > h / 2f) {
                                            order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                            offset -= h
                                        }
                                    } else if (offset < 0 && i > 0) {
                                        val h = heights[order[i - 1]] ?: 0
                                        if (h > 0 && -offset > h / 2f) {
                                            order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                            offset += h
                                        }
                                    }
                                },
                                onDragEnd = {
                                    dragging = null
                                    offset = 0f
                                    save(order)
                                },
                            )
                        },
                    ) { editor.openCategory(c.id, budget) }
                    subsOf(budget, c.id).forEach { sub -> CategoryRow(budget, sub, indent = true) { editor.openCategory(sub.id, budget) } }
                }
            }
        }
        if (archived.isNotEmpty()) {
            PenButton(onClick = { showArchive = !showArchive }) { Text((if (showArchive) "Скрыть архив" else "В архиве") + " (${archived.size})") }
            if (showArchive) {
                archived.forEach { c -> CategoryRow(budget, c, indent = c.parentId != null) { editor.openCategory(c.id, budget) } }
            }
        }
    }
}

/**
 * Ручка перетаскивания (две черты карандашом), касание 48 dp. TalkBack: «Переместить «…»» с действиями
 * «Выше» и «Ниже» — порядок меняется без перетаскивания.
 */
@Composable
private fun DragHandle(
    name: String,
    canUp: Boolean,
    canDown: Boolean,
    onStep: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val n = LocalNotebook.current
    val start by rememberUpdatedState(onDragStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onDragEnd)
    Box(
        Modifier
            .size(48.dp)
            // Своя точка для TalkBack (не сливается со строкой статьи): «Переместить …» с действиями «Выше» / «Ниже».
            .semantics(mergeDescendants = true) {
                contentDescription = "Переместить «$name»"
                customActions = buildList {
                    if (canUp) add(CustomAccessibilityAction("Выше") { onStep(-1); true })
                    if (canDown) add(CustomAccessibilityAction("Ниже") { onStep(1); true })
                }
            }
            // Касание ручки без движения ничего не делает (не открывает статью); движение — перетаскивание.
            .pointerInput(Unit) { detectTapGestures { } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start() },
                    onDragEnd = { end() },
                    onDragCancel = { end() },
                    onDrag = { change, amount ->
                        change.consume()
                        drag(amount.y)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) { Icon(PlanovoIcons.DragHandle, contentDescription = null, tint = n.pencil) }
}

/** Строка статьи: значок в кружке, название, подкатегории и записи карандашом; справа — ручка. */
@Composable
private fun CategoryRow(budget: Budget, c: Category, indent: Boolean, handle: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val n = LocalNotebook.current
    val subs = if (indent) 0 else subsOf(budget, c.id).size
    val used = budget.usage(c.id)
    val details = listOfNotNull(
        subs.takeIf { it > 0 }?.let { "$it ${Words.plural(it, "подкатегория", "подкатегории", "подкатегорий")}" },
        used.takeIf { it > 0 }?.let { "$it ${Words.plural(it, "запись", "записи", "записей")}" },
        if (c.archived) "в архиве" else null,
    ).joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = if (indent) 48.dp else 56.dp)
            .padding(start = if (indent) 42.dp else 0.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CategoryBadge(budget, c.id, size = if (indent) 28.dp else 32.dp)
        Column(Modifier.weight(1f)) {
            Text(
                c.name,
                style = if (indent) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                color = if (c.archived) n.pencil else n.text,
                maxLines = titleLines(),
                overflow = TextOverflow.Ellipsis,
            )
            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall, color = n.pencil)
        }
        handle?.invoke()
    }
}

/** Название (и для нового раздела — тип: доходы или расходы). Пустое — «Готово» неактивна. */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    withKind: Boolean = false,
    onDismiss: () -> Unit,
    onDone: (name: String, income: Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    var income by rememberSaveable { mutableStateOf(false) }
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WriteField(value = name, onValueChange = { name = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (withKind) {
                    ChoiceRow(Modifier.fillMaxWidth()) {
                        ChoiceWord(selected = !income, onClick = { income = false }) { Text("Расходы") }
                        ChoiceWord(selected = income, onClick = { income = true }) { Text("Доходы") }
                    }
                }
            }
        },
        confirmButton = { PenButton(onClick = { onDone(name, income) }, enabled = name.isNotBlank()) { Text("Готово") } },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Порядок статей (ТЗ 5.5: «поменять порядок перетаскиванием»): тянуть за ручку или стрелками. */
@Composable
private fun ReorderDialog(budget: Budget, items: List<Category>, onDismiss: () -> Unit, onDone: (List<Long>) -> Unit) {
    var order by remember { mutableStateOf(items.map { it.id }) }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 56.dp.toPx() }
    fun move(from: Int, to: Int) {
        if (to !in order.indices || from == to) return
        order = order.toMutableList().apply { add(to, removeAt(from)) }
    }
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text("Порядок") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                order.forEachIndexed { index, id ->
                    key(id) {
                        val c = budget.category(id)
                        val isDragged = dragging == id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .zIndex(if (isDragged) 1f else 0f)
                                .graphicsLayer { translationY = if (isDragged) offset else 0f }
                                .background(if (isDragged) LocalNotebook.current.highlight else Color.Transparent, RoundedCornerShape(4.dp)),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CategoryBadge(budget, id, size = 28.dp)
                            Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            IconButton(onClick = { move(index, index - 1) }, enabled = index > 0, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Выше", tint = LocalNotebook.current.ink)
                            }
                            IconButton(onClick = { move(index, index + 1) }, enabled = index < order.lastIndex, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Ниже", tint = LocalNotebook.current.ink)
                            }
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .semantics { contentDescription = "Перетащить" }
                                    .pointerInput(id) {
                                        detectDragGestures(
                                            onDragStart = { dragging = id; offset = 0f },
                                            onDragEnd = { dragging = null; offset = 0f },
                                            onDragCancel = { dragging = null; offset = 0f },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                offset += amount.y
                                                val current = order.indexOf(id)
                                                if (offset > rowPx / 2 && current < order.lastIndex) {
                                                    move(current, current + 1)
                                                    offset -= rowPx
                                                } else if (offset < -rowPx / 2 && current > 0) {
                                                    move(current, current - 1)
                                                    offset += rowPx
                                                }
                                            },
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) { Icon(PlanovoIcons.DragHandle, contentDescription = null, tint = LocalNotebook.current.pencil) }
                        }
                    }
                }
            }
        },
        confirmButton = { PenButton(onClick = { onDone(order) }) { Text("Готово") } },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Шторка статьи: название, иконка, цвет; подкатегории, перенос, архив, удаление. */
@Composable
fun CategorySheet(draft: CategoryDraft, budget: Budget, editor: Editor) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperSheet(onDismissRequest = editor::closeCategory, sheetState = sheet) {
        CategoryEditorContent(draft, budget, editor)
    }
}

/** Что спрашиваем в шторке статьи. */
private enum class SheetAsk { NEW_SUB, REORDER_SUBS, MOVE_SECTION, DELETE }

/**
 * Статья (ТЗ дизайна 7): лист с полями; 66 значков стоят по клеткам 48 dp, 12 цветов — квадратиками,
 * выбранное обведено овалом от руки; подкатегории, перенос, архив и удаление ниже.
 */
@Composable
fun CategoryEditorContent(draft: CategoryDraft, budget: Budget, editor: Editor) {
    val c = budget.categories.firstOrNull { it.id == draft.id } ?: return
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val palette = semantic.categories
    val isTop = c.parentId == null
    val subs = if (isTop) subsOf(budget, c.id) else emptyList()
    val used = budget.usage(c.id)
    var ask by rememberSaveable { mutableStateOf<SheetAsk?>(null) }
    val edit: ((CategoryDraft) -> CategoryDraft) -> Unit = editor::editCategoryDraft
    val scroll = rememberScrollState()

    // Как будет выглядеть значок с выбранными иконкой и цветом.
    // «Авто» — цвет из палитры по номеру статьи; у подкатегории цвет всегда как у её статьи.
    val autoColor = palette[(((c.id % palette.size) + palette.size) % palette.size).toInt()]
    val previewColor = if (!isTop) categoryColor(budget, c.id) else draft.color?.let { Color(it) } ?: autoColor
    val previewIcon = (draft.icon ?: CategoryIcons.defaultFor(draft.name) ?: c.parentId?.let { budget.iconOf(it) })?.let { CategoryIcons.vector(it) }

    Column(
        Modifier.fillMaxWidth().paper(rememberPaper(scroll)).verticalScroll(scroll).sheetText().padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (previewIcon != null) IconBadge(previewIcon, previewColor, 48.dp) else LetterBadge(initialOf(draft.name), previewColor, 48.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    if (isTop) "Статья" else "Подкатегория · ${budget.category(c.parentId!!).name}",
                    style = MaterialTheme.typography.titleLarge,
                    color = n.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(budget.section(c.sectionId).name, style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            }
        }
        WriteField(
            value = draft.name,
            onValueChange = { v -> edit { it.copy(name = v) } },
            label = { Text("Название") },
            isError = draft.name.isBlank(),
            supportingText = if (draft.name.isBlank()) { { Text("Название не может быть пустым") } } else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text("Значок", style = MaterialTheme.typography.labelLarge, color = n.pencil)
        CellGrid {
            Cell(selected = draft.icon == null, label = "Значок по названию", onClick = { edit { it.copy(icon = null) } }) {
                Text("авто", style = MaterialTheme.typography.labelMedium.hand(1.15f), color = if (draft.icon == null) n.ink else n.pencil, maxLines = 1, softWrap = false)
            }
            CategoryIcons.all.forEach { icon ->
                val selected = draft.icon == icon.name
                Cell(selected = selected, label = icon.label, onClick = { edit { it.copy(icon = icon.name) } }) {
                    CategoryIcons.vector(icon.name)?.let { Icon(it, contentDescription = null, tint = if (selected) n.ink else n.text, modifier = Modifier.size(22.dp)) }
                }
            }
        }

        Text(if (isTop) "Цвет" else "Цвет — как у статьи «${budget.category(c.parentId!!).name}»", style = MaterialTheme.typography.labelLarge, color = n.pencil)
        if (isTop) CellGrid {
            Cell(selected = draft.color == null, label = "Цвет по умолчанию", onClick = { edit { it.copy(color = null) } }) {
                Text("авто", style = MaterialTheme.typography.labelMedium.hand(1.15f), color = if (draft.color == null) n.ink else n.pencil, maxLines = 1, softWrap = false)
            }
            palette.forEachIndexed { i, color ->
                val argb = color.toArgb().toLong() and 0xFFFFFFFFL
                Cell(selected = draft.color == argb, label = "цвет ${i + 1}", onClick = { edit { it.copy(color = argb) } }) {
                    Box(Modifier.size(24.dp).background(color, RoundedCornerShape(2.dp)))
                }
            }
        }

        // Что сохранится — прямо над «Сохранить»: значок с выбранными иконкой и цветом и название (оно — далеко вверху).
        if (draft.name.isNotBlank()) {
            SaveLine("${draft.name.trim()} · ${budget.section(c.sectionId).name}", leading = {
                if (previewIcon != null) IconBadge(previewIcon, previewColor, 28.dp) else LetterBadge(initialOf(draft.name), previewColor, 28.dp)
            })
        }
        InkButton(onClick = editor::saveCategory, enabled = draft.name.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Сохранить") }

        if (isTop) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text("Подкатегории", style = MaterialTheme.typography.titleLarge, color = n.ink, modifier = Modifier.weight(1f).semantics { heading() })
                if (subs.size > 1) PenButton(onClick = { ask = SheetAsk.REORDER_SUBS }) { Text("Порядок") }
                PenButton(onClick = { ask = SheetAsk.NEW_SUB }) { Text("Добавить") }
            }
            if (subs.isEmpty()) {
                Text("Нет. Например, у «Еды» — «Кофе» и «Обеды».", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            }
            subs.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().clickable { editor.openCategory(s.id, budget) }.heightIn(min = 48.dp).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CategoryBadge(budget, s.id, size = 28.dp)
                    Text(s.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
            }
        }

        if (isTop && budget.sectionsForMove(c.id).isNotEmpty()) {
            OutlineButton(onClick = { ask = SheetAsk.MOVE_SECTION }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Перенести в другой раздел") }
        }
        OutlineButton(
            onClick = {
                editor.closeCategory()
                editor.apply(if (c.archived) "Возвращена из архива" else "Убрана в архив", null) { setArchived(c.id, !c.archived) }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (c.archived) "Вернуть из архива" else "Убрать в архив") }
        Text(
            if (c.archived) "Сейчас статья не предлагается при вводе; её операции на месте."
            else "В архиве статья не предлагается при вводе, а её операции остаются.",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
        OutlineButton(
            onClick = {
                if (used == 0) {
                    editor.closeCategory()
                    editor.apply("Статья удалена", null) { deleteCategory(c.id, null) }
                } else {
                    ask = SheetAsk.DELETE
                }
            },
            colors = InkButtons.outline(semantic.critical),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Удалить") }
    }

    when (ask) {
        SheetAsk.NEW_SUB -> NameDialog("Подкатегория · ${c.name}", "", onDismiss = { ask = null }) { name, _ ->
            ask = null
            editor.apply("Подкатегория добавлена", null) { addCategory(c.sectionId, name, parentId = c.id) }
        }
        SheetAsk.REORDER_SUBS -> ReorderDialog(budget, subs, onDismiss = { ask = null }) { ids ->
            ask = null
            editor.apply("Порядок изменён", null) { reorderCategories(ids) }
        }
        SheetAsk.MOVE_SECTION -> ChoiceDialog(
            title = "Перенести «${c.name}»",
            text = "Вместе с подкатегориями. Можно только в раздел того же типа — иначе операции сменили бы знак.",
            choices = budget.sectionsForMove(c.id).map { s ->
                Choice(s.name) {
                    ask = null
                    editor.closeCategory()
                    editor.apply("Перенесена в «${s.name}»", null) { moveCategory(c.id, s.id) }
                }
            },
            onDismiss = { ask = null },
        )
        SheetAsk.DELETE -> MoveTargetDialog(budget, c, used, onDismiss = { ask = null }) { target ->
            ask = null
            editor.closeCategory()
            editor.apply("Статья удалена, записи перенесены в «${budget.category(target).name}»", null) { deleteCategory(c.id, target) }
        }
        null -> Unit
    }
}

/** Сетка клеток 48 dp, разлинованная карандашом, как клетка тетради: значки и цвета статьи. */
@Composable
private fun CellGrid(content: @Composable () -> Unit) {
    val line = LocalNotebook.current.pencil.copy(alpha = 0.35f)
    FlowRow(
        Modifier.drawBehind {
            // Верх и левый край сетки; правые и нижние края рисует каждая клетка.
            val w = 1.dp.toPx()
            val cell = CELL.toPx()
            val full = (size.width / cell).toInt() * cell
            drawLine(line, Offset(0f, w / 2f), Offset(full, w / 2f), w)
            drawLine(line, Offset(w / 2f, 0f), Offset(w / 2f, size.height), w)
        },
    ) { content() }
}

private val CELL = 48.dp

/** Клетка выбора: значок или цвет; выбранное обведено овалом от руки чернилами, TalkBack — «выбрано». */
@Composable
private fun Cell(selected: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val n = LocalNotebook.current
    val line = n.pencil.copy(alpha = 0.35f)
    val seed = label.hashCode()
    Box(
        Modifier
            .size(CELL)
            .drawBehind {
                val w = 1.dp.toPx()
                drawLine(line, Offset(size.width - w / 2f, 0f), Offset(size.width - w / 2f, size.height), w)
                drawLine(line, Offset(0f, size.height - w / 2f), Offset(size.width, size.height - w / 2f), w)
            }
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .selectedWords(selected)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.handCircled(selected, n.ink, seed).padding(5.dp), contentAlignment = Alignment.Center) { content() }
    }
}

/** Удаление статьи с записями (ТЗ 5.5): куда перенести её операции. */
@Composable
private fun MoveTargetDialog(budget: Budget, c: Category, used: Int, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val targets = budget.moveTargets(c.id).sortedWith(compareBy({ budget.section(it.sectionId).order }, { it.parentId ?: it.id }, { it.parentId != null }, { it.order }))
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить «${c.name}»") },
        text = {
            Column {
                Text("У статьи $used ${Words.plural(used, "запись", "записи", "записей")} (регулярные, разовые, покупки). Куда их перенести?")
                LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                    items(targets, key = { it.id }) { t ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(t.id) }.padding(start = if (t.parentId != null) 32.dp else 0.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CategoryBadge(budget, t.id, size = 28.dp)
                            Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text("Или «Убрать в архив» — тогда записи останутся на месте.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
