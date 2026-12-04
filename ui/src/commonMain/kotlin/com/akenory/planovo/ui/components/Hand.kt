package com.akenory.planovo.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt
import androidx.compose.ui.text.TextLayoutResult

/*
 * Отметки и линии «Графита» (этап 22). Имена остались от «Тетради» (рисунки «от руки»), рисунок теперь ровный:
 * черта, овал, круг, галочка, косая черта «пропущено», штриховка. Всё это украшения: у них нет семантики,
 * TalkBack их не видит — смысл несут слова рядом («выбрано», «прошло»). [seed] больше не нужен — остался
 * в параметрах, чтобы не трогать экраны (уберём в 22.10).
 */


private fun DrawScope.stroke(width: Float) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** Черта (была «волна от руки»): от точки [from] длиной [width], скруглённые концы. */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.handWave(
    from: Offset,
    width: Float,
    color: Color,
    seed: Int = 0,
    strokeWidth: Float = 2.dp.toPx(),
    amplitude: Float = 2.dp.toPx(),
) {
    drawLine(color, from, Offset(from.x + width, from.y), strokeWidth, cap = StrokeCap.Round)
}

/** Овал вокруг [rect] (был «от руки»): ровная обводка. */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.handOval(rect: Rect, color: Color, seed: Int = 0, strokeWidth: Float = 1.6.dp.toPx()) {
    drawOval(color, rect.topLeft, rect.size, style = stroke(strokeWidth))
}

/** Круг (значок, дно на графике): ровная обводка. */
fun DrawScope.handCircle(center: Offset, radius: Float, color: Color, seed: Int = 0, strokeWidth: Float = 1.6.dp.toPx()) =
    handOval(Rect(center, radius), color, seed, strokeWidth)

/** Галочка «прошло» внутри квадрата [box]. */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.handCheck(box: Rect, color: Color, seed: Int = 0, strokeWidth: Float = 2.2.dp.toPx()) {
    val w = box.width
    val h = box.height
    val path = Path().apply {
        moveTo(box.left + w * 0.20f, box.top + h * 0.52f)
        lineTo(box.left + w * 0.42f, box.top + h * 0.74f)
        lineTo(box.left + w * 0.82f, box.top + h * 0.28f)
    }
    drawPath(path, color, style = stroke(strokeWidth))
}

/** «Пропущено» внутри квадрата [box]: одна косая черта снизу слева вверх направо. */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.handCross(box: Rect, color: Color, seed: Int = 0, strokeWidth: Float = 2.dp.toPx()) {
    drawLine(
        color,
        Offset(box.left + box.width * 0.22f, box.top + box.height * 0.78f),
        Offset(box.left + box.width * 0.78f, box.top + box.height * 0.22f),
        strokeWidth,
        cap = StrokeCap.Round,
    )
}

/** Штриховка под 45° внутри [rect] (ниже лимита на графике, план в столбиках отчёта). */
fun DrawScope.hatch(rect: Rect, color: Color, spacing: Float = 6.dp.toPx(), strokeWidth: Float = 1.dp.toPx()) {
    if (rect.width <= 0f || rect.height <= 0f) return
    val step = spacing * sqrt(2f)
    clipRect(rect.left, rect.top, rect.right, rect.bottom) {
        var x = rect.left - rect.height
        while (x < rect.right) {
            drawLine(color, Offset(x, rect.bottom), Offset(x + rect.height, rect.top), strokeWidth)
            x += step
        }
    }
}

/** Тонкая линия перед итогом — 1 dp на высоте [y], полупрозрачная. */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.rule(y: Float, color: Color, x0: Float = 0f, x1: Float = size.width, strokeWidth: Float = 2.dp.toPx()) {
    val w = 1.dp.toPx()
    drawLine(color.copy(alpha = color.alpha * 0.25f), Offset(x0, y + w / 2f), Offset(x1, y + w / 2f), w)
}

/** Перед итогом раздела и месяца — та же тонкая линия (двойной черты «счётной тетради» больше нет). */
fun DrawScope.doubleRule(y: Float, color: Color, x0: Float = 0f, x1: Float = size.width) = rule(y, color, x0, x1)

/** Черта под содержимым (была «волна»): у нижнего края, во всю ширину или её долю [fraction]. */
fun Modifier.handUnderline(color: Color, seed: Int = 0, fraction: Float = 1f): Modifier = drawWithContent {
    drawContent()
    val w = 2.dp.toPx()
    handWave(Offset(0f, size.height - w), size.width * fraction, color, seed, strokeWidth = w)
}

/** Выбранный вариант (был «обведён овалом от руки»): «таблетка» цвета [color] под словом. */
@Suppress("UNUSED_PARAMETER")
fun Modifier.handCircled(selected: Boolean, color: Color, seed: Int = 0): Modifier =
    if (!selected) this else drawWithContent {
        val px = 4.dp.toPx()
        val py = 2.dp.toPx()
        val h = size.height + 2 * py
        drawRoundRect(
            color.copy(alpha = 0.16f),
            topLeft = Offset(-px, -py),
            size = androidx.compose.ui.geometry.Size(size.width + 2 * px, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2f),
        )
        drawContent()
    }

/** Отдельная волна (под словом, вкладкой): по середине своей высоты. */
@Composable
fun HandWave(color: Color, modifier: Modifier = Modifier, seed: Int = 0) {
    Canvas(modifier) { handWave(Offset(0f, size.height / 2f), size.width, color, seed) }
}

/**
 * Зачёркнуто (пропущенная операция): по каждой строке текста — ровная черта цвета [color].
 * [layout] — раскладка текста (для строк); без неё — по всей высоте.
 */
fun Modifier.handStrike(color: Color, seed: Int = 0, layout: () -> TextLayoutResult? = { null }): Modifier = drawWithContent {
    drawContent()
    val l = layout()
    if (l == null || l.lineCount == 0) {
        handStrikeLine(Rect(0f, 0f, size.width, size.height), color, seed)
    } else {
        for (i in 0 until l.lineCount) {
            val r = Rect(l.getLineLeft(i), l.getLineTop(i), l.getLineRight(i), l.getLineBottom(i))
            if (r.width > 0f) handStrikeLine(r, color, seed + i * 7)
        }
    }
}

/** Ровная черта поперёк строки [r], посередине. */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.handStrikeLine(r: Rect, color: Color, seed: Int = 0) {
    val y = r.top + r.height * 0.55f
    drawLine(color, Offset(r.left, y), Offset(r.right, y), 1.5.dp.toPx())
}
