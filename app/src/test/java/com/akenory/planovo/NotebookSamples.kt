package com.akenory.planovo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.components.InkIconButton
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.PlanovoIcons
import com.akenory.planovo.ui.components.ScreenTitle
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.handCheck
import com.akenory.planovo.ui.components.handCircle
import com.akenory.planovo.ui.components.handCircled
import com.akenory.planovo.ui.components.handCross
import com.akenory.planovo.ui.components.handUnderline
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.hatch
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.IconBadge
import com.akenory.planovo.ui.components.LetterBadge
import com.akenory.planovo.ui.components.CategoryIcons
import com.akenory.planovo.ui.components.NotebookTabBar
import com.akenory.planovo.ui.components.NotebookTabRail
import com.akenory.planovo.ui.components.PlusButton
import com.akenory.planovo.ui.components.NoteSnackbar
import com.akenory.planovo.ui.components.ButtonPair

/**
 * Образцы тетради (шаг 2 редизайна): лист с клеткой и полями, заголовки, пометки на полях, листочки,
 * волна, овал, отметки, штриховка, кружок дна, итоги с чертой и двойной чертой, «ещё N».
 * Только для снимков — в приложении этих экранов нет.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotebookSamples() {
    val notebook = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    PaperColumn {
        ScreenTitle("Образцы", subtitle = "пятница, 9 октября", note = "9.10") {
            InkIconButton(PlanovoIcons.Visibility, contentDescription = "Скрыть суммы", onClick = {})
        }
        Column(Modifier.sheetText().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text("На картах", style = MaterialTheme.typography.bodyMedium, color = notebook.pencil)
                Text(
                    "−171 593 ₽",
                    style = MoneyText.hero,
                    color = semantic.warning,
                    modifier = Modifier.handUnderline(semantic.warning, seed = 1, fraction = 0.9f).padding(bottom = 8.dp),
                )
                Text("в долг по кредиткам", style = MaterialTheme.typography.bodyMedium, color = semantic.warning)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                Sticky(Modifier.weight(1f), tilt = -1f, border = semantic.critical) {
                    Text("Трудный день", style = HandText.note.hand(), color = semantic.critical)
                    Text("−213 783 ₽", style = MoneyText.big, color = semantic.critical)
                    Text("9 дек 2026 · через 62 дня", style = MaterialTheme.typography.bodySmall, color = notebook.pencil)
                }
                Sticky(Modifier.weight(1f), tilt = 1f) {
                    Text("Сверх плана", style = HandText.note.hand(), color = notebook.ink)
                    Text("нельзя", style = MoneyText.big, color = notebook.text)
                    Text("не хватит до минимума", style = MaterialTheme.typography.bodySmall, color = notebook.pencil)
                }
            }

            SectionTitle("Остаток по дням")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("3 мес", "6 мес", "год", "всё").forEachIndexed { i, label ->
                    val on = i == 1
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) notebook.ink else notebook.pencil,
                        modifier = Modifier.handCircled(on, notebook.ink, seed = i).padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
            Canvas(Modifier.fillMaxWidth().height(96.dp)) {
                val limitY = size.height * 0.62f
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                drawLine(notebook.pencil, Offset(0f, 8.dp.toPx()), Offset(size.width, 8.dp.toPx()), 1.5.dp.toPx(), pathEffect = dash)
                hatch(Rect(0f, limitY, size.width, size.height), semantic.critical.copy(alpha = 0.35f))
                drawLine(semantic.critical, Offset(0f, limitY), Offset(size.width, limitY), 1.5.dp.toPx(), pathEffect = dash)
                handCircle(Offset(size.width * 0.68f, size.height * 0.8f), 7.dp.toPx(), semantic.critical, seed = 3)
            }

            SectionTitle("Отметки")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Mark("план", notebook.ink) {}
                Mark("прошло", notebook.ink) { handCheck(it, notebook.ink, seed = 5) }
                Mark("пропущено", notebook.pencil) { handCross(it, notebook.pencil, seed = 7) }
                Mark("не отмечено", semantic.warning, text = "!")
                Mark("сверка с банком", notebook.ink, text = "≈")
            }

            SectionTitle("Ближайшие 7 дней", trailing = {
                Text("≈ 255 000 ₽ в месяц", style = MoneyText.caption, color = semantic.good)
            })
        }
        MarginRow(note = "9.10") {
            Column {
                Text("Завтра, пятница", style = MaterialTheme.typography.labelLarge, color = notebook.ink, modifier = Modifier.padding(vertical = 12.dp))
                Line("Доходы", "+139 100 ₽", semantic.good)
                Line("Кредиты и ипотеки", "−52 830 ₽", notebook.text)
            }
        }
        MarginRow(note = "14.10") {
            Column {
                Text("Среда", style = MaterialTheme.typography.labelLarge, color = notebook.ink, modifier = Modifier.padding(vertical = 12.dp))
                Line("Подработка и прочее", "+17 500 ₽", semantic.good)
                TotalRow("Остаток на конец дня") { Text("−118 240 ₽", style = MoneyText.list, color = semantic.warning) }
                MoreLink("ещё 7 · −10 450 ₽", onClick = {})
            }
        }
    }
}

@Composable
private fun Line(title: String, amount: String, color: Color) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(amount, style = MoneyText.list, color = color)
    }
}

/** Квадратик-отметка 20 dp с рисунком от руки и подписью. */
@Composable
private fun Mark(label: String, color: Color, text: String? = null, draw: androidx.compose.ui.graphics.drawscope.DrawScope.(Rect) -> Unit = {}) {
    val notebook = LocalNotebook.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(20.dp)
                .background(notebook.sheet, RoundedCornerShape(3.dp))
                .border(1.5.dp, color, RoundedCornerShape(3.dp))
                .drawWithContent {
                    drawContent()
                    this.draw(Rect(Offset.Zero, size))
                },
            contentAlignment = Alignment.Center,
        ) {
            if (text != null) Text(text, style = MaterialTheme.typography.labelMedium, color = color)
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = notebook.pencil, modifier = Modifier.padding(top = 6.dp))
    }
}

