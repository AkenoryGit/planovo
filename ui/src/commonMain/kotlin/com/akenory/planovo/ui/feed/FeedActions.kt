@file:OptIn(ExperimentalMaterial3Api::class)

package com.akenory.planovo.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.edit.canMoveFrom
import com.akenory.planovo.core.edit.isEditable
import com.akenory.planovo.core.edit.isRule
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.moveFrom
import com.akenory.planovo.core.edit.ruleOf
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.edit.ScopeDialog
import com.akenory.planovo.ui.edit.find
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.theme.LocalSemanticColors
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import com.akenory.planovo.ui.components.handCheck
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import kotlin.time.TimeSource


/** Часы для «один жест — одно действие»: монотонные, не зависят от перевода часов телефона. */
private val Uptime = TimeSource.Monotonic.markNow()
/** Что можно сделать с операцией в ленте. */
class OpActions(
    val open: (Operation) -> Unit,
    val toggleDone: (Operation) -> Unit,
    val move: (Operation) -> Unit,
    val select: (Operation) -> Unit,
)

/**
 * Операция в ленте с жестами (ТЗ 5.2): свайп вправо — «прошло как в плане» (у факта — обратно в план),
 * свайп влево — «перенести»; касание — карточка; долгое нажатие — выбор нескольких.
 * В режиме выбора касание отмечает строку, свайпов нет. TalkBack — действия «Прошло» и «Перенести».
 */
@Composable
fun SwipeOperation(
    op: Operation,
    budget: Budget,
    actions: OpActions,
    selecting: Boolean,
    selected: Boolean,
) {
    if (!op.isEditable || selecting) {
        OperationRow(
            op, budget, dense = true, selected = selected,
            onClick = { if (selecting) actions.select(op) else actions.open(op) },
            onLongClick = { actions.select(op) },
        )
        return
    }
    val done by rememberUpdatedState(actions.toggleDone)
    val move by rememberUpdatedState(actions.move)
    val current by rememberUpdatedState(op)
    // Один жест — одно действие: в некоторых версиях Material 3 подтверждение приходит дважды,
    // а двойное «прошло» вернуло бы операцию в план.
    val lastFired = remember { longArrayOf(Long.MIN_VALUE / 2) }
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            val now = Uptime.elapsedNow().inWholeMilliseconds
            if (value != SwipeToDismissBoxValue.Settled && now - lastFired[0] > 800) {
                lastFired[0] = now
                when (value) {
                    SwipeToDismissBoxValue.StartToEnd -> done(current)
                    SwipeToDismissBoxValue.EndToStart -> move(current)
                    SwipeToDismissBoxValue.Settled -> Unit
                }
            }
            false // строка возвращается на место — действие уже сделано
        },
    )
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            // Строка прозрачная (под ней клетка листа), поэтому подсказка видна только там, откуда строка уехала.
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    val shift = runCatching { state.requireOffset() }.getOrDefault(0f)
                    when {
                        shift > 0f -> clipRect(right = shift) { this@drawWithContent.drawContent() }
                        shift < 0f -> clipRect(left = size.width + shift) { this@drawWithContent.drawContent() }
                    }
                },
            ) { SwipeBackground(state.dismissDirection, op.status == OpStatus.FACT) }
        },
    ) {
        // TalkBack свайпом не проведёт — те же действия в меню действий строки.
        OperationRow(
            op, budget, dense = true,
            onClick = { actions.open(op) },
            onLongClick = { actions.select(op) },
            modifier = Modifier.semantics {
                customActions = listOf(
                    CustomAccessibilityAction(if (op.status == OpStatus.FACT) "Вернуть в план" else "Прошло") { done(current); true },
                    CustomAccessibilityAction("Перенести") { move(current); true },
                )
            },
        )
    }
}

/**
 * Что видно под строкой при свайпе (ТЗ дизайна 7) — прямо на бумаге: вправо — галочка «прошло» зелёной ручкой
 * (у факта — «В план»), влево — стрелка «перенести» чернилами.
 */
@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue, isFact: Boolean) {
    val semantic = LocalSemanticColors.current
    val n = LocalNotebook.current
    when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(22.dp)) { handCheck(Rect(Offset.Zero, size), semantic.good, seed = 3) }
            Spacer(Modifier.width(12.dp))
            Text(if (isFact) "В план" else "Прошло", color = semantic.good, style = HandText.note.hand())
        }
        SwipeToDismissBoxValue.EndToStart -> Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Text("Перенести", color = n.ink, style = HandText.note.hand())
            Spacer(Modifier.width(10.dp))
            Canvas(Modifier.size(width = 28.dp, height = 22.dp)) {
                // Стрелка от руки: черта и два «уса».
                val w = 2.dp.toPx()
                val y = size.height / 2f
                val path = Path().apply {
                    moveTo(0f, y + 1.dp.toPx())
                    quadraticTo(size.width * 0.5f, y - 2.dp.toPx(), size.width, y)
                }
                drawPath(path, n.ink, style = Stroke(w, cap = StrokeCap.Round))
                drawLine(n.ink, Offset(size.width, y), Offset(size.width - 7.dp.toPx(), y - 6.dp.toPx()), w, cap = StrokeCap.Round)
                drawLine(n.ink, Offset(size.width, y), Offset(size.width - 6.dp.toPx(), y + 7.dp.toPx()), w, cap = StrokeCap.Round)
            }
        }
        SwipeToDismissBoxValue.Settled -> Unit
    }
}

/**
 * Перенос одной операции: выбор даты, у регулярной — «Только этот раз или все следующие?».
 * Используется свайпом влево в ленте. [target] — выбранная дата (ждём ответа на вопрос), null — выбираем дату.
 */
@Composable
fun MoveDialogs(
    op: Operation,
    forecast: Forecast,
    editor: Editor,
    target: LocalDate?,
    onTarget: (LocalDate) -> Unit,
    onFinish: () -> Unit,
) {
    val budget = forecast.budget
    if (target == null) {
        PickDateDialog(
            initial = op.date,
            first = minOf(forecast.startDate, op.date),
            last = forecast.horizonEnd,
            confirmText = "Перенести",
            onPick = { date ->
                when {
                    date == op.date -> onFinish()
                    op.isRule && budget.canMoveFrom(op, date) -> onTarget(date)
                    else -> {
                        onFinish()
                        editor.apply("Перенесено на ${Words.short(date)}", minOf(op.date, date)) { move(op, date) }
                    }
                }
            },
            onDismiss = onFinish,
        )
    } else {
        ScopeDialog(
            title = "Перенести на ${Words.dayMonth(target)}",
            text = budget.ruleOf(op)?.let { "Регулярная: ${Words.schedule(it)}" },
            thisText = "Только этот раз",
            allText = "Этот и все следующие",
            onThis = {
                onFinish()
                editor.apply("Перенесено на ${Words.short(target)}", minOf(op.date, target)) { move(op, target) }
            },
            onAll = {
                onFinish()
                editor.apply("Перенесены все следующие", minOf(op.date, target)) { moveFrom(op, target) }
            },
            onDismiss = onFinish,
        )
    }
}

/** Выбранные операции (долгое нажатие) — по ссылкам, чтобы пережить пересчёт. */
fun Forecast.resolve(refs: List<OpRef>): List<Operation> = refs.mapNotNull { find(it) }
