package com.akenory.planovo.ui.path

import androidx.compose.foundation.background
import com.akenory.planovo.ui.components.PlanovoIcons
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Goals
import com.akenory.planovo.core.calc.PathFocus
import com.akenory.planovo.core.calc.PathTask
import com.akenory.planovo.core.calc.PathView
import com.akenory.planovo.core.calc.PurchaseAvailability
import com.akenory.planovo.core.calc.Ranks
import com.akenory.planovo.core.calc.purchaseAvailability
import com.akenory.planovo.core.edit.ReturnPace
import com.akenory.planovo.core.edit.suggestReturn
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.CushionReason
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.MarkerProgress
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.RankBadge
import com.akenory.planovo.ui.components.RankMetal
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.NameAndValue
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.edit.CategoryPickerDialog
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

// Экраны «Пути» (этап 15б, доски «Путь», «Путь v2 — маленькие шаги», «Ранги», «Подушка», «Взять из подушки»,
// «Новый статус»). Ранг, шаги и задачи считает ядро (`calc/Path.kt`), правки — `edit/PathEdits.kt`.

/** Что делать с экрана «Путь». */
class PathActions(
    val onRanks: () -> Unit = {},
    val onCushion: () -> Unit = {},
    val onLoans: () -> Unit = {},
    val onLevelUp: () -> Unit = {},
    /** Входы снизу «Пути»: советы (с числом), друзья (null — нет семьи на сервере), «Цели» подробно. */
    val adviceCount: Int = 0,
    val onAdvice: () -> Unit = {},
    val onFriends: (() -> Unit)? = null,
    val onGoals: () -> Unit = {},
)

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalNotebook.current.pencil, modifier = modifier)
}

/** Чем занят «Путь» сейчас — словами (доска «Путь v2»: «Сейчас главное»). */
private fun focusTitle(focus: PathFocus): Pair<String, String> = when (focus) {
    PathFocus.CUSHION -> "Подушка" to "Сначала — подушка на полмесяца трат: тогда неожиданная поломка не превратится в кредит."
    PathFocus.DEBTS -> "Дорогие долги" to "Платежи по кредитам съедают доход. Пока они есть, всё остальное движется медленно."
    PathFocus.BIG_CUSHION -> "Подушка на 3–6 месяцев" to "Долгов нет — теперь запас на случай, если пропадёт доход."
    PathFocus.SAVINGS -> "Накопления" to "Дальше — копилки и накопления. Эти ранги отмечаете вы сами, когда условия выполнены."
}

/**
 * Все шаги до следующего ранга (05.12, Дмитрий: «нажать и увидеть все шаги и как они двигаются»): цель каждого,
 * пройденные — галочкой, текущий — сколько уже есть. Сверху — откуда цель (подушка — от трат за квартал).
 */
@Composable
private fun AllSteps(path: PathView, steps: com.akenory.planovo.core.calc.PathSteps, nextName: String) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val norms = path.norms
        val why = when (path.focus) {
            PathFocus.CUSHION -> if (norms.spend > Money.ZERO) {
                "Подушка для «$nextName» — полмесяца ваших трат: в этом квартале в среднем ${moneyText(norms.spend)} в месяц " +
                    "(план и факт, с платежами по кредитам) → ${moneyText(steps.end)}. Цель пересчитывается раз в квартал" +
                    (if (norms.own) "; ваша своя сумма выше расчёта — берём её." else ".")
            } else {
                "Подушка для «$nextName» — ${moneyText(steps.end)}."
            }
            PathFocus.BIG_CUSHION -> "Подушка на 6 месяцев трат: в среднем ${moneyText(norms.spend)} в месяц → ${moneyText(steps.end)}."
            PathFocus.DEBTS -> "Все кредиты вместе: ${moneyText(steps.end)} тела; шаг — сколько уходит в месяц по платежам."
            PathFocus.SAVINGS -> null
        }
        why?.let { Hint(it) }
        val have = if (steps.debts) Money(steps.end.kopecks - steps.left.kopecks) else path.cushion
        steps.targets.forEachIndexed { i, target ->
            val done = i < steps.done
            val current = i == steps.done
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (done) "✓" else "${i + 1}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (done) semantic.good else if (current) n.ink else n.pencil,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.size(24.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (steps.debts) "выплатить ${moneyText(target)}" else "в подушке ${moneyText(target)}") +
                            if (i == steps.total - 1) " — «$nextName»" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (done || current) n.text else n.pencil,
                    )
                    if (current) Hint("сейчас ${moneyText(have)} · ещё ${moneyText(maxOf(Money.ZERO, target - have))}")
                }
            }
        }
        // Норма подушки выросла после получения ранга — последний шаг (05.12, Дмитрий).
        path.topUp?.let { up ->
            val current = steps.done >= steps.total
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("${steps.total + 1}", style = MaterialTheme.typography.labelLarge, color = if (current) n.ink else n.pencil, textAlign = TextAlign.Center, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text("пополнить подушку на ${moneyText(up)}", style = MaterialTheme.typography.bodyMedium, color = if (current) n.text else n.pencil)
                    Hint("траты выросли — подушка ранга теперь ${moneyText(path.cushion + up)}; ранг остаётся")
                }
            }
        }
    }
}

