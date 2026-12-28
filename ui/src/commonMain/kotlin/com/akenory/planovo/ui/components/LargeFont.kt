package com.akenory.planovo.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp

/**
 * Поля кнопок, стоящих по две в ряд: при крупном шрифте в телефоне («Перенести», «Пропустить»)
 * надпись помещается целиком, а не обрезается.
 */
val TightButton = PaddingValues(horizontal = 8.dp, vertical = 8.dp)

/** Шрифт в настройках телефона от 150 %: подписи — над значениями, карточки — друг под другом. */
@Composable
@ReadOnlyComposable
fun largeFont(): Boolean = LocalDensity.current.fontScale >= 1.5f

/**
 * Строк на название в списках: длинное переносится, а не обрывается, — по «Кредит на ремонт (…» не понять, какой это
 * кредит (этап 25). Двух на внешнем экране Fold не хватало.
 */
const val TITLE_LINES = 3

/**
 * Название в строке списка: до [TITLE_LINES] строк. Слову мало и целой строки (шрифт 200 % на узком экране) — шрифт
 * уменьшается до его ширины, как у суммы ([Amount]), а не рвёт его посередине.
 */
@Composable
fun RowTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val fit = remember(text, style, LocalDensity.current) { WordFit() }
    Text(
        text,
        modifier = modifier,
        style = if (fit.scale < 1f) style.copy(fontSize = style.fontSize * fit.scale) else style,
        color = color,
        fontWeight = fontWeight,
        maxLines = TITLE_LINES,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout ->
            fit.check(layout)
            onTextLayout(layout)
        },
    )
}

/** Во сколько раз уменьшить шрифт, чтобы самое длинное слово поместилось в строку. */
private class WordFit {
    var scale by mutableFloatStateOf(1f)
        private set
    private var room = 0

    fun check(layout: TextLayoutResult) {
        val width = layout.layoutInput.constraints.maxWidth
        val word = layout.multiParagraph.intrinsics.minIntrinsicWidth
        // Места стало больше (телефон раскрыли) — подбираем заново от обычного размера.
        if (width > room) scale = 1f
        room = width
        if (word > width && scale > MIN_SHRINK) scale = (scale * minOf(0.95f, width / word)).coerceAtLeast(MIN_SHRINK)
    }
}

/**
 * Название и сумма справа от него. Рядом тесно (узкий экран, шрифт чуть крупнее обычного, длинная сумма) — сумма уходит
 * под название: когда не помещается самое длинное слово — оно рвалось бы посередине («Обязательн-ые») — и когда двух строк
 * мало — конец названия обрезался бы. От 150 % она под названием всегда: строки списка одинаковые.
 * [single] — строка сама по себе, не в списке (итог): рядом при любом шрифте, если всё помещается в одну строку.
 * Ширину задаёт [modifier]; [gap] — промежуток до суммы.
 */
@Composable
fun NameAndValue(modifier: Modifier, gap: Dp = 8.dp, single: Boolean = false, value: @Composable () -> Unit, name: @Composable () -> Unit) {
    val large = largeFont()
    Layout(
        content = {
            Box { name() }
            Box { value() }
        },
        modifier = modifier,
    ) { (names, values), constraints ->
        val space = gap.roundToPx()
        val sum = values.measure(Constraints(maxWidth = constraints.maxWidth))
        // Без предела ширины строку только спрашивают, сколько ей надо: всё в одну строку.
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else names.maxIntrinsicWidth(Constraints.Infinity) + space + sum.width
        val beside = width - space - sum.width
        val line = names.maxIntrinsicWidth(Constraints.Infinity)
        val below = if (single) line > beside else large || line > 2 * beside || names.minIntrinsicWidth(Constraints.Infinity) > beside
        val title = names.measure(Constraints.fixedWidth(if (below) width else beside))
        val content = if (below) title.height + sum.height else maxOf(title.height, sum.height)
        val height = constraints.constrainHeight(content)
        layout(width, height) {
            val top = (height - content) / 2
            title.placeRelative(0, if (below) top else (height - title.height) / 2)
            sum.placeRelative(width - sum.width, if (below) top + title.height else (height - sum.height) / 2)
        }
    }
}
