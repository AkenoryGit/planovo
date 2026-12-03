@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.akenory.planovo.ui.edit

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.ui.components.PlanovoIcons
import com.akenory.planovo.ui.theme.Fonts
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.NoteDialog
import androidx.compose.material3.DatePickerDefaults
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.handUnderline
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.ui.components.CategoryBadge
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check

/**
 * Своя цифровая клавиатура (ТЗ 6, ТЗ дизайна 6) — как у калькулятора (замечание Дмитрия к 0.8.2: прежняя
 * с отдельной кнопкой «Сохранить» занимала пол-экрана). Четыре столбца: цифры, «,», «0» и «000»; справа —
 * «стереть» (долгое нажатие — всё), «+» и высокая «✓» — сохранить. Клавиши — клетки с тонкой рамкой,
 * цифры JetBrains Mono 22, растут со шрифтом телефона не больше чем до 130 %.
 */
@Composable
fun AmountKeypad(
    onKey: (Char) -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
    doneEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val n = LocalNotebook.current
    val keyStyle = TextStyle(fontFamily = Fonts.money, fontSize = 22.sp, fontWeight = FontWeight.SemiBold).hand()
    val columns = listOf("147,", "2580", "369\u0000")
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
        columns.forEach { column ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KeyGap)) {
                column.forEach { key ->
                    if (key == '\u0000') {
                        // «000» — три нуля одним касанием: суммы чаще круглые.
                        Key("три нуля", onClick = { repeat(3) { onKey('0') } }) { Text("000", style = keyStyle, color = n.text) }
                    } else {
                        val digit = key in '0'..'9'
                        Key(if (key == ',') "запятая" else key.toString(), onClick = { onKey(key) }) {
                            Text(key.toString(), style = keyStyle, color = if (digit) n.text else n.ink)
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KeyGap)) {
            Key("Стереть", onClick = { onKey(AmountInput.BACKSPACE) }, onLongClick = onClear) {
                Icon(PlanovoIcons.Backspace, contentDescription = null, tint = n.ink)
            }
            Key("плюс", onClick = { onKey('+') }) { Text("+", style = keyStyle, color = n.ink) }
            // «✓» — сохранить: залита чернилами, пока сохранять нечего — бледная.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(KeyHeight * 2 + KeyGap)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (doneEnabled) n.ink else n.ink.copy(alpha = 0.18f))
                    .clickable(enabled = doneEnabled, role = Role.Button, onClick = onDone)
                    .semantics { contentDescription = "Сохранить" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = if (doneEnabled) n.onInk else n.pencil, modifier = Modifier.size(30.dp))
            }
        }
    }
}

private val KeyHeight = 48.dp
private val KeyGap = 6.dp

/** Клавиша-клетка: тонкая рамка карандашом на белом листочке; [description] — для TalkBack. */
@Composable
private fun Key(description: String, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val n = LocalNotebook.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(KeyHeight)
            .clip(RoundedCornerShape(3.dp))
            .background(n.sheet)
            .border(1.dp, n.pencil.copy(alpha = 0.45f), RoundedCornerShape(3.dp))
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * Набранная сумма крупно (38 sp, ТЗ дизайна 7) с волной в цвете суммы; при сложении — итог «= 470 ₽»
 * карандашом под ней. Справа — «стереть»: касание — последний знак, долгое нажатие — всё.
 */
@Composable
fun AmountDisplay(
    text: String,
    color: Color,
    onKey: (Char) -> Unit,
    onClear: () -> Unit,
    backspace: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val n = LocalNotebook.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val shown = if (text.isEmpty()) n.pencil else color
            Text(
                (if (text.isEmpty()) "0" else AmountInput.display(text)) + "${Money.NBSP}₽",
                // Со шрифтом телефона растёт не больше чем до 130 %, как и цифры клавиатуры: иначе «350 + 120 ₽» не влезает.
                style = MoneyText.hero.hand(),
                color = shown,
                maxLines = 2,
                modifier = Modifier.handUnderline(shown, seed = 11, fraction = 0.96f).padding(bottom = 8.dp),
            )
            if (AmountInput.hasSum(text)) {
                AmountInput.parse(text)?.let {
                    Text("= ${it.format(withKopecks = it.kopecks % 100 != 0L)}", style = MoneyText.list, color = n.pencil)
                }
            }
        }
        // «Стереть» — здесь, только если его нет на клавиатуре.
        if (backspace) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .combinedClickable(onClick = { onKey(AmountInput.BACKSPACE) }, onLongClick = onClear)
                    .semantics { contentDescription = "Стереть" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(PlanovoIcons.Backspace, contentDescription = null, tint = n.ink)
            }
        }
        trailing?.invoke()
    }
}

