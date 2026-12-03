package com.akenory.planovo.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Разворот тетради на развёрнутом Fold (ТЗ дизайна 8): две страницы, посередине корешок со скрепками.
 * Поля — у внешних краёв, как в настоящей тетради: у левой страницы слева, у правой — справа
 * ([LocalMarginRight]). Страницы прокручиваются каждая сама.
 */
@Composable
fun Spread(modifier: Modifier = Modifier, left: @Composable () -> Unit, right: @Composable () -> Unit) {
    Row(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight()) { left() }
        Spine(Modifier.fillMaxHeight())
        Box(Modifier.weight(1f).fillMaxHeight()) {
            CompositionLocalProvider(LocalMarginRight provides true) { right() }
        }
    }
}

/**
 * Корешок: две тонкие линии карандашом с зазором 4 dp и две скрепки на трети и двух третях высоты.
 * Теней и градиента нет; TalkBack корешок не видит.
 */
@Composable
fun Spine(modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    Canvas(modifier.width(28.dp)) {
        drawRect(n.paper)
        val cx = size.width / 2f
        val gap = 4.dp.toPx()
        val line = 1.dp.toPx()
        val pencil = n.pencil.copy(alpha = 0.55f)
        drawLine(pencil, Offset(cx - gap / 2f, 0f), Offset(cx - gap / 2f, size.height), line)
        drawLine(pencil, Offset(cx + gap / 2f, 0f), Offset(cx + gap / 2f, size.height), line)
        val clip = n.pencil.copy(alpha = 0.7f)
        val stroke = Stroke(1.4.dp.toPx())
        for (f in listOf(1f / 3f, 2f / 3f)) {
            val y = size.height * f
            // Скрепка поперёк корешка: внешняя петля и внутренняя, короче и сдвинута.
            val w = 22.dp.toPx()
            val h = 8.dp.toPx()
            drawRoundRect(clip, Offset(cx - w / 2f, y - h / 2f), Size(w, h), CornerRadius(h / 2f), style = stroke)
            val wi = 14.dp.toPx()
            val hi = 4.dp.toPx()
            drawRoundRect(clip, Offset(cx - w / 2f + 2.dp.toPx(), y - hi / 2f), Size(wi, hi), CornerRadius(hi / 2f), style = stroke)
        }
    }
}
