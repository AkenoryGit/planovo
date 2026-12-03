package com.akenory.planovo.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalPaperGrid
import com.akenory.planovo.ui.theme.NotebookColors
import kotlin.math.floor
import androidx.compose.ui.composed

/** Размеры листа (ТЗ дизайна 5): всё стоит на клетке 24 dp. */
object Sheet {
    /** Клетка. */
    val Cell = 24.dp
    /** От края листа до красной линии полей. */
    val Margin = 48.dp
    /** Толщина линии полей. */
    val MarginLine = 2.dp
    /** Начало текста: поля и полклетки. */
    val TextStart = 60.dp
    /** Правый отступ: к нему прижаты суммы. */
    val End = 16.dp
    /** На широком экране лист не растягивается шире. */
    val MaxWidth = 640.dp
}

/**
 * Как сдвинута клетка листа: [scroll] — на сколько пикселей прокручен текст (клетка едет вместе с ним),
 * [origin] — где лист на экране (от него считают «заплатки» — закреплённую шапку месяца).
 */
@Stable
class PaperState internal constructor(internal val scroll: () -> Float) {
    internal var origin by mutableStateOf(Offset.Zero)
    /** Ширина листа — от неё «заплатки» считают линию полей у правого края. */
    internal var width by mutableStateOf(0f)
}

/**
 * Поля справа: правая страница разворота на Fold — как в настоящей тетради, поля у внешнего края
 * (замечание Дмитрия к 0.8.1). Ставит [Spread]; шторки возвращают поля налево.
 */
val LocalMarginRight = compositionLocalOf { false }

/** Лист под [ScrollState]: клетка сдвигается на прокрутку. */
@Composable
fun rememberPaper(scroll: ScrollState): PaperState = remember(scroll) { PaperState { scroll.value.toFloat() } }

/** Лист под списком: клетка сдвигается ровно на столько, на сколько уехали строки. */
@Composable
fun rememberPaper(list: LazyListState): PaperState = remember(list) { PaperState(LazyScroll(list)::offset) }

/** Лист без прокрутки. */
@Composable
fun rememberStillPaper(): PaperState = remember { PaperState { 0f } }

/** Лист, на котором лежит содержимое: нужен «заплаткам» ([paperPatch]). */
val LocalPaper = compositionLocalOf<PaperState?> { null }

/**
 * Фон листа: бумага, клетка 24 dp (если включена настройкой) и красная линия полей.
 * Ставится на сам прокручиваемый контейнер (до `verticalScroll`, на `LazyColumn`): лист — во всю
 * высоту экрана, а клетка сдвигается на прокрутку [state]. TalkBack фон не видит.
 */
@Composable
fun Modifier.paper(state: PaperState, margin: Boolean = true): Modifier {
    val colors = LocalNotebook.current
    val grid = LocalPaperGrid.current
    val right = LocalMarginRight.current
    return this
        .onGloballyPositioned {
            state.origin = it.positionInWindow()
            state.width = it.size.width.toFloat()
        }
        .drawBehind { drawPaper(colors, grid, dy = state.scroll(), dx = 0f, margin = margin, marginRight = right, sheetWidth = size.width) }
}

/**
 * Непрозрачный кусок того же листа — для закреплённой шапки месяца и строк, под которыми есть что прятать:
 * клетка и поля совпадают с листом [LocalPaper] под ним. Без листа — просто бумага.
 */
@Composable
fun Modifier.paperPatch(margin: Boolean = true): Modifier {
    val colors = LocalNotebook.current
    val grid = LocalPaperGrid.current
    val sheet = LocalPaper.current ?: return drawBehind { drawRect(colors.paper) }
    val right = LocalMarginRight.current
    val at = remember { PatchPosition() }
    return this
        .onGloballyPositioned { at.value = it.positionInWindow() }
        .drawBehind {
            val rel = at.value - sheet.origin
            drawPaper(colors, grid, dy = sheet.scroll() + rel.y, dx = rel.x, margin = margin, marginRight = right, sheetWidth = sheet.width)
        }
}

