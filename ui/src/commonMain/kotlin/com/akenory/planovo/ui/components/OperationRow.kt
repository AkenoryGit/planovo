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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
    val categoryId = op.categoryId ?: return OpLabel(op.title.ifBlank { "Сверка с банком" }, op.note.ifBlank { null })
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
 * Отметка слева (ТЗ 7, ТЗ дизайна 6) — квадратик ручкой: план — пустой чернилами; прошло — галочка от руки,
 * вылезающая за квадрат; прошедший план без отметки — оранжевый квадрат с «!»; пропущено — крестик карандашом;
 * корректировка — «≈». Всё нарисовано линиями, поэтому со шрифтом телефона не растёт и не обрезается.
 */
@Composable
fun StatusMark(op: Operation, size: Dp = 20.dp) {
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
    val seed = (op.date.toEpochDays().toInt() * 31 + (op.categoryId ?: 0L).toInt() * 7 + op.amount.kopecks.toInt())
    val pen = when {
        op.status == OpStatus.SKIPPED -> n.pencil
        op.needsCheck && !adjustment -> semantic.warning
        else -> n.ink
    }
    Canvas(Modifier.size(size).semantics { contentDescription = description }) {
        val corner = CornerRadius(3.dp.toPx())
        val line = 1.5.dp.toPx()
        val box = Rect(Offset(line / 2f, line / 2f), Size(this.size.width - line, this.size.height - line))
        drawRoundRect(n.sheet, box.topLeft, box.size, corner)
        drawRoundRect(pen, box.topLeft, box.size, corner, style = Stroke(line))
        val w = this.size.width
        val h = this.size.height
        when {
            adjustment -> {
                // «≈»: две волнистые черты.
                for (k in 0..1) {
                    val y = h * (0.40f + 0.22f * k)
                    val path = Path().apply {
                        moveTo(w * 0.24f, y)
                        cubicTo(w * 0.38f, y - h * 0.12f, w * 0.52f, y + h * 0.12f, w * 0.76f, y - h * 0.02f)
                    }
                    drawPath(path, pen, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            op.status == OpStatus.FACT -> handCheck(Rect(Offset.Zero, this.size), pen, seed)
            op.status == OpStatus.SKIPPED -> handCross(Rect(Offset.Zero, this.size), pen, seed, strokeWidth = 1.6.dp.toPx())
            op.needsCheck -> {
                // «!»: черта и точка.
                drawLine(pen, Offset(w / 2f, h * 0.24f), Offset(w / 2f, h * 0.58f), 2.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(pen, 1.3.dp.toPx(), Offset(w / 2f, h * 0.76f))
            }
        }
    }
}

/** Цвет статьи: свой, если задан, иначе из палитры по номеру; у подкатегории — цвет родителя. */
@Composable
fun categoryColor(budget: Budget, categoryId: Long?): Color {
    val palette = LocalSemanticColors.current.categories
    if (categoryId == null) return palette.last()
    val category = budget.category(categoryId)
    val root = category.parentId?.let { budget.category(it) } ?: category
    root.color?.let { return Color(it) }
    val n = palette.size
    return palette[(((root.id % n) + n) % n).toInt()]
}

/** Первая буква статьи «от руки» в кружке, когда у статьи нет значка. */
@Composable
fun LetterBadge(letter: String, color: Color, size: Dp = 32.dp, seed: Int = letter.hashCode()) {
    // Буква — по размеру кружка, без роста со шрифтом телефона.
    val fontSize = with(LocalDensity.current) { (size * 0.62f).toSp() }
    PencilCircle(color, size, seed) { pencil ->
        Text(letter, color = pencil, style = HandText.section.copy(fontSize = fontSize, lineHeight = fontSize))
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
 * Значок статьи (решение Дмитрия, ТЗ дизайна 6): рисунок как цветным карандашом — контур цветом статьи,
 * в неровном кружке от руки и с мазком маркера внутри. Форма кружка своя у каждой статьи (задана её номером)
 * и не меняется от отрисовки к отрисовке. Без иконки — первая буква названия.
 */
@Composable
fun CategoryBadge(budget: Budget, categoryId: Long?, size: Dp = 32.dp) {
    val color = categoryColor(budget, categoryId)
    val seed = (categoryId ?: 0L).toInt()
    val icon = categoryId?.let { budget.iconOf(it) }?.let { CategoryIcons.vector(it) }
    if (icon != null) {
        IconBadge(icon, color, size, seed)
    } else {
        val letter = if (categoryId == null) "±" else initialOf(budget.category(categoryId).name)
        LetterBadge(letter, color, size, seed)
    }
}

/** Иконка «цветным карандашом» в неровном кружке (см. [CategoryBadge]). */
@Composable
fun IconBadge(icon: ImageVector, color: Color, size: Dp = 32.dp, seed: Int = color.hashCode()) {
    PencilCircle(color, size, seed) { pencil ->
        val tilt = 5f * wobble(seed, 30)
        val iconModifier = Modifier.size(size * 0.56f).graphicsLayer { rotationZ = tilt }
        // Второй, бледный оттиск со сдвигом: края чуть неровные, цвет не сплошной — как карандаш.
        Icon(icon, contentDescription = null, tint = pencil.copy(alpha = 0.32f), modifier = iconModifier.offset(0.7.dp, 0.5.dp))
        Icon(icon, contentDescription = null, tint = pencil.copy(alpha = 0.9f), modifier = iconModifier)
    }
}

/** Цвет статьи «карандашом» по бумаге: в тёмной теме — осветлённый (ТЗ дизайна 3). */
@Composable
fun pencilOf(color: Color): Color {
    val s = LocalSemanticColors.current
    val i = s.categories.indexOf(color)
    return if (i >= 0) s.categoryPencils[i] else color
}

/** Неровный кружок цвета статьи с мазком маркера внутри; внутрь кладётся рисунок цветом [content]. */
@Composable
private fun PencilCircle(color: Color, size: Dp, seed: Int, content: @Composable BoxScope.(Color) -> Unit) {
    val pencil = pencilOf(color)
    val dark = LocalNotebook.current.paper.luminance() < 0.5f
    val smear = pencil.copy(alpha = if (dark) 0.24f else 0.18f)
    Box(
        Modifier.size(size).drawBehind {
            val r = this.size.minDimension / 2f
            // Мазок маркера — чуть смещён от центра и сплюснут, как закраска не по линии.
            val dx = r * (0.08f + 0.08f * wobble(seed, 20))
            val dy = r * (0.06f + 0.06f * wobble(seed, 21))
            val w = r * (1.5f + 0.1f * wobble(seed, 22))
            val h = r * (1.3f + 0.1f * wobble(seed, 23))
            drawOval(smear, topLeft = Offset(center.x - w / 2f + dx, center.y - h / 2f + dy), size = Size(w, h))
            handCircle(center, r * 0.88f, pencil, seed, strokeWidth = (r * 0.09f).coerceIn(1.dp.toPx(), 2.dp.toPx()))
        },
        contentAlignment = Alignment.Center,
    ) { content(pencil) }
}

/**
 * Строка операции: отметка, значок статьи, название и заметка, сумма.
 * [onClick] — карточка операции; [onLongClick] — выбор нескольких; [onMark] — касание кружка
 * («прошло как в плане» одним касанием, ТЗ 6); [selected] — строка выбрана.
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
) {
    val label = budget.labelOf(op)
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
            .then(if (selected) Modifier.background(colors.secondaryContainer, RoundedCornerShape(10.dp)) else Modifier)
            .then(clickModifier)
            .heightIn(min = if (dense) 48.dp else 52.dp)
            .padding(vertical = if (dense) 0.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (onMark != null) 4.dp else 10.dp),
    ) {
        if (onMark != null && op.source != OperationSource.ADJUSTMENT && op.source != OperationSource.CUSHION) {
            // Зона касания квадратика — 48 dp (ТЗ 6: доступность).
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        onClickLabel = if (op.status == OpStatus.FACT) "вернуть в план" else "отметить: прошло",
                        role = Role.Checkbox,
                        onClick = onMark,
                    ),
                contentAlignment = Alignment.Center,
            ) { StatusMark(op) }
        } else {
            StatusMark(op)
        }
        CategoryBadge(budget, op.categoryId, size = if (dense) 28.dp else 32.dp)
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
            // Пропущенная — зачёркнута красным маркером от руки, по каждой строке названия.
            var titleLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
            val strikeColor = LocalSemanticColors.current.critical
            Text(
                label.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (skipped) colors.onSurfaceVariant else colors.onSurface,
                maxLines = titleLines(),
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { titleLayout = it },
                modifier = if (skipped) Modifier.handStrike(strikeColor, seed = label.title.hashCode()) { titleLayout } else Modifier,
            )
            label.subtitle?.let {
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
