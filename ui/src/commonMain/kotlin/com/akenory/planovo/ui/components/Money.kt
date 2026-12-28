package com.akenory.planovo.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isSpecified
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.ui.theme.LocalSemanticColors
import androidx.compose.ui.text.TextLayoutResult

/** «Глаз» на главной (ТЗ 6): суммы заменяются точками — для людных мест. */
val LocalHideAmounts = compositionLocalOf { false }

/** Сумма для показа: «−232 594 ₽» или точки, если суммы скрыты. */
@Composable
@ReadOnlyComposable
fun moneyText(m: Money, showPlus: Boolean = false, compact: Boolean = false, kopecks: Boolean = false): String = when {
    LocalHideAmounts.current -> "•••••${Money.NBSP}₽"
    compact -> m.formatCompact()
    else -> m.format(withKopecks = kopecks, showPlus = showPlus)
}

/** Цвет зоны остатка (ТЗ 7). */
@Composable
@ReadOnlyComposable
fun zoneColor(zone: Zone): Color {
    val s = LocalSemanticColors.current
    return when (zone) {
        Zone.OK -> s.good
        Zone.BELOW_MINIMUM -> s.warning
        Zone.BELOW_LIMIT -> s.critical
    }
}

@Composable
@ReadOnlyComposable
fun balanceColor(budget: Budget, balance: Money): Color = zoneColor(budget.zoneOf(balance))

/** Как сумму прочтёт TalkBack: «минус двести тридцать две тысячи пятьсот девяносто четыре рубля». */
@Composable
@ReadOnlyComposable
fun spokenMoney(m: Money, showPlus: Boolean = false): String =
    if (LocalHideAmounts.current) "сумма скрыта" else Spoken.money(m, showPlus = showPlus)

/**
 * Сумма одной строкой, цифры ровным столбиком. TalkBack читает её словами.
 * Не обрезается: если не влезает по ширине (крупный шрифт в настройках телефона), шрифт суммы уменьшается.
 */
@Composable
fun Amount(
    money: Money,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    showPlus: Boolean = false,
    strike: Boolean = false,
    /** Плавная смена числа после правки — 200 мс (ТЗ 7). */
    animate: Boolean = false,
    /** С копейками — в карточке операции (ТЗ 7). */
    kopecks: Boolean = false,
) {
    val text = moneyText(money, showPlus, kopecks = kopecks)
    val spoken = spokenMoney(money, showPlus)
    val described = modifier.clearAndSetSemantics { contentDescription = spoken }
    val resolved = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color
    val strikeColor = com.akenory.planovo.ui.theme.LocalNotebook.current.pencil
    val draw: @Composable (String) -> Unit = { t ->
        var shrink by remember(t, style) { mutableFloatStateOf(1f) }
        var ready by remember(t, style) { mutableStateOf(false) }
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val canShrink = style.fontSize.isSpecified
        Text(
            text = t,
            style = if (shrink < 1f && canShrink) style.copy(fontSize = style.fontSize * shrink) else style,
            color = resolved,
            maxLines = 1,
            overflow = TextOverflow.Visible,
            softWrap = false,
            onTextLayout = { r ->
                layout = r
                if (r.didOverflowWidth && canShrink && shrink > MIN_SHRINK) shrink *= 0.9f else ready = true
            },
            // Пока подбирается размер — не рисуем, чтобы сумма не мигала обрезанной. Пропущенная — зачёркнута
            // серой чертой (как название).
            modifier = Modifier
                .drawWithContent { if (ready) drawContent() }
                .then(if (strike) Modifier.handStrike(strikeColor, seed = t.hashCode()) { layout } else Modifier),
        )
    }
    if (animate) {
        AnimatedContent(
            targetState = text,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
            label = "сумма",
            modifier = described,
        ) { draw(it) }
    } else {
        Box(described) { draw(text) }
    }
}

/** Меньше половины размера сумму не уменьшаем — лучше перенести раскладку. */
internal const val MIN_SHRINK = 0.5f