/**
 * «Путь» — вкладка (холст «Графит», доска «Путь»): медаль и полоса шагов, один следующий шаг (или старая задача),
 * ближайшие победы и входы-числа — кредиты, подушка, советы, друзья. Пояснения — на своих экранах.
 */
@Composable
fun PathContent(budget: Budget, path: PathView, goals: Goals, actions: PathActions) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Ранг: медаль крупно, название, полоса шагов до следующего. Касание медали — все ранги.
        val next = path.next
        val steps = path.steps
        Sticky(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RankBadge(
                    path.rank,
                    size = if (largeFont()) 96.dp else 128.dp,
                    modifier = Modifier.clip(CircleShape).clickable(onClickLabel = "все ранги", role = Role.Button, onClick = actions.onRanks),
                )
                Text(path.name, style = HandText.screen.hand(), color = n.text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                Hint("ранг ${path.rank} из ${Ranks.MAX}" + (path.rankDate?.let { " · с ${Words.dayMonth(it, withYear = it.year != path.today.year)}" } ?: ""))
                if (steps != null && next != null && !path.paused) {
                    val part = ((steps.done + steps.partial) / path.stepsTotal.coerceAtLeast(1)).coerceIn(0f, 1f)
                    Box(
                        Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).background(n.border, RoundedCornerShape(4.dp))
                            .clearAndSetSemantics { contentDescription = stepsSpoken(steps, path.stepsTotal) },
                    ) { Box(Modifier.fillMaxWidth(part).height(8.dp).background(n.ink, RoundedCornerShape(4.dp))) }
                    Hint("${steps.done} из ${path.stepsTotal} шагов до «${Ranks.name(next)}»")
                }
            }
        }

        path.levelUp?.let { up ->
            Sticky(Modifier.fillMaxWidth(), border = semantic.good) {
                Text("Новый ранг — «${Ranks.name(up)}»", style = MaterialTheme.typography.titleMedium, color = semantic.good, modifier = Modifier.semantics { heading() })
                InkButton(onClick = actions.onLevelUp, modifier = Modifier.fillMaxWidth()) { Text("Отпраздновать") }
            }
        }

        // Старая задача — главнее всего; иначе — следующий шаг одной строкой.
        val task = path.tasks.firstOrNull()
        if (task != null) {
            val (title, line, open) = when (task) {
                is PathTask.ReturnCushion -> Triple("Вернуть подушку", "не хватает ${moneyText(task.need)}", actions.onCushion)
                is PathTask.CloseDebts -> Triple("Закрыть новый кредит", "осталось ${moneyText(task.left)}", actions.onLoans)
            }
            EntryTile(label = "СНАЧАЛА ЭТО", title = title, line = line, color = semantic.warning, onClick = open)
        } else if (path.task?.kind == com.akenory.planovo.core.calc.NextTask.Kind.RETURN_TAKEN) {
            val t = path.task!!
            EntryTile(
                label = "СНАЧАЛА ЭТО", title = "Вернуть взятое из подушки",
                line = "вернули ${moneyText(t.have)} из ${moneyText(t.goal)}", color = semantic.warning, onClick = actions.onCushion,
            )
        } else if (steps != null && next != null) {
            var allSteps by rememberSaveable { mutableStateOf(false) }
            Sticky(Modifier.fillMaxWidth().clickable(onClickLabel = if (allSteps) "скрыть шаги" else "все шаги") { allSteps = !allSteps }) {
                Text("СЛЕДУЮЩИЙ ШАГ", style = MaterialTheme.typography.labelMedium, color = n.ink)
                Text(
                    path.topUp?.takeIf { steps.done >= steps.total }?.let { "Пополнить подушку на ${moneyText(it)}" }
                        ?: if (steps.toNext > Money.ZERO) "Ещё ${moneyText(steps.toNext)}" else "Шаг ${minOf(steps.done + 1, steps.total)}",
                    style = MaterialTheme.typography.titleLarge,
                    color = n.text,
                    modifier = Modifier.semantics { heading() },
                )
                val total = path.stepsTotal
                Hint("шаг ${minOf(steps.done + 1, total)} из $total · шаг — ${moneyText(steps.size)}" + if (allSteps) "" else " · все шаги ›")
                if (allSteps) AllSteps(path, steps, Ranks.name(next))
            }
        }

        // Ближайшие победы: кредиты, которые закроются раньше всех.
        val loans = goals.debts.filter { !it.closed && (it.debt.kind == DebtKind.LOAN || it.debt.kind == DebtKind.CARD) && it.payoff != null }
            .sortedBy { it.payoff }
        if (loans.isNotEmpty()) {
            Sticky(Modifier.fillMaxWidth()) {
                SectionTitle("Ближайшие победы")
                loans.take(3).forEach { p ->
                    val payoff = p.payoff!!
                    val left = p.points.count { it.date > path.today && it.date <= payoff }
                    val until: @Composable () -> Unit = {
                        Text(
                            if (left in 1..3) "ещё ${Words.payments(left)}" else Words.month(payoff.yearMonth).lowercase(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (left in 1..3) semantic.good else n.pencil,
                        )
                    }
                    NameAndValue(Modifier.fillMaxWidth().heightIn(min = 40.dp), value = until) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = titleLines(), overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // Входы-числа.
        val openLoans = goals.debts.count { !it.closed && it.debt.kind != DebtKind.FAMILY }
        val cushionShare = if (path.norm > Money.ZERO) (path.cushion.kopecks * 100 / path.norm.kopecks).coerceAtLeast(0) else null
        val entries = buildList<Triple<String, String, () -> Unit>> {
            add(Triple(openLoans.toString(), "Кредиты", actions.onLoans))
            add(Triple(cushionShare?.let { "$it %" } ?: moneyText(path.cushion), "Подушка", actions.onCushion))
            add(Triple(actions.adviceCount.toString(), "Советы", actions.onAdvice))
            actions.onFriends?.let { add(Triple("→", "Друзья", it)) }
            add(Triple("→", "Цели", actions.onGoals))
        }
        entries.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (value, label, onClick) ->
                    Sticky(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = label.lowercase(), role = Role.Button, onClick = onClick)) {
                        Text(value, style = MoneyText.big, color = n.text)
                        Text(label, style = MaterialTheme.typography.bodySmall, color = n.pencil)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Плитка-вход: метка сверху, название и одна строка, шеврон; вся плитка — касание. */
@Composable
private fun EntryTile(label: String, title: String, line: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick), border = color) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = color)
                Text(title, style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
                Hint(line)
            }
            Icon(PlanovoIcons.Chevron, contentDescription = null, tint = n.pencil, modifier = Modifier.size(20.dp))
        }
    }
}