/**
 * Образцы шага 3: кнопки, выбор словами, чипы, строки для записи, переключатель, значки статей
 * «цветным карандашом» трёх размеров и буквы. Только для снимков.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControlsSamples() {
    val notebook = LocalNotebook.current
    val palette = LocalSemanticColors.current.categories
    PaperColumn {
        ScreenTitle("Элементы", subtitle = "кнопки, выбор, поля, значки")
        Column(Modifier.sheetText().padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("Кнопки")
            // Пара кнопок — как на экранах: от 150 % друг под другом.
            ButtonPair(
                { m -> InkButton(onClick = {}, modifier = m) { Text("Прошло") } },
                { m -> OutlineButton(onClick = {}, modifier = m) { Text("Перенести") } },
            )
            ButtonPair(
                { m -> OutlineButton(onClick = {}, modifier = m, colors = InkButtons.outline(LocalSemanticColors.current.critical)) { Text("Удалить") } },
                { m -> InkButton(onClick = {}, enabled = false, modifier = m) { Text("Сохранить") } },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PenButton(onClick = {}) { Text("Отменить") }
                PenButton(onClick = {}, colors = InkButtons.danger()) { Text("Удалить всё") }
                PenButton(onClick = {}, enabled = false) { Text("Недоступно") }
            }

            SectionTitle("Выбор")
            ChoiceRow {
                ChoiceWord(selected = true, onClick = {}) { Text("Расход") }
                ChoiceWord(selected = false, onClick = {}) { Text("Доход") }
            }
            ChoiceRow {
                listOf("12 мес", "24 мес", "36 мес").forEachIndexed { i, s -> ChoiceWord(selected = i == 1, onClick = {}) { Text(s) } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NoteChip(selected = true, onClick = {}, label = { Text("Еда домой") })
                NoteChip(selected = false, onClick = {}, label = { Text("Автобус") })
                NoteChip(
                    selected = false,
                    onClick = {},
                    label = { Text("Другая") },
                    leadingIcon = { androidx.compose.material3.Icon(PlanovoIcons.Visibility, contentDescription = null) },
                )
            }

            SectionTitle("Поля")
            WriteField(value = "кофе и булочка", onValueChange = {}, label = { Text("Заметка — необязательно") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            WriteField(value = "", onValueChange = {}, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            WriteField(
                value = "−5",
                onValueChange = {},
                label = { Text("Минимум остатка") },
                suffix = { Text("₽") },
                isError = true,
                supportingText = { Text("Минимум не может быть меньше нуля") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Клетка на фоне", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = true, onCheckedChange = {})
            }

            SectionTitle("Значки статей")
            val icons = listOf("home", "account_balance", "payments", "water_drop", "credit_card", "bolt")
            listOf(24.dp, 32.dp, 40.dp).forEach { size ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    icons.forEachIndexed { i, name ->
                        CategoryIcons.vector(name)?.let { IconBadge(it, palette[(i * 2 + 1) % palette.size], size, seed = i * 13 + 5) }
                    }
                    LetterBadge("О", palette[4], size, seed = 9)
                }
            }
            Text("Цвета статей", style = MaterialTheme.typography.bodySmall, color = notebook.pencil)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                palette.forEachIndexed { i, c ->
                    CategoryIcons.vector(CategoryIcons.all[i * 5 % CategoryIcons.all.size].name)?.let { IconBadge(it, c, 32.dp, seed = i) }
                }
            }
        }
    }
}

/** Рамка приложения: вкладки словами, «+» с плоской тенью и сообщение «Отменить» на листочке. */
@Composable
internal fun FrameSample(wide: Boolean = false) {
    val tabs = listOf("Сегодня", "Лента", "План", "Ещё")
    val message = object : androidx.compose.material3.SnackbarData {
        override val visuals = object : androidx.compose.material3.SnackbarVisuals {
            override val message = "Прошло: Автобус −37 ₽"
            override val actionLabel = "Отменить"
            override val withDismissAction = false
            override val duration = androidx.compose.material3.SnackbarDuration.Indefinite
        }
        override fun performAction() {}
        override fun dismiss() {}
    }
    androidx.compose.material3.Scaffold(
        bottomBar = { if (!wide) NotebookTabBar(tabs, "Сегодня", title = { it }, onSelect = {}) },
        floatingActionButton = { PlusButton(onClick = {}, contentDescription = "Добавить операцию") },
        snackbarHost = { NoteSnackbar(message) },
    ) { padding ->
        Row(Modifier.padding(padding)) {
            if (wide) NotebookTabRail(tabs, "Лента", title = { it }, onSelect = {})
            PaperColumn {
                ScreenTitle("Сегодня", subtitle = "четверг, 8 октября", note = "8.10")
                Column(Modifier.sheetText()) {
                    SectionTitle("Сегодня по плану")
                    Line("Автобус", "−37 ₽", LocalNotebook.current.text)
                }
            }
        }
    }
}
