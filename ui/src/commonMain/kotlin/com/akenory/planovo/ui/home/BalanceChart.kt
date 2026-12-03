@file:OptIn(ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.theme.Fonts
import com.akenory.planovo.ui.theme.LocalSemanticColors
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.hatch
import com.akenory.planovo.ui.components.handCircle
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.ui.text.font.FontWeight

/** Период графика (ТЗ 5.1): 3 мес / 6 мес / 1 год / весь горизонт. */
enum class ChartRange(val title: String, val months: Int?) {
    M3("3 мес", 3),
    M6("6 мес", 6),
    Y1("1 год", 12),
    ALL("весь", null),
}

/** Остатки по дням для графика: с сегодня (весь — с даты старта) до конца периода. */
class ChartData(val first: LocalDate, val balances: LongArray, val today: LocalDate, val minimum: Long, val limit: Long) {
    val size: Int get() = balances.size
    fun dateAt(i: Int): LocalDate = first.plusDays(i)

    /** Дно периода — первый самый низкий день. */
    val bottomIndex: Int by lazy {
        var best = 0
        for (i in 1 until size) if (balances[i] < balances[best]) best = i
        best
    }

    companion object {
        fun of(forecast: Forecast, range: ChartRange): ChartData? {
            val start = if (range == ChartRange.ALL) forecast.startDate else maxOf(forecast.today, forecast.startDate)
            val end = range.months?.let { m ->
                val target = forecast.today.yearMonth.plusMonths(m).dayClamped(forecast.today.dayOfMonth)
                minOf(target, forecast.horizonEnd)
            } ?: forecast.horizonEnd
            val n = end.epochDay - start.epochDay + 1
            if (n < 2) return null
            val balances = LongArray(n) { i -> forecast.balanceOn(start.plusDays(i))?.kopecks ?: 0L }
            val b = forecast.budget
            return ChartData(start, balances, forecast.today, b.settings.minimum.kopecks, -b.account.creditLimit.kopecks)
        }
    }
}

/** «Остаток по дням» на главной (ТЗ дизайна 6): заголовок раздела, период словами, график прямо по клетке. */
@Composable
fun BalanceChartCard(
    forecast: Forecast,
    range: ChartRange,
    onRange: (ChartRange) -> Unit,
    onOpenDate: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 228.dp,
) {
    val data = remember(forecast, range) { ChartData.of(forecast, range) }
    // При крупном шрифте подписи графика растут до 130 % — и сам график выше, чтобы линии осталось место.
    val grow = LocalDensity.current.fontScale.coerceIn(1f, CHART_FONT_MAX)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("Остаток по дням")
        // Период — словами, выбранный обведён (ТЗ дизайна 6).
        ChoiceRow {
            ChartRange.entries.forEach { r ->
                ChoiceWord(selected = r == range, onClick = { onRange(r) }) { Text(r.title) }
            }
        }
        if (data == null) {
            Text("Мало дней для графика", style = MaterialTheme.typography.bodyMedium)
        } else {
            BalanceChart(data, onOpenDate, Modifier.fillMaxWidth().padding(top = 4.dp).height(height * grow))
        }
    }
}

/**
 * График остатка (ТЗ 7, ТЗ дизайна 6): линия чернилами прямо по клетке, «0» (минимум) — карандашный пунктир,
 * «минус лимит» — красный пунктир, ниже лимита — красная штриховка, «сегодня» — вертикаль чернилами,
 * дно — кружок от руки и подпись Caveat; ось X — месяцы, Y — тысячи.
 * Палец по графику — листочек с датой и остатком; касание дня — лента на эту дату.
 */