/** Все ранги (доска «Ранги»): значки, металл, что значит; ещё не полученные — серыми силуэтами. */
@Composable
fun RanksContent(current: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (r in 0..Ranks.MAX) RankRow(r, current)
    }
}

// ——— Подушка ———

/** Причина «Взять» словами (доска «Взять из подушки»). */
fun reasonText(reason: CushionReason): String = when (reason) {
    CushionReason.HEALTH -> "Здоровье, лечение"
    CushionReason.BREAKDOWN -> "Поломка: машина, жильё, техника для работы"
    CushionReason.ESSENTIAL -> "Не хватает на обязательное: еда, жильё, кредит"
    CushionReason.INCOME -> "Пропал или задержался доход"
    CushionReason.WANT -> "Хочу купить"
}

/** Что делать с экрана «Подушка». */
class CushionActions(
    val onTake: () -> Unit = {},
    val onPut: (Money) -> Unit = {},
    val onReturnPlan: (Money, ReturnPace) -> Unit = { _, _ -> },
    val onSetCushion: () -> Unit = {},
)

/**
 * «Подушка» (доска «Подушка: взяли и возвращаем»): сколько лежит, ранг остаётся, «Подушка сработала»,
 * главная задача «Вернуть подушку» кубиками и темп, «Взять» и «Пополнить».
 */
