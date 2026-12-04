package com.akenory.planovo.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.capScale
import kotlinx.datetime.LocalDate
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import kotlinx.datetime.daysUntil
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.remember

/*
 * Общие элементы «Графита» (этап 22; имена — от «Тетради»): строка с пометкой слева, заголовки экрана
 * и раздела, плитка ([Sticky]), итог, ссылка «ещё N». Экраны собираются из них.
 */

/** Стиль заголовка с учётом шрифта телефона: растёт не больше чем до [max]. */
@Composable
@ReadOnlyComposable
fun TextStyle.hand(max: Float = 1.3f): TextStyle = capScale(LocalDensity.current.fontScale, max)

/** День, когда дата стоит на полях: «Сегодня, четверг», «Завтра, пятница», «Вчера, среда», иначе «Суббота». */
fun dayTitle(date: LocalDate, today: LocalDate): String {
    val weekday = com.akenory.planovo.core.text.Words.weekday(date.dayOfWeek)
    return when (today.daysUntil(date)) {
        0 -> "Сегодня, $weekday"
        1 -> "Завтра, $weekday"
        -1 -> "Вчера, $weekday"
        else -> weekday.replaceFirstChar { it.uppercaseChar() }
    }
}

/** Дата на полях: «9.10», «14.10» — число без нуля, месяц двумя цифрами. */
fun marginDate(date: LocalDate): String = "${date.dayOfMonth}.${date.monthNumber.toString().padStart(2, '0')}"

/** Даты на полях растут не больше чем до 120 %: «14.10» должно влезть в 48 dp полей. */
private const val MARGIN_SCALE_MAX = 1.2f

/**
 * Строка: слева — колонка (48 dp) с пометкой [margin], текст — с 56 dp (без пометки — с 16 dp), справа — 16 dp.
 * На правой странице разворота ([LocalMarginRight]) — наоборот: поля и пометка справа.
 * Пометка выравнивается по [marginAlignment] относительно высоты строки.
 */
@Composable
fun MarginRow(
    modifier: Modifier = Modifier,
    margin: (@Composable () -> Unit)? = null,
    marginAlignment: Alignment.Vertical = Alignment.Top,
    content: @Composable () -> Unit,
) {
    val right = LocalMarginRight.current
    Layout(
        content = {
            Box(contentAlignment = Alignment.Center) { margin?.invoke() }
            Box { content() }
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        // «Графит»: колонка пометки (48 dp) — только у строк с пометкой, иначе текст от края с отступом 16 dp.
        val noteColumn = if (margin != null) (Sheet.Margin + 8.dp).roundToPx() else Sheet.TextStart.roundToPx()
        val start = if (right) Sheet.End.roundToPx() else noteColumn
        val end = if (right) noteColumn else Sheet.End.roundToPx()
        val marginWidth = Sheet.Margin.roundToPx()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth.coerceAtLeast(start + end)
        val text = measurables[1].measure(
            Constraints(minWidth = 0, maxWidth = (width - start - end).coerceAtLeast(0), minHeight = 0, maxHeight = constraints.maxHeight),
        )
        val note = measurables[0].measure(Constraints(minWidth = marginWidth, maxWidth = marginWidth, minHeight = 0, maxHeight = constraints.maxHeight))
        val height = maxOf(text.height, note.height, constraints.minHeight)
        layout(width, height) {
            text.place(start, 0)
            note.place(if (right) width - marginWidth else 0, marginAlignment.align(note.height, height))
        }
    }
}

/**
 * Строка с короткой пометкой на полях — датой «9.10» или словом — красной ручкой.
 * [spoken] — как пометку читает TalkBack (null — украшение, не читается: то же сказано в строке).
 * При шрифте от 150 % поля пустые, а пометка встаёт строкой над содержимым (ТЗ дизайна 9).
 */
@Composable
fun MarginRow(
    note: String?,
    modifier: Modifier = Modifier,
    spoken: String? = null,
    color: Color = LocalNotebook.current.pencil,
    content: @Composable () -> Unit,
) {
    val inline = largeFont()
    val noteModifier = if (spoken == null) Modifier.clearAndSetSemantics {} else Modifier.semantics { contentDescription = spoken }
    MarginRow(
        modifier = modifier,
        margin = if (note == null || inline) null else {
            { MarginNote(note, color, noteModifier.padding(top = 12.dp)) }
        },
    ) {
        if (note != null && inline) {
            Column {
                MarginNote(note, color, noteModifier, textAlign = TextAlign.Start)
                content()
            }
        } else {
            content()
        }
    }
}

/** Пометка слева от строки (дата «9.10», слово): мелким серым, по центру. */
@Composable
fun MarginNote(text: String, color: Color = LocalNotebook.current.pencil, modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Center) {
    Text(
        text,
        style = HandText.margin.hand(MARGIN_SCALE_MAX),
        color = color,
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/**
 * Заголовок экрана: крупный жирный, под ним подпись серым, справа — круглые кнопки-значки ([InkIconButton]).
 * Слева — стрелка «назад» ([onBack]) или пометка [note] (дата — украшение: она же есть в подписи).
 */
@Composable
fun ScreenTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    note: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val ink = LocalNotebook.current.text
    // На правой странице разворота поля справа, а «назад» — по-прежнему слева: перед заголовком.
    val backInline = onBack != null && LocalMarginRight.current
    val margin: (@Composable () -> Unit)? = when {
        onBack != null && !backInline -> {
            { BackButton(onBack) }
        }
        note != null && !largeFont() -> {
            { MarginNote(note, modifier = Modifier.clearAndSetSemantics {}.padding(top = 16.dp)) }
        }
        else -> null
    }
    MarginRow(modifier = modifier.padding(top = 8.dp), margin = margin) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (backInline) BackButton(onBack!!)
            Column(Modifier.weight(1f)) {
                WholeWordsText(title, style = HandText.screen.hand(), color = ink, modifier = Modifier.semantics { heading() })
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalNotebook.current.pencil)
                }
            }
            actions()
        }
    }
}

