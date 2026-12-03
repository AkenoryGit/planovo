package com.akenory.planovo.ui.path

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.PathSteps
import com.akenory.planovo.core.calc.PathTask
import com.akenory.planovo.core.calc.PathView
import com.akenory.planovo.core.calc.Ranks
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.RankBadge
import com.akenory.planovo.ui.components.RankMetal
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.spokenMoney
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import kotlinx.datetime.LocalDate

// Общие части «Пути» (этап 15б): кубики шагов, карточка ранга на главной, строка ранга в списке.

/** «Шаг 4 из 17» словами для TalkBack: сколько кубиков закрыто и насколько заполнен текущий. */
fun stepsSpoken(s: PathSteps): String {
    val part = (s.partial * 100).toInt()
    return "Пройдено ${s.done} ${Words.plural(s.done, "шаг", "шага", "шагов")} из ${s.total}" +
        if (s.done < s.total && part > 0) ", следующий — на $part процентов" else ""
}

/**
 * Кубики шагов (доски «Путь v2 — маленькие шаги», «Подушка»): закрытые — залиты [color], текущий — заполнен на
 * долю, остальные — пунктиром. [cell] — размер кубика; не влезают в строку — переносятся.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StepCubes(steps: PathSteps, color: Color, modifier: Modifier = Modifier, cell: Dp = 22.dp, empty: Color = LocalNotebook.current.pencil) {
    val total = steps.total.coerceAtMost(60)
    FlowRow(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = stepsSpoken(steps) },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        for (i in 0 until total) {
            val fill = when {
                i < steps.done -> 1f
                i == steps.done -> steps.partial
                else -> 0f
            }
            Canvas(Modifier.size(cell)) {
                val r = CornerRadius(size.minDimension * 0.25f)
                val w = 1.5.dp.toPx()
                if (fill >= 1f) {
                    drawRoundRect(color, cornerRadius = r)
                } else {
                    if (fill > 0f) {
                        val h = size.height * fill
                        drawRoundRect(color.copy(alpha = 0.45f), topLeft = Offset(0f, size.height - h), size = Size(size.width, h), cornerRadius = r)
                    }
                    val current = i == steps.done
                    drawRoundRect(
                        if (current) color else empty.copy(alpha = 0.6f),
                        topLeft = Offset(w / 2, w / 2),
                        size = Size(size.width - w, size.height - w),
                        cornerRadius = r,
                        style = Stroke(w, pathEffect = if (current) null else PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
                    )
                }
            }
        }
    }
}

/** «с 14 сентября · 2,5 месяца» — когда получен ранг; без даты — пусто. */
fun rankSince(date: LocalDate?, today: LocalDate): String? {
    date ?: return null
    val days = (today.toEpochDays() - date.toEpochDays()).toInt().coerceAtLeast(0)
    val months = days / 30
    val how = when {
        days < 1 -> "сегодня"
        days < 31 -> Words.plural(days, "день", "дня", "дней").let { "$days $it" }
        else -> "$months ${Words.plural(months, "месяц", "месяца", "месяцев")}"
    }
    return "с ${Words.dayMonth(date, withYear = date.year != today.year)} · $how"
}

/**
 * Карточка ранга на главной (доска «Главная с рангом»): значок, «Ранг 1 из 10», название, шаги до следующего,
 * следующий значок полупрозрачным и ближайшая победа; «Мой путь». Касание значка — все ранги.
 */
