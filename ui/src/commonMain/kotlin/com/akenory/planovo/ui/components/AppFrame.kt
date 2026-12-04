package com.akenory.planovo.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

/*
 * Рамка приложения «Графита» (этап 22): вкладки-«таблетки» на плитке, салатовая кнопка «+», сообщение
 * «Отменить» тёмной плашкой, шторки и диалоги со скруглением 28 dp.
 */

/**
 * Нижние вкладки: плитка со скруглением, в ней слова; выбранное — салатовая «таблетка» с тёмным текстом,
 * остальные — серым. Высота 64 dp плюс системная полоса жестов.
 */
@Composable
fun <T> NotebookTabBar(tabs: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit) {
    val n = LocalNotebook.current
    Box(
        Modifier
            .fillMaxWidth()
            .background(n.paper)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(n.sheet)
                .padding(6.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEach { t ->
                TabWord(title(t), t == selected, onClick = { onSelect(t) }, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/** Вкладки на развёрнутом Fold — столбиком слева, те же «таблетки». */
@Composable
fun <T> NotebookTabRail(tabs: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    Column(
        modifier
            .fillMaxHeight()
            .width(RailWidth)
            .background(n.paper)
            .padding(horizontal = 10.dp)
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        tabs.forEach { t ->
            TabWord(title(t), t == selected, onClick = { onSelect(t) }, Modifier.fillMaxWidth().height(52.dp))
        }
    }
}

private val RailWidth = 116.dp

/** Вкладка-слово: выбранная — салатовая «таблетка». */
@Composable
private fun TabWord(word: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val n = LocalNotebook.current
    Box(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (selected) n.accent else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .selectedWords(selected),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            word,
            style = MaterialTheme.typography.labelLarge.hand(1.3f),
            color = if (selected) n.onAccent else n.pencil,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

/** Кнопка «+»: салатовый круг 56 dp с тёмным плюсом. */
@Composable
fun PlusButton(onClick: () -> Unit, contentDescription: String, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    Box(
        modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(n.accent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp)) {
            val w = 2.6.dp.toPx()
            val c = size.width / 2f
            drawLine(n.onAccent, Offset(c, size.height * 0.08f), Offset(c, size.height * 0.92f), w, cap = StrokeCap.Round)
            drawLine(n.onAccent, Offset(size.width * 0.08f, c), Offset(size.width * 0.92f, c), w, cap = StrokeCap.Round)
        }
    }
}

/**
 * Сообщение внизу: тёмная плашка (в тёмной теме — светлая) над вкладками, действие («Отменить») — салатовым.
 * TalkBack зачитывает его сам: SnackbarHost объявляет его один раз.
 */
@Composable
fun NoteSnackbar(data: SnackbarData) {
    val colors = MaterialTheme.colorScheme
    // На широком экране плашка не растягивается во всю ширину.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(colors.inverseSurface)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(data.visuals.message, style = MaterialTheme.typography.bodyMedium, color = colors.inverseOnSurface, modifier = Modifier.weight(1f))
            data.visuals.actionLabel?.let { label ->
                PenButton(onClick = { data.performAction() }, colors = InkButtons.pen(colors.inversePrimary)) { Text(label) }
            }
        }
    }
}

/** Фон шторки — цвет фона экрана. */
@Composable
fun SheetPaper(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.paper(rememberStillPaper(), margin = false), content = content)
}

/** Шторка: фон экрана, верхние углы 28 dp, сверху — серая черта-ручка. Параметры — как у ModalBottomSheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaperSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val n = LocalNotebook.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = n.paper,
        contentColor = n.text,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 8.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .background(n.border, RoundedCornerShape(2.dp)),
            )
        },
    ) {
        CompositionLocalProvider(LocalMarginRight provides false) { SheetPaper(content = content) }
    }
}

/** Диалог: плитка со скруглением 28 dp, заголовок жирным. Параметры — как у AlertDialog. */
@Composable
fun NoteDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    val n = LocalNotebook.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        title = title,
        text = text,
        shape = RoundedCornerShape(28.dp),
        containerColor = n.sheet,
        titleContentColor = n.text,
        textContentColor = n.text,
        tonalElevation = 0.dp,
    )
}

/** Кнопка поверх списка («К сегодня»): тёмная «таблетка» (в тёмной теме — светлая), касание не меньше 48 dp. */
@Composable
fun FloatingNote(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(colors.inverseSurface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = colors.inverseOnSurface)
    }
}
