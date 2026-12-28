@file:OptIn(ExperimentalFoundationApi::class)

package com.akenory.planovo.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

/** Как назвать операцию в списке: статья (или название правила) и подпись — заметка, родительская статья. */
data class OpLabel(val title: String, val subtitle: String?)

fun Budget.labelOf(op: Operation): OpLabel {
    val categoryId = op.categoryId ?: return OpLabel(
        op.title.ifBlank { "Сверка с банком" },
        // Первая строка заметки сверки — карты и суммы для самого приложения; здесь — только написанное человеком.
        (CheckNote.parse(op.note)?.let { check -> check.comment.ifBlank { "по картам, ${Words.short(check.date)}" } } ?: op.note).ifBlank { null },
    )
    val category = category(categoryId)
    val parent = category.parentId?.let { category(it) }
    val title = op.title.ifBlank { category.name }
    val subtitle = listOfNotNull(
        parent?.name,
        category.name.takeIf { op.title.isNotBlank() },
        op.note.ifBlank { null },
    ).joinToString(" · ").ifBlank { null }
    return OpLabel(title, subtitle)
}

/**
 * Бюджет периода под названием: «до 02.01 · осталось из 6 500 ₽» (сумма строки — сколько осталось); null — это не
 * бюджет или он уже отмечен.
 */
@Composable
@ReadOnlyComposable
fun budgetNote(op: Operation): String? {
    val envelope = op.envelope?.takeIf { op.status == OpStatus.PLAN } ?: return null
    return listOfNotNull(
        "до ${Words.short(envelope.to)}".takeIf { envelope.from != envelope.to },
        if (envelope.started) "осталось из ${moneyText(envelope.whole)}" else null,
    ).joinToString(" · ").ifEmpty { null }
}

/** Сумма со знаком для экрана: доход «+», расход «−», корректировка — как есть. */
fun Operation.signed(): Money = when (kind) {
    SectionKind.INCOME -> amount
    SectionKind.EXPENSE -> -amount
    null -> amount
}

/** Цвет суммы операции (ТЗ 7): доход — зелёный, расход — обычный текст, пропущенное — серое. */
@Composable
fun operationColor(op: Operation): Color = when {
    op.status == OpStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    op.source == OperationSource.ADJUSTMENT -> MaterialTheme.colorScheme.onSurfaceVariant
    op.kind == SectionKind.INCOME -> LocalSemanticColors.current.good
    else -> MaterialTheme.colorScheme.onSurface
}

/**
 * Отметка слева (этап 22, «Графит») — круг: план — пустой; прошло — салатовый с галочкой; прошедший план без
 * отметки — оранжевый контур с точкой; пропущено — перечёркнутый круг; корректировка — «≈». Нарисовано линиями,
 * поэтому со шрифтом телефона не растёт и не обрезается.
 */
