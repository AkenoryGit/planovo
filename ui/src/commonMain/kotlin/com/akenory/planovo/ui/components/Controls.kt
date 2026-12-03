package com.akenory.planovo.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.currentCompositeKeyHash
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth

/*
 * Элементы управления тетради (ТЗ дизайна 6): кнопки, выбор варианта словами с овалом, чипы статей
 * и дат, строка для записи. Параметры — как у кнопок и полей Material, которые они заменяют.
 */

/** Углы кнопок — 6 dp: «кнопка нарисована от руки по линейке», не таблетка. */
private val ButtonShape = RoundedCornerShape(6.dp)

/** Цвета кнопок тетради. */
object InkButtons {
    /** Основная: заливка чернилами, белый текст; недоступная — карандашом. */
    @Composable
    fun ink(): ButtonColors {
        val n = LocalNotebook.current
        return ButtonDefaults.buttonColors(
            containerColor = n.ink,
            contentColor = n.onInk,
            disabledContainerColor = n.grid,
            disabledContentColor = n.pencil,
        )
    }

    /** Вторичная — рамка и текст чернилами ([color] — другой ручкой, например красной). */
    @Composable
    fun outline(color: Color = LocalNotebook.current.ink): ButtonColors = ButtonDefaults.outlinedButtonColors(
        containerColor = Color.Transparent,
        contentColor = color,
        disabledContentColor = LocalNotebook.current.pencil,
    )

    /** Текстовая — подчёркнутое слово чернилами ([color] — другой ручкой). */
    @Composable
    fun pen(color: Color = LocalNotebook.current.ink): ButtonColors = ButtonDefaults.textButtonColors(
        contentColor = color,
        disabledContentColor = LocalNotebook.current.pencil,
    )

    /** Опасное действие — красной ручкой. */
    @Composable
    fun danger(): ButtonColors = pen(LocalSemanticColors.current.critical)
}

/** Основная кнопка (ТЗ дизайна 6): заливка чернилами, белый текст, углы 6 dp, не ниже 48 dp. */
@Composable
fun InkButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = InkButtons.ink(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = ButtonShape,
        colors = colors,
        elevation = null,
        contentPadding = contentPadding,
        content = content,
    )
}

/** Вторичная кнопка: рамка 1,5 dp тем же цветом, что и текст; недоступная — карандашом. */
@Composable
fun OutlineButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = InkButtons.outline(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = ButtonShape,
        colors = colors,
        border = BorderStroke(1.5.dp, if (enabled) colors.contentColor else colors.disabledContentColor.copy(alpha = 0.6f)),
        contentPadding = contentPadding,
        content = content,
    )
}

/** Текстовая кнопка — подчёркнутое слово ручкой [colors] (по умолчанию — чернилами). */
@Composable
fun PenButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = InkButtons.pen(),
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(onClick = onClick, modifier = modifier, enabled = enabled, colors = colors, contentPadding = contentPadding) {
        ProvideTextStyle(LocalTextStyleUnderlined()) { content() }
    }
}

@Composable
private fun LocalTextStyleUnderlined(): TextStyle =
    androidx.compose.material3.LocalTextStyle.current.copy(textDecoration = TextDecoration.Underline)

/**
 * Ряд вариантов словами (ТЗ дизайна 6: «Расход / Доход», «Лента / Месяц», период, горизонт) —
 * вместо сегментных кнопок. Слова не влезают в строку — переносятся.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChoiceRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) { content() }
}

/**
 * Вариант словом: выбранный — чернилами и обведён овалом от руки, остальные — карандашом.
 * TalkBack читает «выбрано».
 */
@Composable
fun RowScope.ChoiceWord(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
) {
    val n = LocalNotebook.current
    val color = when {
        !enabled -> n.pencil.copy(alpha = 0.6f)
        selected -> n.ink
        else -> n.pencil
    }
    val seed = currentCompositeKeyHash
    Box(
        modifier
            .align(Alignment.CenterVertically)
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .selectedWords(selected)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides color) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)) {
                Box(Modifier.handCircled(selected, n.ink, seed).padding(horizontal = 8.dp, vertical = 3.dp)) { label() }
            }
        }
    }
}

/**
 * Чип статьи или даты (ТЗ дизайна 6): слово в тонкой рамке, углы 4 dp; выбранный — заливка чернилами,
 * белый текст. Касание — не меньше 48 × 48 dp. Параметры — как у FilterChip.
 */
