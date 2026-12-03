package com.akenory.planovo.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.currentCompositeKeyHash
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/*
 * Рамка приложения в тетради (ТЗ дизайна 6 и 8): вкладки словами, кнопка «+» с плоской тенью,
 * сообщение «Отменить» на листочке, шторки и диалоги на бумаге.
 */

/**
 * Нижние вкладки (ТЗ дизайна 6): слова Caveat 24 без значков; активная — чернилами и красной волной снизу,
 * остальные — карандашом; сверху — черта 2 dp чернилами. Высота 64 dp плюс системная полоса жестов.
 */
@Composable
fun <T> NotebookTabBar(tabs: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit) {
    val n = LocalNotebook.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(n.paper)
            .drawBehind { drawLine(n.ink, Offset(0f, 1.dp.toPx()), Offset(size.width, 1.dp.toPx()), 2.dp.toPx()) }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .height(64.dp)
            .selectableGroup(),
    ) {
        tabs.forEach { t ->
            TabWord(title(t), t == selected, onClick = { onSelect(t) }, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/**
 * Вкладки на развёрнутом Fold — закладки тетради (замечание Дмитрия к 0.8.1): цветные бумажные язычки торчат
 * из обреза страниц слева, у каждого свой цвет; открытая вкладка выдвинута дальше, гуще и с рамкой чернилами.
 * Справа — обрез тетради: три тонкие черты карандашом, язычки уходят под них.
 */
@Composable
fun <T> NotebookTabRail(tabs: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    val palette = LocalSemanticColors.current.categories
    Column(
        modifier
            .fillMaxHeight()
            .width(RailWidth)
            .background(n.paper)
            .drawWithContent {
                drawContent()
                // Обрез страниц: черты всё бледнее вглубь.
                for (k in 0..2) {
                    val x = size.width - (1 + k * 3).dp.toPx()
                    drawLine(n.pencil.copy(alpha = 0.6f - k * 0.15f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                }
            }
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        tabs.forEachIndexed { i, t ->
            Bookmark(title(t), t == selected, palette[BookmarkColors[i % BookmarkColors.size] % palette.size], onClick = { onSelect(t) })
        }
    }
}

private val RailWidth = 116.dp

/** Цвета закладок — из палитры статей: синий, зелёный, оранжевый, фиолетовый. */
private val BookmarkColors = listOf(0, 2, 4, 6)

/** Закладка: язычок, скруглённый с внешнего края; открытая длиннее и с рамкой чернилами. */
@Composable
private fun Bookmark(word: String, selected: Boolean, color: Color, onClick: () -> Unit) {
    val n = LocalNotebook.current
    val shape = RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)
    Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.CenterEnd) {
        Box(
            Modifier
                .width(if (selected) RailWidth - 6.dp else RailWidth - 22.dp)
                .fillMaxHeight()
                .clip(shape)
                .background(lerp(n.paper, color, if (selected) 0.38f else 0.2f))
                .border(if (selected) 1.5.dp else 1.dp, if (selected) n.ink else color.copy(alpha = 0.6f), shape)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .selectedWords(selected)
                .padding(start = 6.dp, end = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                word,
                style = HandText.note.hand(1f),
                color = if (selected) n.ink else n.text,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Вкладка-слово; под активной — красная волна (место под волну есть всегда, слова не прыгают). */
@Composable
private fun TabWord(word: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val n = LocalNotebook.current
    val seed = currentCompositeKeyHash
    Box(
        modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick).selectedWords(selected),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                word,
                style = HandText.note.hand(),
                color = if (selected) n.ink else n.pencil,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
            if (selected) {
                HandWave(LocalSemanticColors.current.critical, Modifier.width(56.dp).height(8.dp), seed)
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/**
 * Кнопка «+» (ТЗ дизайна 6): белый круг 56 dp, обводка 2 dp чернилами, плоская «тень» — такой же круг
 * чернилами, сдвинутый на 3 dp вправо-вниз.
 */
@Composable
fun PlusButton(onClick: () -> Unit, contentDescription: String, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    Box(modifier.size(59.dp)) {
        Box(Modifier.offset(3.dp, 3.dp).size(56.dp).background(n.ink, CircleShape))
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(n.sheet)
                .border(2.dp, n.ink, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(24.dp)) {
                val w = 2.4.dp.toPx()
                val c = size.width / 2f
                drawLine(n.ink, Offset(c, size.height * 0.12f), Offset(c, size.height * 0.88f), w, cap = StrokeCap.Round)
                drawLine(n.ink, Offset(size.width * 0.12f, c), Offset(size.width * 0.88f, c), w, cap = StrokeCap.Round)
            }
        }
    }
}

/**
 * Сообщение внизу (ТЗ дизайна 6): листочек с наклоном −1° над вкладками, действие («Отменить») —
 * подчёркнутым словом. TalkBack зачитывает его сам: SnackbarHost объявляет его один раз.
 */
@Composable
fun NoteSnackbar(data: SnackbarData) {
    // На широком экране листочек не растягивается во всю ширину.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Sticky(
            Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
            tilt = -1f,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(data.visuals.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                data.visuals.actionLabel?.let { label ->
                    PenButton(onClick = { data.performAction() }) { Text(label) }
                }
            }
        }
    }
}

/** Лист шторки: бумага в клетку под содержимым (поля появятся, когда шторки разложат по полям). */
@Composable
fun SheetPaper(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.paper(rememberStillPaper(), margin = false), content = content)
}

/**
 * Шторка (ТЗ дизайна 6): лист бумаги с клеткой, верхние углы 12 dp, сверху — короткая черта-ручка.
 * Параметры — как у ModalBottomSheet.
 */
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
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = n.paper,
        contentColor = n.text,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 3.dp)
                    .background(n.pencil, RoundedCornerShape(2.dp)),
            )
        },
    ) {
        // Шторка — свой лист поверх разворота: поля, как обычно, слева.
        CompositionLocalProvider(LocalMarginRight provides false) { SheetPaper(content = content) }
    }
}

/**
 * Диалог (ТЗ дизайна 6): белый листочек с рамкой чернилами, углы 4 dp, заголовок Caveat 28.
 * Параметры — как у AlertDialog.
 */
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
    val shape = RoundedCornerShape(4.dp)
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier.border(1.5.dp, n.ink, shape),
        dismissButton = dismissButton,
        title = title,
        text = text,
        shape = shape,
        containerColor = n.sheet,
        titleContentColor = n.ink,
        textContentColor = n.text,
        tonalElevation = 0.dp,
    )
}

/** Кнопка поверх списка («К сегодня»): листочек с рамкой чернилами, касание не меньше 48 dp. */
@Composable
fun FloatingNote(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(n.sheet)
            .border(1.5.dp, n.ink, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = n.ink)
    }
}