@Stable
private class PatchPosition {
    var value by mutableStateOf(Offset.Zero)
}

/**
 * Страница тетради с прокруткой: бумага во всю высоту, клетка движется вместе с текстом.
 * Содержимое занимает всю ширину листа — строки сами отступают на поля ([MarginRow], [sheetText]).
 */
@Composable
fun PaperColumn(
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    maxWidth: Dp = Sheet.MaxWidth,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val paper = rememberPaper(scroll)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        CompositionLocalProvider(LocalPaper provides paper) {
            Column(
                Modifier
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .paper(paper)
                    .verticalScroll(scroll),
                verticalArrangement = verticalArrangement,
                content = content,
            )
        }
    }
}

/** Отступы текста на листе: со стороны полей — поля и полклетки (60 dp), с другой — 16 dp. */
fun Modifier.sheetText(): Modifier = composed {
    if (LocalMarginRight.current) padding(start = Sheet.End, end = Sheet.TextStart) else padding(start = Sheet.TextStart, end = Sheet.End)
}

/**
 * Рисует лист: [dy] — сдвиг клетки по вертикали (прокрутка), [dx] — по горизонтали (заплатка не у края листа).
 * Линии клетки — 1 px, по целым пикселям, чтобы не расплывались. [marginRight] — поля у правого края листа
 * шириной [sheetWidth].
 */
internal fun DrawScope.drawPaper(
    colors: NotebookColors,
    grid: Boolean,
    dy: Float,
    dx: Float,
    margin: Boolean,
    marginRight: Boolean = false,
    sheetWidth: Float = size.width,
) {
    drawRect(colors.paper)
    val cell = Sheet.Cell.toPx()
    if (grid && cell > 1f) {
        var y = -positiveRem(dy, cell)
        while (y <= size.height) {
            if (y >= -0.5f) {
                val py = floor(y) + 0.5f
                drawLine(colors.grid, Offset(0f, py), Offset(size.width, py), strokeWidth = 1f)
            }
            y += cell
        }
        // Вертикали клетки — от края листа со стороны полей: линия полей ложится на клетку.
        val anchor = if (marginRight) sheetWidth else 0f
        var x = positiveRem(anchor - dx, cell) - cell
        while (x <= size.width) {
            if (x >= -0.5f) {
                val px = floor(x) + 0.5f
                drawLine(colors.grid, Offset(px, 0f), Offset(px, size.height), strokeWidth = 1f)
            }
            x += cell
        }
    }
    if (margin) {
        val line = Sheet.MarginLine.toPx()
        val from = if (marginRight) sheetWidth - Sheet.Margin.toPx() else Sheet.Margin.toPx()
        val mx = from - dx - line / 2f
        if (mx + line > 0f && mx < size.width) drawRect(colors.margin, Offset(mx, 0f), Size(line, size.height))
    }
}

private fun positiveRem(a: Float, b: Float): Float {
    val r = a % b
    return if (r < 0f) r + b else r
}

/**
 * Сколько пикселей прокручен список. У ленты строки разной высоты, а [LazyListState] знает только первую
 * видимую строку — поэтому сдвиг копится по кадрам: строка, видная и в прошлый, и в этот раз, показывает,
 * на сколько всё уехало. Берётся самая нижняя общая строка: закреплённая шапка месяца стоит на месте.
 * После прыжка (общих строк нет) клетка просто продолжает с того же места.
 */
private class LazyScroll(private val list: LazyListState) {
    private var total = 0f
    private var lastIndex = IntArray(0)
    private var lastOffset = IntArray(0)

    fun offset(): Float {
        val items = list.layoutInfo.visibleItemsInfo
        if (items.isEmpty()) return total
        for (k in items.indices.reversed()) {
            val item = items[k]
            val j = lastIndex.indexOf(item.index)
            if (j >= 0) {
                total += (lastOffset[j] - item.offset).toFloat()
                break
            }
        }
        lastIndex = IntArray(items.size) { items[it].index }
        lastOffset = IntArray(items.size) { items[it].offset }
        return total
    }
}