private const val DAY_MS = 86_400_000L

/** Выбор даты в пределах [first]…[last] (ТЗ 6: дата за горизонтом недоступна). */
@Composable
fun PickDateDialog(
    initial: LocalDate,
    first: LocalDate,
    last: LocalDate,
    confirmText: String,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val range = first.toEpochDays()..last.toEpochDays()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.toEpochDays().coerceIn(range) * DAY_MS,
        yearRange = first.year..last.year,
        selectableDates = remember(range) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = (utcTimeMillis / DAY_MS).toInt() in range
                override fun isSelectableYear(year: Int): Boolean = year in first.year..last.year
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            PenButton(
                onClick = { state.selectedDateMillis?.let { onPick(LocalDate.fromEpochDays((it / DAY_MS).toInt())) } },
                enabled = state.selectedDateMillis != null,
            ) { Text(confirmText) }
        },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
        // Системный выбор даты, перекрашенный в тетрадь: белый листочек, выбранный день — чернилами.
        shape = RoundedCornerShape(4.dp),
        colors = DatePickerDefaults.colors(containerColor = LocalNotebook.current.sheet),
        tonalElevation = 0.dp,
    ) {
        DatePicker(
            state = state,
            showModeToggle = false,
            colors = DatePickerDefaults.colors(containerColor = LocalNotebook.current.sheet),
        )
    }
}

/**
 * Вопрос у регулярной (ТЗ 5.3): «Только этот раз или все следующие?».
 * [allText] — пусто, если «все следующие» здесь нельзя (у «каждый день» переносить нечего).
 */
@Composable
fun ScopeDialog(
    title: String,
    text: String?,
    thisText: String,
    allText: String?,
    onThis: () -> Unit,
    onAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = if (text != null) { { Text(text) } } else null,
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                PenButton(onClick = onThis) { Text(thisText, textAlign = TextAlign.End) }
                if (allText != null) PenButton(onClick = onAll) { Text(allText, textAlign = TextAlign.End) }
                PenButton(onClick = onDismiss) { Text("Отмена") }
            }
        },
        modifier = Modifier.padding(horizontal = 8.dp),
    )
}

/** Вариант в [ChoiceDialog]: подпись, пояснение под ней и действие. */
class Choice(val title: String, val hint: String? = null, val danger: Boolean = false, val onClick: () -> Unit)

/** Вопрос с несколькими вариантами («С какой даты применить?», «Удалить регулярную?»). */
@Composable
fun ChoiceDialog(title: String, text: String?, choices: List<Choice>, onDismiss: () -> Unit) {
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (text != null) Text(text, modifier = Modifier.padding(bottom = 8.dp))
                // Варианты — листочки в тонкой рамке; опасный — красной ручкой.
                choices.forEach { c ->
                    val n = LocalNotebook.current
                    val pen = if (c.danger) com.akenory.planovo.ui.theme.LocalSemanticColors.current.critical else n.ink
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(n.sheet)
                            .border(1.dp, pen.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button, onClick = c.onClick)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(c.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = pen)
                        c.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = n.pencil) }
                    }
                }
            }
        },
        confirmButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/**
 * Статья в редакторе (регулярная, покупка): значок, название, а под ним раздел карандашом — на строке
 * для записи, справа подчёркнутое «Выбрать». Касание — выбор статьи.
 */
@Composable
fun CategoryLine(budget: Budget, categoryId: Long?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "выбрать статью", role = Role.Button, onClick = onClick)
            .drawBehind {
                val y = size.height - 0.5.dp.toPx()
                drawLine(n.pencil, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (categoryId != null) {
            CategoryBadge(budget, categoryId, size = 32.dp)
            val c = budget.category(categoryId)
            val parent = c.parentId?.let { budget.category(it).name }
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.bodyLarge, color = n.text)
                Text(listOfNotNull(parent, budget.sectionOf(categoryId).name).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = n.pencil)
            }
        } else {
            Text("Статья", style = MaterialTheme.typography.bodyLarge, color = n.pencil, modifier = Modifier.weight(1f))
        }
        Text("Выбрать", style = MaterialTheme.typography.labelLarge.copy(textDecoration = TextDecoration.Underline), color = n.ink)
    }
}
