@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.edit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.PlanMatch
import com.akenory.planovo.core.calc.PlanMatchKind
import com.akenory.planovo.core.calc.frequentCategories
import com.akenory.planovo.core.calc.lastCheck
import com.akenory.planovo.core.calc.nameOf
import com.akenory.planovo.core.calc.planMatch
import com.akenory.planovo.core.calc.subcategories
import com.akenory.planovo.core.calc.topCategories
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.ActionChip
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.theme.LocalSemanticColors
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.PaperSheet
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import com.akenory.planovo.ui.components.largeFont
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import com.akenory.planovo.ui.components.rememberStillPaper
import com.akenory.planovo.ui.components.SaveLine
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity

/** Шторка быстрого добавления (ТЗ 5.2) по кнопке «+». */
@Composable
fun QuickAddSheet(
    draft: QuickAddDraft,
    forecast: Forecast,
    onChange: ((QuickAddDraft) -> QuickAddDraft) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    /** «Выписка банка» — разбор выписки вместо ручного ввода (этап 16); null — кнопки нет. */
    onStatement: (() -> Unit)? = null,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        QuickAddContent(draft, forecast, onChange, onSave, onStatement)
    }
}

/** Содержимое шторки — отдельно, чтобы его можно было нарисовать в снимке экрана. */
@Composable
fun QuickAddContent(
    draft: QuickAddDraft,
    forecast: Forecast,
    onChange: ((QuickAddDraft) -> QuickAddDraft) -> Unit,
    onSave: () -> Unit,
    onStatement: (() -> Unit)? = null,
) {
    val budget = forecast.budget
    val today = forecast.today
    val kind = if (draft.income) SectionKind.INCOME else SectionKind.EXPENSE
    var pickingCategory by rememberSaveable { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val semantic = LocalSemanticColors.current
    val date = draft.date ?: today
    val yesterday = today.plusDays(-1)

    val n = LocalNotebook.current
    val onKey: (Char) -> Unit = { key -> onChange { it.copy(amount = AmountInput.press(it.amount, key)) } }
    // Открыта системная клавиатура (пишут заметку) — своя не нужна, низ шторки становится невысоким.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    // Шторка — лист в клетку с полями (ТЗ дизайна 6). Сверху — что за операция (прокручивается),
    // снизу закреплено: набранная сумма — прямо над клавиатурой, что сохранится — прямо над «Сохранить».
    // Иначе при крупном шрифте сумма уезжала вверх и не было видно, что набираешь и что сохраняешь.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Низ закрепляем, только когда хватает высоты (в альбомной ориентации всё прокручивается одним листом).
        // Пока открыта системная клавиатура (заметка), своей клавиатуры нет — низ невысокий.
        val pinned = maxHeight != Dp.Infinity && (imeVisible || maxHeight >= 560.dp)
        val scroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (pinned) Modifier else Modifier.paper(rememberPaper(scroll)).verticalScroll(scroll)),
        ) {
            Column(
                Modifier
                    .then(if (pinned) Modifier.weight(1f, fill = false).paper(rememberPaper(scroll)).verticalScroll(scroll) else Modifier)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ChoiceRow(Modifier.fillMaxWidth()) {
                    ChoiceWord(
                        selected = !draft.income,
                        onClick = { onChange { it.copy(income = false, categoryId = null, subcategoryId = null) } },
                    ) { Text("Расход") }
                    ChoiceWord(
                        selected = draft.income,
                        onClick = { onChange { it.copy(income = true, categoryId = null, subcategoryId = null) } },
                    ) { Text("Доход") }
                }
                if (onStatement != null) {
                    PenButton(onClick = onStatement) { Text("Много трат? Загрузите выписку банка →") }
                }

                // Статьи: 7 частых за 30 дней и «Все».
                val frequent = remember(forecast, kind) { forecast.frequentCategories(kind) }
                val selected = draft.categoryId?.let { id -> budget.categories.firstOrNull { it.id == id } }
                val chips = if (selected != null && frequent.none { it.id == selected.id }) listOf(selected) + frequent.take(6) else frequent
                Text("Статья", style = MaterialTheme.typography.labelLarge, color = n.pencil)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    chips.forEach { c ->
                        CategoryChip(budget, c, selected = c.id == draft.categoryId) {
                            onChange { it.copy(categoryId = c.id, subcategoryId = null) }
                        }
                    }
                    ActionChip(onClick = { pickingCategory = true }) { Text("Все…") }
                }
                draft.categoryId?.let { parent ->
                    val subs = budget.subcategories(parent)
                    if (subs.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NoteChip(
                                selected = draft.subcategoryId == null,
                                onClick = { onChange { it.copy(subcategoryId = null) } },
                                label = { Text("без подкатегории") },
                            )
                            subs.forEach { s ->
                                NoteChip(
                                    selected = draft.subcategoryId == s.id,
                                    onClick = { onChange { it.copy(subcategoryId = s.id) } },
                                    label = { Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    }
                }

                // Сверка, которая уже включает этот день.
                val anchor = budget.adjustments.filter { it.date >= date }.minByOrNull { it.date }
                val match = remember(forecast, draft.categoryId, draft.subcategoryId, date, draft.amount) { forecast.matchOf(draft) }
                // Бюджет сверенного дня не спрашиваем: трата уже в остатке.
                if (match != null && (match.kind != PlanMatchKind.BUDGET || anchor == null)) {
                    PlanQuestion(forecast, match, draft) { yes -> onChange { it.copy(planned = yes, plannedFor = OpRef.of(match.operation)) } }
                }

                // Дата: «Сегодня» по умолчанию, «Вчера», календарь. Будущая — план, сегодня и раньше — факт.
                Text("Дата", style = MaterialTheme.typography.labelLarge, color = n.pencil)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NoteChip(selected = date == today, onClick = { onChange { it.copy(date = null) } }, label = { Text("Сегодня") })
                    NoteChip(selected = date == yesterday, onClick = { onChange { it.copy(date = yesterday) } }, label = { Text("Вчера") })
                    val other = date != today && date != yesterday
                    NoteChip(
                        selected = other,
                        onClick = { pickingDate = true },
                        leadingIcon = { Icon(Icons.Filled.DateRange, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text(if (other) Words.weekdayDate(date, today) else "Другая") },
                    )
                }
                if (date > today) Text("Будущая дата — запишется в план", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                // День уже сверен с банком — трата в той сумме: предупреждение — листочек с оранжевой рамкой (ТЗ дизайна 6).
                if (anchor != null) {
                    Sticky(Modifier.fillMaxWidth(), border = semantic.warning, fill = semantic.warningContainer) {
                        Text(
                            "Остаток на ${Words.short(anchor.date)} сверен с банком — " +
                                (if (draft.income) "это поступление в нём уже учтено." else "эта трата в нём уже учтена."),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else if (date == today && forecast.lastCheck().let { it.isAdjustment && it.date == today }) {
                    Text(
                        "Сегодня уже сверялись. Если это было до сверки, выберите «Вчера» — иначе посчитается дважды.",
                        style = MaterialTheme.typography.bodySmall,
                        color = n.pencil,
                    )
                }

                WriteField(
                    value = draft.note,
                    onValueChange = { v -> onChange { it.copy(note = v) } },
                    label = { Text("Заметка — необязательно") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Закреплённый низ: свой фон, сверху — тонкая черта (верх листа под ней прокручивается).
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (pinned) Modifier.paper(rememberStillPaper()) else Modifier)
                    .drawBehind { drawLine(n.grid, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val clear = { onChange { it.copy(amount = "") } }
                AmountDisplay(
                    text = draft.amount,
                    color = if (draft.income) semantic.good else MaterialTheme.colorScheme.onSurface,
                    onKey = onKey,
                    onClear = clear,
                    backspace = false,
                )
                SaveSummary(forecast, draft, date)
                // «Сохранить» — высокая «✓» на клавиатуре; пока открыта клавиатура телефона (заметка) — кнопкой.
                if (!imeVisible) {
                    AmountKeypad(onKey = onKey, onClear = clear, onDone = onSave, doneEnabled = draft.canSave)
                } else {
                    InkButton(onClick = onSave, enabled = draft.canSave, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Сохранить")
                    }
                }
            }
        }
    }

    if (pickingCategory) {
        CategoryPickerDialog(
            budget = budget,
            kind = kind,
            onPick = { root, sub ->
                pickingCategory = false
                onChange { it.copy(categoryId = root, subcategoryId = sub) }
            },
            onDismiss = { pickingCategory = false },
        )
    }
    if (pickingDate) {
        PickDateDialog(
            initial = date,
            first = minOf(forecast.startDate, yesterday),
            last = forecast.horizonEnd,
            confirmText = "Выбрать",
            onPick = { d ->
                pickingDate = false
                onChange { it.copy(date = if (d == today) null else d) }
            },
            onDismiss = { pickingDate = false },
        )
    }
}

/** Что в плане похоже на то, что вносят; null — ничего (или статья ещё не выбрана). */
private fun Forecast.matchOf(draft: QuickAddDraft): PlanMatch? =
    (draft.subcategoryId ?: draft.categoryId)?.let { planMatch(draft.date ?: today, draft.total?.takeIf { sum -> sum > Money.ZERO }, it) }

/**
 * «Это по плану?» (этап 25): трата, которая уже есть в плане, не должна вычесться дважды. Платёж отметится на сумму по
 * факту; бюджет на период уменьшится сам — о нём только строка; про уже отмеченный спрашиваем, входит ли трата в него.
 */
@Composable
private fun PlanQuestion(forecast: Forecast, match: PlanMatch, draft: QuickAddDraft, onAnswer: (Boolean) -> Unit) {
    val n = LocalNotebook.current
    val op = match.operation
    val name = "«${forecast.budget.nameOf(op)}»"
    val yes = draft.isPlanned(match)
    val amount = draft.total?.takeIf { it > Money.ZERO }
    val small = MaterialTheme.typography.bodySmall
    val envelope = op.envelope
    val until = envelope?.let { if (it.from == it.to) "на ${Words.relativeDay(it.to, forecast.today)}" else "до ${Words.dayMonth(it.to)}" }.orEmpty()
    when (match.kind) {
        PlanMatchKind.PAYMENT -> Column {
            Text("Это $name из плана — ${moneyText(op.amount)}, ${Words.dayMonth(op.date)}?", style = MaterialTheme.typography.bodyLarge, color = n.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NoteChip(selected = yes, onClick = { onAnswer(true) }, label = { Text("Да, по плану") })
                NoteChip(selected = !yes, onClick = { onAnswer(false) }, label = { Text("Нет, отдельно") })
            }
            if (yes && amount != null && amount != op.amount) {
                Text("Запишем ${moneyText(amount)} вместо ${moneyText(op.amount)}.", style = small, color = n.pencil)
            }
        }
        PlanMatchKind.BUDGET -> {
            val rest = envelope?.rest ?: op.amount
            Column {
                Text(
                    when {
                        rest == Money.ZERO -> "Бюджет $name $until уже потрачен."
                        !yes -> "Отдельно от бюджета $name."
                        amount == null -> "Из бюджета $name: осталось ${moneyText(rest)} $until."
                        amount > rest -> "Из бюджета $name $until — на ${moneyText(amount - rest)} больше, чем осталось."
                        else -> "Из бюджета $name: останется ${moneyText(rest - amount)} $until."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = n.text,
                )
                if (rest > Money.ZERO) {
                    PenButton(onClick = { onAnswer(!yes) }) { Text(if (yes) "Считать отдельно" else "Взять из бюджета") }
                }
            }
        }
        PlanMatchKind.MARKED -> Column {
            Text("$name $until уже отмечено: ${moneyText(op.amount)}. Эта трата —", style = MaterialTheme.typography.bodyLarge, color = n.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NoteChip(selected = !yes, onClick = { onAnswer(false) }, label = { Text("сверх этого") })
                NoteChip(selected = yes, onClick = { onAnswer(true) }, label = { Text("входит сюда") })
            }
        }
    }
}

/**
 * Что сохранится — прямо над «Сохранить»: значок и статья, день («сегодня», «вчера», «пт 16 окт»), будущая — «в план».
 * Не хватает суммы или статьи — об этом здесь же.
 */
@Composable
private fun SaveSummary(forecast: Forecast, draft: QuickAddDraft, date: LocalDate) {
    val budget = forecast.budget
    val today = forecast.today
    val n = LocalNotebook.current
    val problem = when {
        draft.amount.isNotEmpty() && draft.total?.let { it.kopecks > 0 } != true -> "Сумма должна быть больше нуля"
        draft.categoryId == null -> "Выберите статью"
        else -> null
    }
    val category = draft.categoryId?.let { id -> budget.categories.firstOrNull { it.id == id } }
    if (problem != null || category == null) {
        SaveLine(problem ?: "Выберите статью", color = n.pencil)
        return
    }
    val sub = draft.subcategoryId?.let { id -> budget.categories.firstOrNull { it.id == id } }
    val words = buildList {
        add(category.name + (sub?.let { " · ${it.name}" } ?: ""))
        add(Words.relativeDay(date, today))
        if (date > today) add("в план")
        if (forecast.matchOf(draft)?.let { it.kind == PlanMatchKind.PAYMENT && draft.isPlanned(it) } == true) add("по плану")
    }.joinToString(" · ")
    SaveLine(words, leading = { CategoryBadge(budget, category.id, size = 24.dp) })
}

/** Чип статьи со значком «цветным карандашом» 24 dp (ТЗ дизайна 7); у выбранного значок — на белом кружке. */
@Composable
internal fun CategoryChip(budget: Budget, category: Category, selected: Boolean, onClick: () -> Unit) {
    val sheet = LocalNotebook.current.sheet
    val large = largeFont()
    NoteChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = {
            Box(
                Modifier.size(26.dp).background(if (selected) sheet else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { CategoryBadge(budget, category.id, size = 24.dp) }
        },
        // При крупном шрифте название не режем до «Подписки и с…» — переносим на вторую строку.
        label = {
            if (large) {
                Text(category.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                Text(category.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
            }
        },
    )
}

/** Полный список статей с поиском (ТЗ 5.2: «Все»); у статьи с подкатегориями — они ниже. Окно — листочек. */
@Composable
fun CategoryPickerDialog(
    budget: Budget,
    kind: SectionKind,
    onPick: (root: Long, sub: Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CategoryPickerContent(budget, kind, onPick, Modifier.fillMaxWidth(0.92f).widthIn(max = 560.dp).fillMaxHeight(0.85f))
    }
}

/** Содержимое выбора статьи — плитка; отдельно, чтобы нарисовать в снимке. */
@Composable
fun CategoryPickerContent(budget: Budget, kind: SectionKind, onPick: (root: Long, sub: Long?) -> Unit, modifier: Modifier = Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    val q = query.trim().lowercase()
    val sections = budget.sections.filter { it.kind == kind }.sortedBy { it.order }
    val top = budget.topCategories(kind)
    val n = LocalNotebook.current
    Column(
        modifier
            .background(n.sheet, RoundedCornerShape(28.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Статья", style = MaterialTheme.typography.titleLarge, color = n.text)
        WriteField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Поиск") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(Modifier.fillMaxWidth()) {
            sections.forEach { section ->
                val inSection = top.filter { it.sectionId == section.id }.mapNotNull { c ->
                    val subs = budget.subcategories(c.id)
                    val own = q.isEmpty() || c.name.lowercase().contains(q)
                    val matching = if (own) subs else subs.filter { it.name.lowercase().contains(q) }
                    if (own || matching.isNotEmpty()) c to matching else null
                }
                if (inSection.isNotEmpty()) {
                    item(key = "s${section.id}") {
                        Text(
                            section.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = n.pencil,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                        )
                    }
                    inSection.forEach { (c, subs) ->
                        item(key = "c${c.id}") { PickRow(budget, c, indent = false) { onPick(c.id, null) } }
                        subs.forEach { s ->
                            item(key = "c${s.id}") { PickRow(budget, s, indent = true) { onPick(c.id, s.id) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(budget: Budget, category: Category, indent: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(start = if (indent) 44.dp else 0.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryBadge(budget, category.id, size = if (indent) 24.dp else 32.dp)
        Text(
            category.name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (indent) FontWeight.Normal else FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
