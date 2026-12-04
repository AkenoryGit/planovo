package com.akenory.planovo.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.akenory.planovo.R
import com.akenory.planovo.ui.components.handCircle
import com.akenory.planovo.ui.components.handWave
import com.akenory.planovo.ui.components.hatch
import com.akenory.planovo.ui.theme.Palette
import kotlin.math.roundToInt

/**
 * Рукописное на виджете — картинками (ТЗ дизайна 10): у Glance нет своих шрифтов и рисования.
 * Даты на полях и волна рисуются белым и перекрашиваются ручкой на виджете (днём и ночью — своим цветом);
 * график — сразу в цветах текущей темы. Картинки небольшие: не больше 2 px на dp, график — 1,5,
 * чтобы обновление виджета не упёрлось в предел размера посылки Android.
 */
internal object WidgetArt {
    @Volatile private var caveat: Typeface? = null

    private fun caveat(context: Context): Typeface =
        caveat ?: runCatching { context.resources.getFont(com.akenory.planovo.ui.R.font.inter_semibold) }.getOrDefault(Typeface.DEFAULT_BOLD).also { caveat = it }

    private fun bitmap(width: Dp, height: Dp, scale: Float, draw: DrawScope.() -> Unit): Bitmap {
        val w = (width.value * scale).roundToInt().coerceAtLeast(1)
        val h = (height.value * scale).roundToInt().coerceAtLeast(1)
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(scale), LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat()), draw)
        return image.asAndroidBitmap()
    }

    /** Волна от руки под главной суммой — белым, на виджете перекрашивается в цвет зоны. */
    fun wave(width: Dp, density: Float): Bitmap = bitmap(width, 8.dp, density.coerceAtMost(2f)) {
        handWave(Offset(1.dp.toPx(), size.height / 2f), size.width - 2.dp.toPx(), Color.White, seed = 7, amplitude = 2.dp.toPx())
    }

    /** Пометка на полях («9.10») — Caveat, белым по центру; на виджете — красной ручкой. */
    fun note(context: Context, text: String, width: Dp, height: Dp, density: Float): Bitmap {
        val scale = density.coerceAtMost(2f)
        val bmp = bitmap(width, height, scale) {}
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = caveat(context)
            textSize = 19f * scale
            textAlign = Paint.Align.CENTER
        }
        // Не влезает в поля — чуть мельче.
        while (paint.measureText(text) > bmp.width - 2 && paint.textSize > 10f * scale) paint.textSize *= 0.92f
        val fm = paint.fontMetrics
        android.graphics.Canvas(bmp).drawText(text, bmp.width / 2f, bmp.height / 2f - (fm.ascent + fm.descent) / 2f, paint)
        return bmp
    }

    /**
     * График на полгода по клетке (как на главной, ТЗ дизайна 4): линия остатка чернилами, «0» — пунктир
     * карандашом, «минус лимит» — красный пунктир и штриховка ниже, самая низкая точка — кружок от руки и подпись
     * «трудный день −289 тыс · 9 фев →» Caveat; на полях — «6 мес». Цвета — текущей темы виджета.
     */
    fun chart(context: Context, m: WidgetModel, width: Dp, height: Dp, marginX: Dp, textX: Dp): Bitmap {
        val night = context.isNight()
        val n = if (night) Palette.DarkNotebook else Palette.LightNotebook
        val s = if (night) Palette.DarkSemantic else Palette.LightSemantic
        val scale = context.resources.displayMetrics.density.coerceAtMost(1.5f)
        val values = m.chart
        val known = values.filterNotNull()
        val limit = m.limitLine.kopecks
        val lo = minOf(known.minOrNull() ?: 0L, limit, 0L)
        val hi = maxOf(known.maxOrNull() ?: 0L, 0L)
        val span = (hi - lo).coerceAtLeast(1L)
        val bottomIndex = known.indices.minByOrNull { known[it] }?.let { k -> values.indexOfFirst { it != null } + k }
        var bottomPoint: Offset? = null
        var labelLeft = 0f
        // Подпись «трудный день … →» — своей полосой внизу: на линии она закрыла бы самую низкую точку.
        val labelBand = if (m.bottom != null && m.bottomDate != null) 20.dp else 0.dp

        val bmp = bitmap(width, height, scale) {
            val left = textX.toPx()
            val right = size.width - 2.dp.toPx()
            val top = 4.dp.toPx()
            val bottom = size.height - 4.dp.toPx() - labelBand.toPx()
            fun x(i: Int) = left + (right - left) * i / (values.size - 1).coerceAtLeast(1)
            fun y(v: Long) = top + (bottom - top) * (hi - v).toFloat() / span

            // «Минус лимит»: штриховка ниже и красный пунктир.
            val limitY = y(limit)
            hatch(Rect(left, limitY, right, size.height), s.critical.copy(alpha = 0.35f), spacing = 6.dp.toPx())
            drawLine(s.critical, Offset(left, limitY), Offset(right, limitY), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            // «0» — пунктир карандашом.
            val zeroY = y(0)
            drawLine(n.pencil, Offset(left, zeroY), Offset(right, zeroY), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            // Линия остатка чернилами; за горизонтом линии нет.
            val path = Path()
            var started = false
            values.forEachIndexed { i, v ->
                if (v == null) {
                    started = false
                } else if (!started) {
                    path.moveTo(x(i), y(v)); started = true
                } else {
                    path.lineTo(x(i), y(v))
                }
            }
            drawPath(path, n.ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Дно — кружок от руки.
            bottomIndex?.let { i ->
                val p = Offset(x(i), y(values[i]!!))
                bottomPoint = p
                handCircle(p, 5.dp.toPx(), s.critical, seed = 9, strokeWidth = 1.6.dp.toPx())
            }
            labelLeft = left
        }

        // Подписи — Caveat поверх: «6 мес» на полях и «трудный день … →» в нижней полосе, на чистой бумаге.
        val canvas = android.graphics.Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = s.critical.toArgb()
            typeface = caveat(context)
            textSize = 17f * scale
        }
        val fm = paint.fontMetrics
        paint.textAlign = Paint.Align.CENTER
        val lineMiddle = (bmp.height - labelBand.value * scale) / 2f
        canvas.drawText("6 мес", marginX.value * scale / 2f, lineMiddle - (fm.ascent + fm.descent) / 2f, paint)
        val bottomMoney = m.bottom
        val bottomDate = m.bottomDate
        if (bottomMoney != null && bottomDate != null) {
            val label = "${m.bottomWord} ${m.money(bottomMoney)} · ${shortDay(bottomDate)} →"
            paint.textAlign = Paint.Align.LEFT
            val w = paint.measureText(label)
            val pad = 3f * scale
            // Подпись — под линией у дна, но в пределах листа.
            val bx = (bottomPoint?.x ?: labelLeft).let { it - w / 2f }.coerceIn(labelLeft, bmp.width - w - pad * 2)
            val baseline = bmp.height - 4f * scale
            val paper = Paint().apply { color = n.paper.toArgb() }
            canvas.drawRect(bx - pad, baseline + fm.ascent - pad / 2f, bx + w + pad, baseline + fm.descent, paper)
            canvas.drawText(label, bx, baseline, paint)
        }
        return bmp
    }

    private val MONTHS_GEN = listOf("янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")

    private fun shortDay(d: kotlinx.datetime.LocalDate): String = "${d.dayOfMonth} ${MONTHS_GEN[d.monthNumber - 1]}"
}