@Composable
fun CushionContent(forecast: Forecast, path: PathView, actions: CushionActions) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val budget = forecast.budget
    val today = forecast.today
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            Text("В подушке сейчас", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            Amount(path.cushion, MoneyText.hero)
            budget.cushion.date?.let { Hint("сверка ${Words.dayMonth(it, withYear = it.year != today.year)} · движения после неё — по записям") }
                ?: PenButton(onClick = actions.onSetCushion) { Text("Вписать, сколько в подушке") }
        }
        if (path.rank > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RankBadge(path.rank, size = 44.dp, describe = false)
                Column(Modifier.weight(1f)) {
                    Text("${path.name} — ранг остаётся", style = MaterialTheme.typography.titleSmall)
                    if (path.paused) Text("рост на паузе, пока подушка не вернётся", style = MaterialTheme.typography.bodySmall, color = semantic.warning)
                }
            }
        }
        // Последний раз, когда подушка выручила.
        budget.cushionMoves.filter { it.taken && it.date <= today && it.reason != null && it.reason != CushionReason.WANT }
            .maxByOrNull { it.date }?.let { m ->
                Sticky(Modifier.fillMaxWidth(), border = semantic.good) {
                    Text("Подушка сработала", style = MaterialTheme.typography.titleMedium, color = semantic.good)
                    Text(
                        "${Words.dayMonth(m.date)} взяли ${moneyText(m.amount)} — " + reasonText(m.reason!!).lowercase() + ", без кредита и рассрочки.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        val task = path.tasks.filterIsInstance<PathTask.ReturnCushion>().firstOrNull()
        val takenBack = path.task?.takeIf { it.kind == com.akenory.planovo.core.calc.NextTask.Kind.RETURN_TAKEN }
        if (task != null) {
            ReturnTask(forecast, "Вернуть подушку", path.cushion, path.norm, task.need, actions)
        } else if (takenBack != null) {
            ReturnTask(forecast, "Вернуть взятое", takenBack.have, takenBack.goal, takenBack.goal - takenBack.have, actions)
        } else if (path.norm > Money.ZERO) {
            Hint("Норма ранга — ${moneyText(path.norm)}: подушка на месте.")
        }
        // Запланированный возврат.
        val planned = budget.cushionMoves.filter { !it.taken && it.date > today }.sortedBy { it.date }
        if (planned.isNotEmpty()) {
            Hint("В плане: ${planned.size} ${Words.plural(planned.size, "пополнение", "пополнения", "пополнений")} по ${moneyText(-planned.first().amount)} — до ${Words.dayMonth(planned.last().date, withYear = planned.last().date.year != today.year)}.")
        }
        PutField(actions.onPut)
        OutlineButton(onClick = actions.onTake, modifier = Modifier.fillMaxWidth()) { Text("Взять из подушки") }
    }
}

/** «Сначала это: вернуть подушку» — кубиками и с темпом. */
@Composable
private fun ReturnTask(forecast: Forecast, title: String, have: Money, goal: Money, need: Money, actions: CushionActions) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val pace = remember(forecast, need) { forecast.suggestReturn(need) }
    val planned = forecast.budget.cushionMoves.any { !it.taken && it.date > forecast.today }
    Sticky(Modifier.fillMaxWidth(), border = semantic.warning) {
        Text("СНАЧАЛА ЭТО", style = MaterialTheme.typography.labelMedium, color = semantic.warning)
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Amount(have, MoneyText.big)
            Text("из ${moneyText(goal)}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
        }
        MarkerProgress(
            if (goal.kopecks == 0L) 1f else (have.kopecks.toFloat() / goal.kopecks).coerceIn(0f, 1f),
            n.ink,
            "сделано ${(have.kopecks * 100 / maxOf(1L, goal.kopecks))} процентов",
            Modifier.padding(vertical = 8.dp),
        )
        when {
            planned -> Hint("Возврат уже в плане — разовыми «В подушку».")
            pace != null -> {
                val hide = LocalHideAmounts.current
                Text("Можно по ${pace.text { if (hide) "•••••${Money.NBSP}₽" else it.format() }}", style = MaterialTheme.typography.bodyMedium)
                InkButton(onClick = { actions.onReturnPlan(need, pace) }, modifier = Modifier.padding(top = 8.dp)) { Text("Поставить в план") }
            }
            else -> Hint("Свободных денег на возврат по плану пока нет — пополняйте, когда получится.")
        }
    }
}

