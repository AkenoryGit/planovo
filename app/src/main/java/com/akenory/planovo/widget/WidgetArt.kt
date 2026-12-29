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
import com.akenory.planovo.ui.components.hatch
import com.akenory.planovo.ui.theme.Palette
import kotlin.math.roundToInt

/**
 * График большого виджета — картинкой: у Glance нет своего рисования. Картинка небольшая (1,5 px на dp),
 * чтобы обновление виджета не упёрлось в предел размера посылки Android.
 */
internal object WidgetArt {
    @Volatile private var font: Typeface? = null

    private fun font(context: Context): Typeface =
        font ?: runCatching { context.resources.getFont(com.akenory.planovo.ui.R.font.inter_semibold) }.getOrDefault(Typeface.DEFAULT_BOLD).also { font = it }

    private fun bitmap(width: Dp, height: Dp, scale: Float, draw: DrawScope.() -> Unit): Bitmap {
        val w = (width.value * scale).roundToInt().coerceAtLeast(1)
        val h = (height.value * scale).roundToInt().coerceAtLeast(1)
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(scale), LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat()), draw)
        return image.asAndroidBitmap()
    }

    /**
     * График на полгода («Графит»): линия остатка цветом акцента, «0» — серый пунктир, «минус лимит» — красный
     * пунктир и штриховка ниже, самая низкая точка — кружок и подпись «трудный день −120 тыс · 14 янв →».
     * Цвета — текущей темы виджета.
     */
    fun chart(context: Context, m: WidgetModel, width: Dp, height: Dp): Bitmap {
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
            val left = 0f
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
            // Дно — кружок.
            bottomIndex?.let { i ->
                val p = Offset(x(i), y(values[i]!!))
                bottomPoint = p
                drawCircle(s.critical, 5.dp.toPx(), p, style = Stroke(1.6.dp.toPx()))
            }
            labelLeft = left
        }

        // Подпись «трудный день … →» — в нижней полосе, на фоне плитки.
        val canvas = android.graphics.Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = s.critical.toArgb()
            typeface = font(context)
            textSize = 12f * scale
        }
        val fm = paint.fontMetrics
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
            val paper = Paint().apply { color = n.sheet.toArgb() }
            canvas.drawRect(bx - pad, baseline + fm.ascent - pad / 2f, bx + w + pad, baseline + fm.descent, paper)
            canvas.drawText(label, bx, baseline, paint)
        }
        return bmp
    }

    /**
     * Кольцо «сегодня» (вариант D, 06.12): дорожка и дуга — доля суммы на день, что ещё осталась, от верха по
     * часовой. [warn] — трудный день или перерасход: дорожка оранжевая бледная, дуги нет (точка сверху).
     */
    fun ring(context: Context, size: Dp, stroke: Dp, fraction: Float, warn: Boolean): Bitmap {
        val night = context.isNight()
        val n = if (night) Palette.DarkNotebook else Palette.LightNotebook
        val s = if (night) Palette.DarkSemantic else Palette.LightSemantic
        val arc = if (warn) s.warning else if (night) n.accent else Color(0xFF8CCF2A)
        val track = if (warn) s.warningContainer else n.highlight
        val scale = context.resources.displayMetrics.density.coerceAtMost(2f)
        return bitmap(size, size, scale) {
            val w = stroke.toPx()
            val d = this.size.minDimension - w
            val tl = Offset(w / 2, w / 2)
            val sz = Size(d, d)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(w))
            val f = fraction.coerceIn(0f, 1f)
            if (warn || f <= 0f) {
                drawCircle(arc, w / 2, Offset(this.size.width / 2, w / 2))
            } else {
                drawArc(arc, -90f, 360f * f, false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
    }

    private val MONTHS_GEN = listOf("янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")

    private fun shortDay(d: kotlinx.datetime.LocalDate): String = "${d.dayOfMonth} ${MONTHS_GEN[d.monthNumber - 1]}"
}