@Composable
fun RankCard(path: PathView, onOpenPath: () -> Unit, onOpenRanks: () -> Unit, modifier: Modifier = Modifier, onOpenFriends: (() -> Unit)? = null) {
    val n = LocalNotebook.current
    val onInk = n.onInk
    Column(
        modifier
            .fillMaxWidth()
            .background(n.ink, RoundedCornerShape(12.dp))
            .padding(14.dp)
            .semantics { paneTitle = "Ваш ранг" },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "все ранги", role = Role.Button, onClick = onOpenRanks),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RankBadge(path.rank, size = if (largeFont()) 64.dp else 80.dp)
            Column(Modifier.weight(1f)) {
                Text("РАНГ ${path.rank} ИЗ ${Ranks.MAX}", style = MaterialTheme.typography.labelMedium, color = onInk.copy(alpha = 0.75f))
                Text(path.name, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = onInk, modifier = Modifier.semantics { heading() })
                rankSince(path.rankDate, path.today)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = onInk.copy(alpha = 0.85f)) }
            }
        }
        val next = path.next
        if (path.levelUp != null) {
            Text("Условия ранга «${Ranks.name(path.levelUp!!)}» выполнены!", style = HandText.note.hand(), color = onInk)
        } else if (next != null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                path.stepLine?.let { Text(it.replaceFirstChar { c -> c.uppercaseChar() }, style = MaterialTheme.typography.titleSmall, color = onInk) }
                path.steps?.takeIf { !path.paused }?.let { StepCubes(it, onInk, cell = 14.dp, empty = onInk) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RankBadge(next, size = 36.dp, locked = true, describe = false)
                    val win = path.steps?.nextWin
                    val text = when {
                        path.paused -> pauseText(path.tasks.first())
                        win != null -> "Следующий значок — ${RankMetal.name(next)}. Ближайшая победа ${win.replaceFirst(":", " —")}."
                        else -> "Следующий значок — ${RankMetal.name(next)}: ${Ranks.CONDITIONS[next]}."
                    }
                    Text(text, style = MaterialTheme.typography.bodySmall, color = onInk.copy(alpha = 0.9f), modifier = Modifier.weight(1f))
                }
            }
        }
        if (path.levelUp != null) {
            InkButton(onClick = onOpenPath, colors = inverseButton(), modifier = Modifier.fillMaxWidth()) { Text("Отпраздновать") }
        } else if (onOpenFriends != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InkButton(onClick = onOpenPath, colors = inverseButton(), modifier = Modifier.weight(1f)) { Text("Мой путь") }
                InkButton(onClick = onOpenFriends, colors = inverseButton(), modifier = Modifier.weight(1f)) { Text("Друзья") }
            }
        } else {
            InkButton(onClick = onOpenPath, colors = inverseButton(), modifier = Modifier.fillMaxWidth()) { Text("Мой путь") }
        }
    }
}

/** Кнопка на чернильной карточке: заливка бумагой, текст чернилами. */
@Composable
private fun inverseButton() = androidx.compose.material3.ButtonDefaults.buttonColors(
    containerColor = LocalNotebook.current.onInk,
    contentColor = LocalNotebook.current.ink,
)

/** «Сначала — вернуть в подушку 30 000 ₽» — что закрыть, чтобы рост продолжился. */
@Composable
fun pauseText(task: PathTask): String = when (task) {
    is PathTask.ReturnCushion -> "Рост на паузе: сначала — вернуть в подушку ${moneyText(task.need)}."
    is PathTask.CloseDebts -> "Рост на паузе: сначала — закрыть ${task.names.joinToString(", ")}."
}

/** Строка ранга в списке «Ранги» (доска «Ранги»): значок, «Ранг 2 · бронза», название, что значит. */
@Composable
fun RankRow(rank: Int, current: Int, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    val here = rank == current
    val next = rank == current + 1
    val got = rank <= current
    Sticky(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        border = if (here) n.ink else n.grid,
        fill = if (here) n.highlight else n.sheet,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RankBadge(rank, size = 64.dp, locked = !got)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val tag = when {
                    here -> " · вы здесь"
                    next -> " · следующий"
                    else -> ""
                }
                Text("РАНГ $rank · ${RankMetal.name(rank).uppercase()}$tag", style = MaterialTheme.typography.labelMedium, color = if (here) n.ink else n.pencil)
                Text(Ranks.name(rank), style = MaterialTheme.typography.titleMedium, color = if (got) n.text else n.pencil)
                Text(RankMetal.MEANING[rank], style = MaterialTheme.typography.bodySmall, color = n.pencil)
            }
        }
    }
}

/** Пара кнопок «Взять» / «Пополнить» и т. п.: основная справа. */
@Composable
fun TwoButtons(left: String, onLeft: () -> Unit, right: String, onRight: () -> Unit) {
    com.akenory.planovo.ui.components.ButtonPair(
        first = { m -> OutlineButton(onClick = onLeft, modifier = m) { Text(left) } },
        second = { m -> InkButton(onClick = onRight, modifier = m) { Text(right) } },
    )
}

/** Сумма для фразы TalkBack. */
@Composable
internal fun spoken(m: com.akenory.planovo.core.Money) = spokenMoney(m)