/** «Назад» — стрелка в сером круге; слева от заголовка. */
@Composable
fun BackButton(onBack: () -> Unit) {
    val n = LocalNotebook.current
    Box(
        Modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .background(n.sheet)
            .clickable(role = Role.Button, onClickLabel = null, onClick = onBack)
            .semantics { contentDescription = "Назад" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = n.text, modifier = Modifier.size(20.dp))
    }
}

/** Кнопка-значок в сером круге (справа в заголовке экрана); касание — 48 × 48 dp. */
@Composable
fun InkIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val notebook = LocalNotebook.current
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .background(notebook.sheet)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = notebook.text, modifier = Modifier.size(20.dp))
    }
}

/**
 * Заголовок раздела: полужирный, строка 48 dp; справа может стоять итог («≈ 300 000 ₽ в месяц») или кнопка.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val style = HandText.section.hand()
    val ink = LocalNotebook.current.text
    if (trailing == null) {
        Box(modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text(title, style = style, color = ink, modifier = Modifier.semantics { heading() })
        }
        return
    }
    // Итог справа; не влезает — уходит строкой ниже, а не ломает название.
    FlowRow(modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            title,
            style = style,
            color = ink,
            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 12.dp).semantics { heading() },
        )
        Box(Modifier.align(Alignment.CenterVertically).heightIn(min = 36.dp), contentAlignment = Alignment.Center) { trailing() }
    }
}

/**
 * Плитка (была «листочек»): скругление 24 dp, отступы 16 dp. Обычная — без рамки; с рамкой [border] — когда
 * плитка что-то говорит по смыслу (оранжевая — «внимание», зелёная — «получилось»). [tilt] больше не нужен
 * (остался от «Тетради», уберём в 22.10).
 */
@Composable
fun Sticky(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") tilt: Float = 0f,
    border: Color = Color.Unspecified,
    fill: Color = LocalNotebook.current.sheet,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier
            .clip(shape)
            .background(fill, shape)
            .then(if (border.isSpecified && border != LocalNotebook.current.ink) Modifier.border(1.5.dp, border, shape) else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/**
 * Строка итога: над ней черта 2 dp (итог дня) или двойная черта ([double] — итог раздела и месяца).
 * Слева — [label], справа — сумма [amount] в цвете зоны.
 */
@Composable
fun TotalRow(
    label: String,
    modifier: Modifier = Modifier,
    double: Boolean = false,
    lineColor: Color = LocalNotebook.current.text,
    labelStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    labelColor: Color = LocalNotebook.current.text,
    amount: @Composable () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind { if (double) doubleRule(0f, lineColor) else rule(0f, lineColor) }
            .padding(top = 8.dp)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = labelStyle, color = labelColor, modifier = Modifier.weight(1f))
        amount()
    }
}

/** «ещё 7 · −12 569 ₽» — ссылка салатовым; касание — 48 dp в высоту. */
@Composable
fun MoreLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text,
            style = HandText.more.hand(),
            color = LocalNotebook.current.ink,
        )
    }
}

/**
 * Что сохранится — строкой прямо над «Сохранить» (замечание Дмитрия к 0.8.0): в длинной форме поля уезжают вверх,
 * и без этой строки не видно, что сохраняешь. Слева — значок статьи, если есть.
 */
@Composable
fun SaveLine(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalNotebook.current.text,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Текст, в котором слово не рвётся посередине: если самое длинное слово не влезает в ширину, шрифт мельче
 * (заголовок «Регулярная» на узкой правой странице разворота, крупный шрифт телефона). [modifier] — у текста.
 */
@Composable
fun WholeWordsText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        val widest = remember(text, style, measurer) { text.split(' ').maxOfOrNull { measurer.measure(it, style).size.width } ?: 0 }
        val k = if (constraints.hasBoundedWidth && widest > constraints.maxWidth) constraints.maxWidth.toFloat() / widest * 0.97f else 1f
        Text(text, style = if (k < 1f && style.fontSize.isSpecified) style.copy(fontSize = style.fontSize * k) else style, color = color, modifier = modifier)
    }
}

/**
 * Полоса «сколько пройдено»: серая дорожка и заливка цвета [color] на долю [fraction] (0…1).
 * TalkBack и VoiceOver читают [description] и долю процентами.
 */
@Composable
fun MarkerProgress(fraction: Float, color: Color, description: String, modifier: Modifier = Modifier) {
    val track = LocalNotebook.current.border
    val f = fraction.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 8.dp)
            .clearAndSetSemantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f)
            }
            .drawBehind {
                val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2f)
                drawRoundRect(track, cornerRadius = r)
                if (f > 0f) drawRoundRect(color, size = size.copy(width = maxOf(size.height, size.width * f)), cornerRadius = r)
            },
    )
}