@Composable
fun NoteChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val n = LocalNotebook.current
    val shape = RoundedCornerShape(4.dp)
    val content = when {
        !enabled -> n.pencil.copy(alpha = 0.6f)
        selected -> n.onInk
        else -> n.text
    }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            // Зазор между рядами чипов, когда крупный шрифт сделал чип выше 48 dp (иначе ряды слипаются).
            .padding(vertical = 3.dp)
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(if (selected) n.ink else n.sheet)
            .border(1.dp, if (selected) n.ink else n.pencil.copy(alpha = 0.7f), shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.Checkbox,
                interactionSource = remember { MutableInteractionSource() },
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
            )
            .selectedWords(selected)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)) {
                if (leadingIcon != null) Box(contentAlignment = Alignment.Center) { leadingIcon() }
                label()
            }
        }
    }
}

/** Цвета строки для записи: без фона, линия снизу карандашом, в фокусе — чернилами, ошибка — красной ручкой. */
@Composable
fun writeFieldColors(): TextFieldColors {
    val n = LocalNotebook.current
    val critical = LocalSemanticColors.current.critical
    return TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        errorContainerColor = Color.Transparent,
        focusedIndicatorColor = n.ink,
        unfocusedIndicatorColor = n.pencil,
        disabledIndicatorColor = n.pencil.copy(alpha = 0.4f),
        errorIndicatorColor = critical,
        focusedLabelColor = n.ink,
        unfocusedLabelColor = n.pencil,
        errorLabelColor = critical,
        cursorColor = n.ink,
        errorCursorColor = critical,
        focusedTextColor = n.text,
        unfocusedTextColor = n.text,
        focusedSupportingTextColor = n.pencil,
        unfocusedSupportingTextColor = n.pencil,
        errorSupportingTextColor = critical,
        focusedPlaceholderColor = n.pencil,
        unfocusedPlaceholderColor = n.pencil,
        focusedSuffixColor = n.pencil,
        unfocusedSuffixColor = n.pencil,
        focusedPrefixColor = n.pencil,
        unfocusedPrefixColor = n.pencil,
        focusedTrailingIconColor = n.ink,
        unfocusedTrailingIconColor = n.pencil,
        focusedLeadingIconColor = n.ink,
        unfocusedLeadingIconColor = n.pencil,
    )
}

/**
 * Строка для записи (ТЗ дизайна 6) вместо поля с рамкой: подпись карандашом над текстом, текст 15 sp,
 * линия снизу (в фокусе — чернилами), ошибка — красная линия и пояснение красной ручкой; фона и рамки нет.
 * Параметры — как у OutlinedTextField.
 *
 * Текст и курсор поле держит само, а модели экрана отдаёт каждый новый текст. Её ответ иногда приходит
 * кадром позже: на iPhone в шторке (её содержимое — отдельная композиция) поле успевало нарисоваться
 * со старым текстом, курсор уходил в начало, и буквы шли перед первой — «риветп» вместо «привет»
 * (замечание Марины 21.10). Поэтому, пока человек печатает, старый текст из модели поле не сбрасывает;
 * текст модели берётся, когда он новый снаружи (очистили, подставили) или когда модель поправила ввод
 * по-своему (только цифры в коде) — через [SETTLE_MS] после последней буквы.
 */
@Composable
fun WriteField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    /** Текст поля; коды и суммы — моноширинным. */
    textStyle: TextStyle = androidx.compose.material3.LocalTextStyle.current,
) {
    var local by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // Человек печатает, а модель ещё не ответила: её прежний текст — не повод сбрасывать поле.
    var typing by remember { mutableStateOf(false) }
    val external = !typing && value != local.text
    val shown = if (external) TextFieldValue(value, TextRange(value.length)) else local
    if (external) SideEffect { local = shown }
    LaunchedEffect(local.text, typing) {
        if (!typing) return@LaunchedEffect
        delay(SETTLE_MS)
        typing = false
    }
    TextField(
        value = shown,
        onValueChange = { v ->
            val changed = v.text != shown.text
            local = v
            if (changed) {
                typing = true
                onValueChange(v.text)
            }
        },
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        prefix = prefix,
        suffix = suffix,
        supportingText = supportingText,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = RectangleShape,
        colors = writeFieldColors(),
    )
}

/** Сколько ждать после последней буквы, прежде чем принять текст модели, если он разошёлся с полем. */
private const val SETTLE_MS = 400L

/** Пара кнопок: в ряд пополам, а при крупном шрифте — друг под другом во всю ширину, чтобы слова не рвались. */
@Composable
fun ButtonPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (largeFont()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.fillMaxWidth().heightIn(min = 48.dp))
            second(Modifier.fillMaxWidth().heightIn(min = 48.dp))
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.weight(1f).heightIn(min = 48.dp))
            second(Modifier.weight(1f).heightIn(min = 48.dp))
        }
    }
}
