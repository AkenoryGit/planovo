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
import androidx.compose.runtime.remember

/*
 * Общие элементы тетради (ТЗ дизайна 6): строка с полями и пометкой на полях, заголовки экрана
 * и раздела, листочек, итог с чертой, рукописная ссылка «ещё N». Экраны собираются из них.
 */

/** Рукописный стиль с учётом шрифта телефона: растёт не больше чем до 130 % (ТЗ дизайна 9). */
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
 * Строка листа: слева — поля (48 dp) с пометкой [margin], текст — с 60 dp, справа — 16 dp.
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
        val start = (if (right) Sheet.End else Sheet.TextStart).roundToPx()
        val end = (if (right) Sheet.TextStart else Sheet.End).roundToPx()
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
    color: Color = LocalSemanticColors.current.critical,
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

/** Пометка на полях: Caveat 20 красной ручкой, по центру полей. */
@Composable
fun MarginNote(text: String, color: Color = LocalSemanticColors.current.critical, modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Center) {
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
 * Заголовок экрана (ТЗ дизайна 6): Caveat 40 чернилами, под ним подпись карандашом, справа — кнопки-значки
 * в рамке ([InkIconButton]). На полях — стрелка «назад» ([onBack]) или пометка [note] (дата — украшение:
 * она же есть в подписи).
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
    val ink = LocalNotebook.current.ink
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

/** «Назад» — стрелка чернилами; на полях или (на правой странице разворота) перед заголовком. */
@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = LocalNotebook.current.ink)
    }
}

/** Кнопка-значок в квадратной рамке чернилами (справа в заголовке экрана); касание — 48 × 48 dp. */
@Composable
fun InkIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val notebook = LocalNotebook.current
    val shape = RoundedCornerShape(8.dp)
    // Не IconButton: тот обрезает содержимое кругом, а рамка здесь квадратная.
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(shape)
            .background(notebook.sheet)
            .border(1.5.dp, notebook.ink, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = notebook.ink, modifier = Modifier.size(22.dp))
    }
}

/**
 * Заголовок раздела (ТЗ дизайна 6): Caveat 28 чернилами, строка в две клетки; справа может стоять итог
 * («≈ 300 000 ₽ в месяц») или кнопка. Фона и рамки нет.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val style = HandText.section.hand()
    val ink = LocalNotebook.current.ink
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
 * Листочек (ТЗ дизайна 6): белый прямоугольник с рамкой 1,5 dp и углами 4 dp. Наклон [tilt] (±1°) — только
 * у «Дна», «Сверх плана» и «Отменить»; при шрифте от 150 % листочек ровный. Цвет рамки — по смыслу.
 */
@Composable
fun Sticky(
    modifier: Modifier = Modifier,
    tilt: Float = 0f,
    border: Color = LocalNotebook.current.ink,
    fill: Color = LocalNotebook.current.sheet,
    content: @Composable ColumnScope.() -> Unit,
) {
    val angle = if (largeFont()) 0f else tilt
    val shape = RoundedCornerShape(4.dp)
    Column(
        modifier
            .graphicsLayer { rotationZ = angle }
            .background(fill, shape)
            .border(1.5.dp, border, shape)
            .padding(12.dp),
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

/** «ещё 7 · −12 569 ₽» — рукописная ссылка чернилами, подчёркнутая (ТЗ дизайна 6); касание — 48 dp в высоту. */
@Composable
fun MoreLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text,
            style = HandText.more.hand().copy(textDecoration = TextDecoration.Underline),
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
 * Полоса «сколько пройдено» (экран «Цели»): дорожка карандашом и заливка маркером цвета [color] на долю
 * [fraction] (0…1). TalkBack и VoiceOver читают [description] и долю процентами.
 */
@Composable
fun MarkerProgress(fraction: Float, color: Color, description: String, modifier: Modifier = Modifier) {
    val track = LocalNotebook.current.pencil.copy(alpha = 0.22f)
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
