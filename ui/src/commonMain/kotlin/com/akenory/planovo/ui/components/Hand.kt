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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import androidx.compose.ui.text.TextLayoutResult

/*
 * Рисование «от руки» (ТЗ дизайна 2 и 6): волна, овал-обводка, неровный кружок, галочка, крестик,
 * штриховка, черта и двойная черта. Неровность задаёт число-затравка `seed`: при каждой отрисовке
 * форма одна и та же — без случайности и анимации. Всё это украшения: у них нет семантики,
 * TalkBack их не видит — смысл несут слова рядом («выбрано», «прошло»).
 */

/** «Дрожание руки»: число от −1 до 1, всегда одно и то же для пары (затравка, номер). */
internal fun wobble(seed: Int, i: Int): Float {
    var h = seed * -0x61c88647 + i * 0x27d4eb2d
    h = h xor (h ushr 15)
    h *= 0x2c1b3c6d
    h = h xor (h ushr 12)
    h *= 0x297a2d39
    h = h xor (h ushr 15)
    return (h and 0xFFFF) / 32767.5f - 1f
}

private fun DrawScope.stroke(width: Float) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

/**
 * Волна от руки (под главной суммой и активной вкладкой): от точки [from] длиной [width],
 * две «горки» разной высоты, как на макете C.
 */
fun DrawScope.handWave(
    from: Offset,
    width: Float,
    color: Color,
    seed: Int = 0,
    strokeWidth: Float = 2.2.dp.toPx(),
    amplitude: Float = 2.dp.toPx(),
) {
    val x = from.x
    val y = from.y
    val a = amplitude
    fun j(i: Int) = wobble(seed, i)
    val path = Path().apply {
        moveTo(x, y + a * 0.4f * j(0))
        cubicTo(
            x + width * 0.15f, y - a * (1f + 0.3f * j(1)),
            x + width * 0.31f, y + a * (1.2f + 0.3f * j(2)),
            x + width * 0.47f, y + a * 0.25f * j(3),
        )
        cubicTo(
            x + width * 0.63f, y - a * (1.1f + 0.3f * j(4)),
            x + width * 0.80f, y - a * (0.5f + 0.3f * j(5)),
            x + width, y + a * (0.3f + 0.3f * j(6)),
        )
    }
    drawPath(path, color, style = stroke(strokeWidth))
}

/**
 * Овал от руки вокруг [rect] (выбранный вариант, «сегодня» в сетке месяца): чуть неровный, чуть повёрнут
 * и не замкнут — конец витка ложится мимо начала.
 */
fun DrawScope.handOval(rect: Rect, color: Color, seed: Int = 0, strokeWidth: Float = 1.6.dp.toPx()) {
    val c = rect.center
    val rx = rect.width / 2f
    val ry = rect.height / 2f
    val tilt = 0.05f * wobble(seed, 0)
    val start = (-2.5f + 0.3f * wobble(seed, 1))
    val sweep = (2 * PI).toFloat() + 0.5f + 0.15f * wobble(seed, 2)
    val p2 = 3f * wobble(seed, 3)
    val p3 = 3f * wobble(seed, 4)
    val n = 36
    val points = List(n + 1) { k ->
        val t = k.toFloat() / n
        val angle = start + sweep * t
        // Радиус чуть «дышит», а к концу витка рука уходит наружу на 12 % — конец ложится рядом с началом, не поверх.
        val r = 1f + 0.035f * sin(2 * angle + p2) + 0.02f * sin(3 * angle + p3) + 0.12f * t
        val px = rx * r * cos(angle)
        val py = ry * r * sin(angle)
        Offset(c.x + px * cos(tilt) - py * sin(tilt), c.y + px * sin(tilt) + py * cos(tilt))
    }
    drawPath(smoothPath(points), color, style = stroke(strokeWidth))
}

/** Неровный кружок от руки (значок статьи, дно на графике): тот же овал, только круглый. */
fun DrawScope.handCircle(center: Offset, radius: Float, color: Color, seed: Int = 0, strokeWidth: Float = 1.6.dp.toPx()) =
    handOval(Rect(center, radius), color, seed, strokeWidth)

/** Галочка «прошло» в квадрате [box]: правый хвост вылезает за квадрат, как у живой руки. */
fun DrawScope.handCheck(box: Rect, color: Color, seed: Int = 0, strokeWidth: Float = 2.2.dp.toPx()) {
    val w = box.width
    val h = box.height
    fun j(i: Int) = wobble(seed, i)
    val start = Offset(box.left + w * 0.16f, box.top + h * (0.50f + 0.05f * j(0)))
    val corner = Offset(box.left + w * (0.42f + 0.04f * j(1)), box.top + h * (0.84f + 0.03f * j(2)))
    val end = Offset(box.left + w * (1.22f + 0.06f * j(3)), box.top - h * (0.28f + 0.06f * j(4)))
    val path = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(box.left + w * 0.28f, box.top + h * (0.70f + 0.05f * j(5)), corner.x, corner.y)
        quadraticTo(box.left + w * (0.70f + 0.05f * j(6)), box.top + h * 0.25f, end.x, end.y)
    }
    drawPath(path, color, style = stroke(strokeWidth))
}