@Composable
fun StatusMark(op: Operation, size: Dp = 24.dp) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val adjustment = op.source == OperationSource.ADJUSTMENT
    val description = when {
        adjustment -> "сверка с банком"
        op.status == OpStatus.FACT -> "прошло"
        op.status == OpStatus.SKIPPED -> "пропущено"
        op.needsCheck -> "не отмечено"
        else -> "план"
    }
    Canvas(Modifier.size(size).semantics { contentDescription = description }) {
        val line = 2.dp.toPx()
        val r = this.size.minDimension / 2f
        val w = this.size.width
        val h = this.size.height
        val box = Rect(Offset.Zero, this.size)
        when {
            adjustment -> {
                drawCircle(n.border, r - line / 2f, style = Stroke(line))
                for (k in 0..1) {
                    val y = h * (0.42f + 0.18f * k)
                    val path = Path().apply {
                        moveTo(w * 0.28f, y)
                        cubicTo(w * 0.40f, y - h * 0.09f, w * 0.56f, y + h * 0.09f, w * 0.72f, y - h * 0.01f)
                    }
                    drawPath(path, n.pencil, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            op.status == OpStatus.FACT -> {
                drawCircle(n.accent, r)
                handCheck(box, n.onAccent, strokeWidth = 2.4.dp.toPx())
            }
            op.status == OpStatus.SKIPPED -> {
                drawCircle(n.border, r - line / 2f, style = Stroke(line))
                handCross(box, n.pencil, strokeWidth = 2.dp.toPx())
            }
            op.needsCheck -> {
                drawCircle(semantic.warning, r - line / 2f, style = Stroke(line))
                drawCircle(semantic.warning, r * 0.36f)
            }
            else -> drawCircle(n.border, r - line / 2f, style = Stroke(line))
        }
    }
}

/**
 * Галочка выбора («Разбор», сверка): скруглённый квадрат — в отличие от круга «прошло», это ещё не отметка, а то,
 * что войдёт в кнопку под списком.
 */
@Composable
fun SelectMark(checked: Boolean, size: Dp = 24.dp) {
    val n = LocalNotebook.current
    Canvas(Modifier.size(size)) {
        val line = 2.dp.toPx()
        val corner = CornerRadius(7.dp.toPx())
        if (checked) {
            drawRoundRect(n.accent, cornerRadius = corner)
            handCheck(Rect(Offset.Zero, this.size), n.onAccent, strokeWidth = 2.4.dp.toPx())
        } else {
            drawRoundRect(
                n.pencil,
                topLeft = Offset(line / 2f, line / 2f),
                size = Size(this.size.width - line, this.size.height - line),
                cornerRadius = corner,
                style = Stroke(line),
            )
        }
    }
}

/**
 * Цвет статьи: свой, если задан (у подкатегории — цвет родителя); иначе — цвет группы её иконки
 * (этап 22); без иконки — из палитры по номеру.
 */
@Composable
fun categoryColor(budget: Budget, categoryId: Long?): Color {
    val semantic = LocalSemanticColors.current
    val palette = semantic.categories
    if (categoryId == null) return semantic.groupInk.lastOrNull() ?: palette.last()
    val category = budget.category(categoryId)
    val root = category.parentId?.let { budget.category(it) } ?: category
    root.color?.let { return Color(it) }
    budget.iconOf(categoryId)?.let { CategoryIcons.groupOf(it) }?.let { g -> semantic.groupInk.getOrNull(g)?.let { return it } }
    val n = palette.size
    return palette[(((root.id % n) + n) % n).toInt()]
}

/** Первая буква статьи в плитке, когда у статьи нет значка. */
@Composable
fun LetterBadge(letter: String, color: Color, size: Dp = 32.dp, seed: Int = letter.hashCode()) {
    // Буква — по размеру плитки, без роста со шрифтом телефона.
    val fontSize = with(LocalDensity.current) { (size * 0.46f).toSp() }
    BadgeTile(color, size) { ink ->
        Text(letter, color = ink, style = HandText.section.copy(fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.SemiBold))
    }
}

/** Первая буква названия для значка. */
fun initialOf(name: String): String = (name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() ?: '•').toString()

/**
 * Иконка статьи: своя (выбрана в меню «Категории») или подобранная по названию;
 * у подкатегории без своей — иконка родителя. null — подобрать не удалось (тогда буква).
 */
fun Budget.iconOf(categoryId: Long): String? {
    val c = category(categoryId)
    c.icon?.takeIf { CategoryIcons.has(it) }?.let { return it }
    CategoryIcons.defaultFor(c.name)?.let { return it }
    return c.parentId?.let { iconOf(it) }
}

/**
 * Значок статьи (этап 22, «Графит»): рисунок цвета группы статьи в скруглённой плитке того же цвета,
 * прозрачной. Без иконки — первая буква названия.
 */
@Composable
fun CategoryBadge(budget: Budget, categoryId: Long?, size: Dp = 32.dp) {
    val color = categoryColor(budget, categoryId)
    val icon = categoryId?.let { budget.iconOf(it) }?.let { CategoryIcons.vector(it) }
    if (icon != null) {
        IconBadge(icon, color, size)
    } else {
        val letter = if (categoryId == null) "±" else initialOf(budget.category(categoryId).name)
        LetterBadge(letter, color, size)
    }
}

/** Иконка в плитке цвета [color] (см. [CategoryBadge]). */
@Composable
fun IconBadge(icon: ImageVector, color: Color, size: Dp = 32.dp, seed: Int = color.hashCode()) {
    BadgeTile(color, size) { ink ->
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(size * 0.54f))
    }
}

/** Цвет статьи для рисунка: свои цвета палитры в тёмной теме — осветлённые; цвета групп — как есть. */
@Composable
fun pencilOf(color: Color): Color {
    val s = LocalSemanticColors.current
    val i = s.categories.indexOf(color)
    return if (i >= 0) s.categoryPencils[i] else color
}

/** Скруглённая плитка цвета статьи (прозрачная); внутрь кладётся рисунок цветом [content]. */
@Composable
private fun BadgeTile(color: Color, size: Dp, content: @Composable BoxScope.(Color) -> Unit) {
    val ink = pencilOf(color)
    val dark = LocalNotebook.current.paper.luminance() < 0.5f
    Box(
        Modifier.size(size).background(ink.copy(alpha = if (dark) 0.18f else 0.14f), RoundedCornerShape(size * 0.32f)),
        contentAlignment = Alignment.Center,
    ) { content(ink) }
}

/**
 * Строка операции: отметка, значок статьи, название и заметка, сумма.
 * [onClick] — карточка операции; [onLongClick] — выбор нескольких; [onMark] — касание кружка
 * («прошло как в плане» одним касанием, ТЗ 6); [selected] — строка выбрана. [checked] — вместо отметки галочка
 * выбора ([SelectMark]), [onMark] её переключает; [day] — подпись дня, когда список не разбит по дням.
 */
@Composable
fun OperationRow(
    op: Operation,
    budget: Budget,
    modifier: Modifier = Modifier,
    dense: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onMark: (() -> Unit)? = null,
    selected: Boolean = false,
    checked: Boolean? = null,
    day: String? = null,
) {
    val label = budget.labelOf(op)
    val subtitle = listOfNotNull(day, budgetNote(op), label.subtitle).joinToString(" · ").ifEmpty { null }
    val skipped = op.status == OpStatus.SKIPPED
    val colors = MaterialTheme.colorScheme
    val clickModifier = if (onClick != null || onLongClick != null) {
        Modifier.combinedClickable(onClick = { onClick?.invoke() }, onLongClick = onLongClick)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.background(LocalNotebook.current.highlight, RoundedCornerShape(16.dp)) else Modifier)
            .then(clickModifier)
            .heightIn(min = if (dense) 48.dp else 52.dp)
            .padding(vertical = if (dense) 0.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (onMark != null) 4.dp else 10.dp),
    ) {
        if (onMark != null && op.source != OperationSource.ADJUSTMENT && op.source != OperationSource.CUSHION) {
            // Зона касания кружка — 48 dp (ТЗ 6: доступность).
            val touch = if (checked != null) {
                Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = { onMark() })
                    .semantics { contentDescription = "${label.title} — прошло" }
            } else {
                Modifier.clickable(
                    onClickLabel = when {
                        op.status == OpStatus.FACT -> "вернуть в план"
                        op.isRunning -> "потратили или нет"
                        else -> "отметить: прошло"
                    },
                    role = Role.Checkbox,
                    onClick = onMark,
                )
            }
            Box(Modifier.size(48.dp).clip(CircleShape).then(touch), contentAlignment = Alignment.Center) {
                if (checked != null) SelectMark(checked) else StatusMark(op)
            }
        } else {
            StatusMark(op)
        }
        CategoryBadge(budget, op.categoryId, size = if (dense) 32.dp else 40.dp)
        Spacer(Modifier.width(if (onMark != null) 6.dp else 0.dp))
        // Шрифт от 150 %: сумма — под названием, иначе название рвётся посреди слова (ТЗ дизайна 9).
        val large = largeFont()
        val amount: @Composable (Modifier) -> Unit = { m ->
            Amount(
                op.signed(),
                style = MoneyText.list,
                modifier = m,
                color = operationColor(op),
                showPlus = op.kind != SectionKind.EXPENSE,
                strike = skipped,
            )
        }
        Column(Modifier.weight(1f)) {
            // Пропущенная — бледная и зачёркнута, по каждой строке названия.
            var titleLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
            val strikeColor = LocalNotebook.current.pencil
            Text(
                label.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (skipped) colors.onSurfaceVariant else colors.onSurface,
                maxLines = titleLines(),
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { titleLayout = it },
                modifier = if (skipped) Modifier.handStrike(strikeColor, seed = label.title.hashCode()) { titleLayout } else Modifier,
            )
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = if (large) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (large) amount(Modifier.align(Alignment.End))
        }
        if (!large) amount(Modifier)
    }
}