/** «Пополнить»: сумма и кнопка. */
@Composable
private fun PutField(onPut: (Money) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val money = AmountInput.parse(text)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WriteField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Положить в подушку") },
            suffix = { Text("₽") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
        OutlineButton(onClick = { money?.let(onPut); text = "" }, enabled = money != null && money > Money.ZERO) { Text("Положить") }
    }
}

/** Что делать с экрана «Взять из подушки». */
class TakeActions(
    val onTake: (Money, CushionReason, String) -> Unit = { _, _, _ -> },
    val onThink: (String, Money, Long) -> Unit = { _, _, _ -> },
    val onSettings: () -> Unit = {},
)

/**
 * «Взять из подушки» (доска «Взять из подушки»): сколько и «Что случилось?». Беда — берём сразу. «Хочу купить» —
 * «Давайте не спешить»: подождать N дней (покупка в «Покупки»), «можно с даты» без подушки, цена в ранге,
 * «Всё равно взять сейчас» — подушка не заблокирована.
 */
@Composable
fun CushionTakeContent(forecast: Forecast, path: PathView, actions: TakeActions) {
    val n = LocalNotebook.current
    val budget = forecast.budget
    var text by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf<CushionReason?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<Long?>(null) }
    var picking by remember { mutableStateOf(false) }
    val amount = AmountInput.parse(text)?.takeIf { it > Money.ZERO }
    val cooling = budget.path.coolingDays
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WriteField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Сколько") },
            suffix = { Text("₽") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            textStyle = MoneyText.big,
            modifier = Modifier.fillMaxWidth(),
        )
        if (amount != null && amount > path.cushion) Hint("В подушке сейчас ${moneyText(path.cushion)} — возьмёте больше, чем есть.")
        Text("Что случилось?", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        ChoiceRow(Modifier.fillMaxWidth()) {
            CushionReason.entries.forEach { r ->
                ChoiceWord(selected = reason == r, onClick = { reason = r }) { Text(reasonText(r)) }
            }
        }
        WriteField(
            value = note,
            onValueChange = { note = it },
            label = { Text(if (reason == CushionReason.WANT) "Что хотите купить" else "Заметка — на что (по желанию)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val r = reason
        if (r != null && r != CushionReason.WANT) {
            InkButton(onClick = { amount?.let { actions.onTake(it, r, note.trim()) } }, enabled = amount != null, modifier = Modifier.fillMaxWidth()) {
                Text("Взять из подушки")
            }
        }
        if (r == CushionReason.WANT) {
            Sticky(Modifier.fillMaxWidth()) {
                Text("Давайте не спешить", style = HandText.note.hand(), color = n.text)
                Text(
                    "Подушка — на случай беды. Если покупка правда нужна, подождите ${Words.plural(cooling, "день", "дня", "дней").let { "$cooling $it" }}: желание останется — возьмёте.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (amount != null) {
                    val from = remember(forecast, amount) { (forecast.purchaseAvailability(amount) as? PurchaseAvailability.From)?.date }
                    val months = remember(forecast, amount) { forecast.suggestReturn(amount)?.count }
                    val parts = buildList {
                        if (from != null) add("Без подушки её можно купить с ${Words.dayMonth(from, withYear = from.year != forecast.today.year)}.")
                        if (months != null && path.next != null) add("А если взять сейчас, «${Ranks.name(path.next!!)}» отодвинется примерно на ${months} ${Words.plural(months, "месяц", "месяца", "месяцев")}.")
                    }
                    if (parts.isNotEmpty()) Text(parts.joinToString(" "), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                }
                val cat = category
                OutlineButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(if (cat == null) "Статья покупки — выбрать" else "Статья: ${budget.category(cat).name}")
                }
                InkButton(
                    onClick = { if (amount != null && cat != null) actions.onThink(note.trim().ifEmpty { "Покупка" }, amount, cat) },
                    enabled = amount != null && cat != null,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text("Подождать ${cooling} ${Words.plural(cooling, "день", "дня", "дней")}") }
                PenButton(
                    onClick = { amount?.let { actions.onTake(it, CushionReason.WANT, note.trim()) } },
                    enabled = amount != null,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Всё равно взять сейчас") }
            }
            Hint("Сейчас на подумать — $cooling ${Words.plural(cooling, "день", "дня", "дней")}. Срок можно поменять: Ещё → Настройки → Подушка.")
        }
    }
    if (picking) {
        CategoryPickerDialog(budget, SectionKind.EXPENSE, onPick = { root, sub -> category = sub ?: root; picking = false }, onDismiss = { picking = false })
    }
}

// ——— Новый ранг ———

/**
 * «Новый ранг!» (доска «Новый статус»): значок крупно, название, что значит, что дальше; «Вперёд» записывает ранг,
 * «Поделиться картинкой» — карточка без сумм.
 */
@Composable
fun LevelUpContent(rank: Int, nextStep: Money?, onForward: () -> Unit, onShare: () -> Unit) {
    val n = LocalNotebook.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("РАНГ $rank ИЗ ${Ranks.MAX}", style = MaterialTheme.typography.labelLarge, color = n.ink)
        RankBadge(rank, size = if (largeFont()) 160.dp else 208.dp)
        Text("Новый ранг!", style = HandText.screen.hand(), color = n.text, textAlign = TextAlign.Center)
        Text(Ranks.name(rank), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(RankMetal.MEANING[rank] + ".", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        val next = (rank + 1).takeIf { it <= Ranks.MAX }
        if (next != null) {
            Sticky(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RankBadge(next, size = 40.dp, locked = true, describe = false)
                    Column(Modifier.weight(1f)) {
                        Text("Дальше — «${Ranks.name(next)}»", style = MaterialTheme.typography.titleSmall)
                        Text(
                            Ranks.CONDITIONS[next].replaceFirstChar { it.uppercaseChar() } +
                                (nextStep?.let { ". Первый кубик — ${moneyText(it)}." } ?: "."),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        InkButton(onClick = onForward, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Вперёд") }
        OutlineButton(onClick = onShare, modifier = Modifier.fillMaxWidth()) { Text("Поделиться картинкой") }
    }
}

/**
 * Картинка «Поделиться» (без сумм): значок, «Паша и Аня теперь — Хозяин бюджета», ранг. Рисуется плиткой и
 * отправляется системным «Поделиться».
 */
@Composable
fun ShareCard(rank: Int, who: String?, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    Column(
        modifier.fillMaxWidth().background(n.paper).padding(24.dp).background(n.sheet, RoundedCornerShape(28.dp)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RankBadge(rank, size = 160.dp)
        Text(
            (who?.let { "$it теперь — " } ?: "Мы теперь — ") + "«${Ranks.name(rank)}»",
            style = HandText.note.hand(),
            color = n.text,
            textAlign = TextAlign.Center,
        )
        Text("Ранг $rank из ${Ranks.MAX} · ${RankMetal.MEANING[rank].lowercase()}", style = MaterialTheme.typography.bodyMedium, color = n.text, textAlign = TextAlign.Center)
        Text("Planovo — бюджет семьи по дням", style = MaterialTheme.typography.labelMedium, color = n.pencil)
    }
}