@Composable
fun BalanceChart(data: ChartData, onOpenDate: (LocalDate) -> Unit, modifier: Modifier = Modifier) {
    val hide = LocalHideAmounts.current
    val colors = MaterialTheme.colorScheme
    val notebook = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val measurer = rememberTextMeasurer()
    // Подписи внутри графика растут со шрифтом телефона не больше чем до 130 % — иначе наезжают на линию.
    val fontScale = LocalDensity.current.fontScale
    val k = if (fontScale > CHART_FONT_MAX) CHART_FONT_MAX / fontScale else 1f
    val labelStyle = TextStyle(fontFamily = Fonts.text, fontSize = 12.sp * k, color = colors.onSurfaceVariant)
    val tipStyle = TextStyle(fontFamily = Fonts.text, fontSize = 13.sp * k, color = notebook.text)
    // Пометки «от руки» — дно и лимит (Caveat не меньше 18 sp).
    val handStyle = TextStyle(fontFamily = Fonts.hand, fontWeight = FontWeight.Bold, fontSize = 18.sp * k)
    var selected by remember(data) { mutableStateOf<Int?>(null) }
    val scale = remember(data) { scaleOf(data) }
    // Поле подписей оси Y — по самой широкой подписи: суммы и размер шрифта бывают разными.
    val density = LocalDensity.current
    val axisLeft = remember(scale, hide, labelStyle, density) {
        val widest = scale.ticks.maxOfOrNull { measurer.measure(if (hide) "•••" else axisMoney(it), labelStyle).size.width } ?: 0
        with(density) { maxOf(AXIS_LEFT_MIN.toPx(), widest + 8.dp.toPx()) }
    }

    val bottom = data.bottomIndex
    val description = buildString {
        append("График остатка с ${Words.date(data.first)} по ${Words.date(data.dateAt(data.size - 1))}. ")
        if (!hide) append("Самый низкий остаток ${Spoken.money(Money(data.balances[bottom]))}, ${Words.date(data.dateAt(bottom))}.")
    }

    Canvas(
        modifier
            .semantics { contentDescription = description }
            .pointerInput(data, axisLeft) {
                detectTapGestures { pos -> onOpenDate(data.dateAt(indexAt(pos.x, axisLeft, size.width.toFloat(), data.size))) }
            }
            .pointerInput(data, axisLeft) {
                detectHorizontalDragGestures(
                    onDragStart = { pos -> selected = indexAt(pos.x, axisLeft, size.width.toFloat(), data.size) },
                    onDragEnd = { selected = null },
                    onDragCancel = { selected = null },
                ) { change, _ ->
                    change.consume()
                    selected = indexAt(change.position.x, axisLeft, size.width.toFloat(), data.size)
                }
            },
    ) {
        val left = axisLeft
        val top = TOP.toPx()
        val plotW = size.width - left
        // Пометки от руки («минус лимит», «дно») — своей полосой под линией: на линии они закрыли бы
        // самое важное — провалы у дна. Штриховка ниже лимита продолжается и под ними.
        val bandH = measurer.measure("дно", handStyle).size.height + 8.dp.toPx()
        val axisY = size.height - AXIS_BOTTOM.toPx()
        val plotH = axisY - top - bandH
        val bandTop = top + plotH
        if (plotW <= 0f || plotH <= 0f) return@Canvas

        val lo = scale.lo
        val hi = scale.hi
        fun y(v: Long): Float = top + (hi - v).toFloat() / (hi - lo).toFloat() * plotH
        fun x(i: Int): Float = left + i.toFloat() / (data.size - 1).toFloat() * plotW

        // Ниже «минус лимит» — красная штриховка 45° вместо заливки; остальное — чистая клетка листа.
        val yLimit = if (data.limit < lo) axisY else y(data.limit).coerceIn(top, axisY)
        hatch(Rect(left, yLimit, left + plotW, axisY), semantic.critical.copy(alpha = 0.35f))

        // Подписи оси Y — тысячи рублей; линии не нужны — их даёт клетка.
        for (tick in scale.ticks) {
            val ty = y(tick)
            drawLine(notebook.pencil.copy(alpha = 0.5f), Offset(left - 4f, ty), Offset(left, ty), strokeWidth = 1.5f)
            val text = if (hide) "•••" else axisMoney(tick)
            drawLabel(measurer, text, labelStyle, y = ty, right = left - 8f)
        }

        // Горизонтали: минимум (по умолчанию 0) и «минус лимит».
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
        drawLine(colors.onSurfaceVariant, Offset(left, y(data.minimum)), Offset(left + plotW, y(data.minimum)), strokeWidth = 1.5f, pathEffect = dash)
        var limitText: androidx.compose.ui.text.TextLayoutResult? = null
        if (data.limit != data.minimum && data.limit in lo..hi) {
            val ly = y(data.limit)
            drawLine(semantic.critical, Offset(left, ly), Offset(left + plotW, ly), strokeWidth = 1.5f, pathEffect = dash)
            limitText = measurer.measure(if (hide) "минус лимит" else "минус лимит ${axisMoney(data.limit)}", handStyle.copy(color = semantic.critical))
        }

        // Месяцы по оси X: подпись у первого числа, без наложений.
        var lastRight = -1f
        for (i in 0 until data.size) {
            val d = data.dateAt(i)
            if (d.dayOfMonth != 1 && i != 0) continue
            val mx = x(i)
            if (d.dayOfMonth == 1) drawLine(notebook.pencil.copy(alpha = 0.5f), Offset(mx, axisY), Offset(mx, axisY + 4f), strokeWidth = 1.5f)
            val name = Words.monthAxis(d.monthNumber) + if (d.monthNumber == 1 || i == 0) " ${d.year % 100}" else ""
            val t = measurer.measure(name, labelStyle)
            val lx = (mx + 2f).coerceAtMost(size.width - t.size.width)
            if (lx > lastRight + 6f) {
                drawText(t, topLeft = Offset(lx, axisY + 4f))
                lastRight = lx + t.size.width
            }
        }

        // «Сегодня».
        val todayIndex = data.today.epochDay - data.first.epochDay
        if (todayIndex in 0 until data.size && todayIndex > 0) {
            val tx = x(todayIndex)
            drawLine(colors.primary, Offset(tx, top), Offset(tx, axisY), strokeWidth = 2f)
        }

        // Линия остатка.
        val path = Path()
        for (i in 0 until data.size) {
            val px = x(i)
            val py = y(data.balances[i])
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, notebook.ink, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Дно — точка и подпись.
        val bx = x(bottom)
        val by = y(data.balances[bottom])
        val bottomColor = when {
            data.balances[bottom] < data.limit -> semantic.critical
            data.balances[bottom] < data.minimum -> semantic.warning
            else -> semantic.good
        }
        // Кружок от руки вокруг дна и пометка Caveat «дно 9 фев» (сумма дна — на листочке «Дно» выше).
        handCircle(Offset(bx, by), 7.dp.toPx(), bottomColor, seed = bottom, strokeWidth = 2.dp.toPx())
        val bottomDate = data.dateAt(bottom)
        val bottomText = "самый низкий ${bottomDate.dayOfMonth} ${Words.monthAxis(bottomDate.monthNumber)}"
        val bt = measurer.measure(bottomText, handStyle.copy(color = bottomColor))
        val btw = bt.size.width.toFloat()
        val bth = bt.size.height.toFloat()
        // В полосе под линией: «дно» — под самой точкой, «минус лимит» — слева или справа от него.
        // Тесно — «дно» отодвигается, но точка дна остаётся над подписью; совсем не влезает — «минус лимит»
        // у самой линии лимита (где её меньше пересекает остаток), на подложке поверх линии.
        val gapPx = 8.dp.toPx()
        var btx = (bx - btw / 2f).coerceIn(left + 2f, size.width - btw - 2f)
        val bty = bandTop + 5.dp.toPx()
        var limitAt: Offset? = null
        val limitLayout = limitText
        if (limitLayout != null) {
            val w = limitLayout.size.width.toFloat()
            val h = limitLayout.size.height.toFloat()
            val leftX = left + 4f
            val rightX = left + plotW - w - 4f
            val dnoAfterLimit = maxOf(btx, leftX + w + gapPx)
            val dnoBeforeLimit = minOf(btx, rightX - gapPx - btw)
            limitAt = when {
                dnoAfterLimit <= bx && dnoAfterLimit + btw <= size.width - 2f -> Offset(leftX, bty).also { btx = dnoAfterLimit }
                dnoBeforeLimit + btw >= bx && dnoBeforeLimit >= left + 2f -> Offset(rightX, bty).also { btx = dnoBeforeLimit }
                else -> {
                    val ly = y(data.limit)
                    val candidates = listOf(
                        Offset(leftX, ly - h - 2f),
                        Offset(rightX, ly - h - 2f),
                        Offset(leftX, ly + 2f),
                        Offset(rightX, ly + 2f),
                    ).filter { it.y >= top && it.y + h <= bandTop }
                    fun crossings(at: Offset): Int = (0 until data.size).count { i ->
                        val px = x(i)
                        px >= at.x - 4f && px <= at.x + w + 4f && y(data.balances[i]) in (at.y - 4f)..(at.y + h + 4f)
                    }
                    candidates.minByOrNull { crossings(it) } ?: Offset(leftX, ly - h - 2f)
                }
            }
        }
        drawPill(Offset(btx, bty), btw, bth, notebook.paper)
        drawText(bt, topLeft = Offset(btx, bty))
        if (limitLayout != null && limitAt != null) {
            drawPill(limitAt, limitLayout.size.width.toFloat(), limitLayout.size.height.toFloat(), notebook.paper)
            drawText(limitLayout, topLeft = limitAt)
        }

        // Палец на графике — дата и остаток.
        selected?.let { i ->
            val sx = x(i)
            val sy = y(data.balances[i])
            drawLine(notebook.ink, Offset(sx, top), Offset(sx, axisY), strokeWidth = 1.5f)
            drawCircle(notebook.ink, 6f, Offset(sx, sy))
            val text = Words.weekdayDate(data.dateAt(i)) + (if (hide) "" else " · ${Money(data.balances[i]).format()}")
            val t = measurer.measure(text, tipStyle)
            val w = t.size.width + 20f
            val h = t.size.height + 10f
            val tx = (sx - w / 2f).coerceIn(0f, size.width - w)
            // Подсказка под пальцем — листочек: белый, с рамкой чернилами.
            drawRoundRect(notebook.sheet, Offset(tx, 0f), Size(w, h), CornerRadius(4.dp.toPx()))
            drawRoundRect(notebook.ink, Offset(tx, 0f), Size(w, h), CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            drawText(t, topLeft = Offset(tx + 10f, 5f))
        }
    }
}

/** Поле подписей оси Y — не уже этого, шире — если подписи не влезают. */
private val AXIS_LEFT_MIN = 52.dp
private val AXIS_BOTTOM = 20.dp
private val TOP = 26.dp

/** День под пальцем: [left] — ширина подписей оси Y слева. */
private fun indexAt(px: Float, left: Float, width: Float, n: Int): Int {
    val plot = (width - left).coerceAtLeast(1f)
    return (((px - left) / plot) * (n - 1) + 0.5f).toInt().coerceIn(0, n - 1)
}

/** Подложка под подписью на графике — чтобы линия не мешала читать. */
private fun DrawScope.drawPill(at: Offset, w: Float, h: Float, color: Color) {
    drawRoundRect(color.copy(alpha = 0.9f), Offset(at.x - 4f, at.y - 1f), Size(w + 8f, h + 2f), CornerRadius(6f, 6f))
}

/** Подпись оси Y: правым краем к [right], по центру линии [y]. */
private fun DrawScope.drawLabel(measurer: TextMeasurer, text: String, style: TextStyle, y: Float, right: Float) {
    val t = measurer.measure(text, style)
    drawText(t, topLeft = Offset((right - t.size.width).coerceAtLeast(0f), y - t.size.height / 2f))
}

/** Ось Y: от [lo] до [hi] с линиями сетки [ticks]. */
private class Scale(val lo: Long, val hi: Long) {
    val ticks: List<Long> = buildList {
        val step = niceStep(hi - lo)
        var tick = ceilDiv(lo, step) * step
        while (tick <= hi) {
            add(tick)
            tick += step
        }
    }
}

/** Диапазон: все остатки и минимум; «минус лимит» — если остаток к нему подходит. */
private fun scaleOf(data: ChartData): Scale {
    var lo = minOf(data.balances.min(), data.minimum)
    val hi = maxOf(data.balances.max(), data.minimum)
    if (data.limit < data.minimum && data.balances.min() < data.minimum && data.limit > lo - (hi - lo) / 3) lo = minOf(lo, data.limit)
    val pad = maxOf((hi - lo) / 12, 100_000L)
    return Scale(lo - pad, hi + pad)
}

/** Шаг сетки: 1, 2 или 5 × 10ⁿ рублей, чтобы линий было 3–5. */
private fun niceStep(rangeKopecks: Long): Long {
    val target = rangeKopecks / 4
    var base = 100_000L // 1 000 ₽
    while (true) {
        for (m in longArrayOf(1, 2, 5)) {
            if (base * m >= target) return base * m
        }
        base *= 10
    }
}

private fun ceilDiv(a: Long, b: Long): Long = -(-a).floorDiv(b)

/** «−264 тыс», «0», «850». */
private fun axisMoney(kopecks: Long): String {
    val m = Money(kopecks)
    return if (kotlin.math.abs(kopecks) >= 100_000) "${m.thousands()} тыс" else m.format().removeSuffix("₽").trim()
}

private const val CHART_FONT_MAX = 1.3f