/** Крестик «пропущено» в квадрате [box]: две чуть изогнутые черты. */
fun DrawScope.handCross(box: Rect, color: Color, seed: Int = 0, strokeWidth: Float = 2.dp.toPx()) {
    val w = box.width
    val h = box.height
    fun j(i: Int) = wobble(seed, i)
    fun line(x0: Float, y0: Float, x1: Float, y1: Float, i: Int) {
        val path = Path().apply {
            moveTo(box.left + w * x0, box.top + h * y0)
            quadraticTo(
                box.left + w * ((x0 + x1) / 2 + 0.06f * j(i)), box.top + h * ((y0 + y1) / 2 + 0.06f * j(i + 1)),
                box.left + w * x1, box.top + h * y1,
            )
        }
        drawPath(path, color, style = stroke(strokeWidth))
    }
    line(0.18f + 0.03f * j(0), 0.18f, 0.84f, 0.82f + 0.03f * j(1), 2)
    line(0.82f, 0.16f + 0.03f * j(4), 0.16f + 0.03f * j(5), 0.84f, 6)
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

/** Черта под строками перед итогом дня — 2 dp на высоте [y]. */
fun DrawScope.rule(y: Float, color: Color, x0: Float = 0f, x1: Float = size.width, strokeWidth: Float = 2.dp.toPx()) {
    drawLine(color, Offset(x0, y + strokeWidth / 2f), Offset(x1, y + strokeWidth / 2f), strokeWidth)
}

/** Двойная черта перед итогом раздела и месяца — как в счётной тетради. */
fun DrawScope.doubleRule(y: Float, color: Color, x0: Float = 0f, x1: Float = size.width) {
    val w = 1.5.dp.toPx()
    val gap = 2.dp.toPx()
    drawLine(color, Offset(x0, y + w / 2f), Offset(x1, y + w / 2f), w)
    drawLine(color, Offset(x0, y + w * 1.5f + gap), Offset(x1, y + w * 1.5f + gap), w)
}

/** Гладкая линия через точки: середины отрезков соединены дугами. */
private fun smoothPath(points: List<Offset>): Path = Path().apply {
    if (points.isEmpty()) return@apply
    moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size - 1) {
        val p = points[i]
        val next = points[i + 1]
        quadraticTo(p.x, p.y, (p.x + next.x) / 2f, (p.y + next.y) / 2f)
    }
    val last = points.last()
    lineTo(last.x, last.y)
}

/** Волна под содержимым (главная сумма): у нижнего края, во всю ширину или её долю [fraction]. */
fun Modifier.handUnderline(color: Color, seed: Int = 0, fraction: Float = 1f): Modifier = drawWithContent {
    drawContent()
    val a = 2.dp.toPx()
    handWave(Offset(0f, size.height - a - 1.2.dp.toPx()), size.width * fraction, color, seed, amplitude = a)
}

/** Овал вокруг выбранного варианта (ТЗ дизайна 6: «выбранное обведено овалом от руки»). */
fun Modifier.handCircled(selected: Boolean, color: Color, seed: Int = 0): Modifier =
    if (!selected) this else drawWithContent {
        drawContent()
        val px = 3.dp.toPx()
        val py = 1.dp.toPx()
        handOval(Rect(-px, -py, size.width + px, size.height + py), color, seed)
    }

/** Отдельная волна (под словом, вкладкой): по середине своей высоты. */
@Composable
fun HandWave(color: Color, modifier: Modifier = Modifier, seed: Int = 0) {
    Canvas(modifier) { handWave(Offset(0f, size.height / 2f), size.width, color, seed) }
}

/**
 * Зачёркнуто красным маркером от руки (пропущенная операция, замечание Дмитрия к 0.8.1): по каждой строке
 * текста — штрих туда и обратно крест-накрест, немного за края слова; маркер полупрозрачный,
 * где штрихи ложатся внахлёст — гуще. [layout] — раскладка текста (для строк); без неё — по всей высоте.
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

/**
 * Два штриха маркером поперёк строки [r], крест-накрест: туда — снизу вверх, обратно — с прогибом вниз;
 * перекрещиваются около середины, концы чуть мимо слова — как зачёркивают на бегу.
 */
fun DrawScope.handStrikeLine(r: Rect, color: Color, seed: Int = 0) {
    fun j(i: Int) = wobble(seed, i)
    val over = 3.dp.toPx()
    val x0 = r.left - over
    val x1 = r.right + over
    val h = r.height
    val mid = r.top + h * 0.54f
    val wiggle = 1.2.dp.toPx()
    val forth = Path().apply {
        moveTo(x0, mid + h * 0.18f + wiggle * j(0))
        quadraticTo((x0 + x1) / 2f + over * 2f * j(1), mid - h * 0.02f + wiggle * j(2), x1, mid - h * 0.16f + wiggle * j(3))
    }
    val back = Path().apply {
        moveTo(x1 - over * (0.6f + 0.4f * j(4)), mid + h * 0.06f + wiggle * j(5))
        quadraticTo((x0 + x1) / 2f + over * 2f * j(6), mid + h * 0.17f + wiggle * j(7), x0 + over * (1f + 0.5f * j(8)), mid - h * 0.06f)
    }
    drawPath(forth, color.copy(alpha = color.alpha * 0.85f), style = stroke(2.8.dp.toPx()))
    drawPath(back, color.copy(alpha = color.alpha * 0.7f), style = stroke(2.2.dp.toPx()))
}
