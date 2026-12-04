package com.akenory.planovo.ui.path

import androidx.compose.foundation.background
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
import com.akenory.planovo.ui.components.largeFont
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
)

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalNotebook.current.pencil, modifier = modifier)
}

/** Чем занят «Путь» сейчас — словами (доска «Путь v2»: «Сейчас главное»). */
private fun focusTitle(focus: PathFocus): Pair<String, String> = when (focus) {
    PathFocus.CUSHION -> "Подушка" to "Сначала — подушка на месяц трат: тогда неожиданная поломка не превратится в кредит."
    PathFocus.DEBTS -> "Дорогие долги" to "Платежи по кредитам съедают доход. Пока они есть, всё остальное движется медленно."
    PathFocus.BIG_CUSHION -> "Подушка на 3–6 месяцев" to "Долгов нет — теперь запас на случай, если пропадёт доход."
    PathFocus.SAVINGS -> "Накопления" to "Дальше — копилки и накопления. Эти ранги отмечаете вы сами, когда условия выполнены."
}

/**
 * «Путь» — вкладка (доски «Путь» и «Путь v2»): ранг и значок, «сейчас главное» или старая задача, шаги кубиками,
 * победы, лестница рангов, ссылки на «Подушку» и «Кредиты».
 */
@Composable
fun PathContent(budget: Budget, path: PathView, goals: Goals, actions: PathActions) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Ранг — главная плитка: медаль крупно по центру, название, следующий.
        Sticky(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                RankBadge(path.rank, size = if (largeFont()) 96.dp else 128.dp)
                Text("РАНГ ${path.rank} ИЗ ${Ranks.MAX}", style = MaterialTheme.typography.labelMedium, color = n.ink)
                Text(path.name, style = HandText.screen.hand(), color = n.text, modifier = Modifier.semantics { heading() })
                rankSince(path.rankDate, path.today)?.let { Hint(it) }
                path.next?.let { MoreLink("следующий — «${Ranks.name(it)}»", onClick = actions.onRanks) }
            }
        }

        path.levelUp?.let { up ->
            Sticky(Modifier.fillMaxWidth(), border = semantic.good) {
                Text("Новый ранг!", style = HandText.note.hand(), color = semantic.good)
                Text("Условия ранга «${Ranks.name(up)}» выполнены: ${Ranks.CONDITIONS[up]}.", style = MaterialTheme.typography.bodyMedium)
                InkButton(onClick = actions.onLevelUp, modifier = Modifier.padding(top = 8.dp)) { Text("Отпраздновать") }
            }
        }

        // Старая задача — главнее всего; иначе — фокус.
        val task = path.tasks.firstOrNull()
        if (task != null) {
            Sticky(Modifier.fillMaxWidth(), border = semantic.warning, fill = semantic.warningContainer) {
                Text("СНАЧАЛА ЭТО", style = MaterialTheme.typography.labelMedium, color = semantic.warning)
                when (task) {
                    is PathTask.ReturnCushion -> {
                        Text("Вернуть подушку", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text(
                            "Ранг «${path.name}» остаётся. Пока в подушке меньше ${moneyText(path.norm)}, следующий ранг на паузе: " +
                                "не хватает ${moneyText(task.need)}.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        PenButton(onClick = actions.onCushion) { Text("Открыть подушку") }
                    }
                    is PathTask.CloseDebts -> {
                        Text("Закрыть новый кредит", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text(
                            "Ранг «${path.name}» остаётся, но сначала — закрыть ${task.names.joinToString(", ")}: осталось ${moneyText(task.left)}.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        PenButton(onClick = actions.onLoans) { Text("Открыть кредиты") }
                    }
                }
            }
        } else if (path.next != null) {
            val (title, text) = focusTitle(path.focus)
            Sticky(Modifier.fillMaxWidth()) {
                Text("СЕЙЧАС ГЛАВНОЕ", style = MaterialTheme.typography.labelMedium, color = n.pencil)
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }

        // Шаги кубиками.
        val steps = path.steps
        val next = path.next
        if (steps != null && next != null) {
            Sticky(Modifier.fillMaxWidth()) {
                SectionTitle("До «${Ranks.name(next)}»") {
                    Text("кубик = ${moneyText(steps.size)}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                }
                StepCubes(steps, if (path.paused) n.pencil else n.ink)
                Text(
                    "Шаг ${minOf(steps.done + 1, steps.total)} из ${steps.total} · осталось ${moneyText(steps.left)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (path.paused) Hint("Шаги продолжатся, когда закроете задачу выше.")
                else if (steps.toNext > Money.ZERO) {
                    Text("До следующего кубика — ${moneyText(steps.toNext)}", style = HandText.note.hand(), color = n.text)
                }
            }
        }

        // Долги на этой ступени: что и когда закроется.
        if (path.focus == PathFocus.DEBTS || path.tasks.any { it is PathTask.CloseDebts }) {
            val loans = goals.debts.filter { !it.closed && (it.debt.kind == DebtKind.LOAN || it.debt.kind == DebtKind.CARD) }
                .sortedBy { it.payoff ?: path.today.let { d -> kotlinx.datetime.LocalDate(d.year + 100, 1, 1) } }
            if (loans.isNotEmpty()) {
                Sticky(Modifier.fillMaxWidth()) {
                    SectionTitle("Победы на этой ступени")
                    loans.take(5).forEach { p ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            val payoff = p.payoff
                            val left = payoff?.let { d -> p.points.count { it.date > path.today && it.date <= d } } ?: 0
                            Text(
                                when {
                                    payoff == null -> "срок не ясен"
                                    left in 1..3 -> "ещё ${Words.payments(left)}"
                                    else -> Words.month(payoff.yearMonth).lowercase()
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (left in 1..3) semantic.good else n.pencil,
                            )
                        }
                    }
                    if (loans.size > 5) MoreLink("и ещё ${loans.size - 5}", onClick = actions.onLoans)
                }
            }
        }

        // Победы.
        if (path.victories.isNotEmpty()) {
            Sticky(Modifier.fillMaxWidth()) {
                SectionTitle("Победы")
                path.victories.take(6).forEach { v ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("✓ ", color = semantic.good, style = MaterialTheme.typography.bodyLarge)
                        Text(v.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        v.date?.let { Hint(Words.dayMonth(it, withYear = it.year != path.today.year)) }
                    }
                }
            }
        }

        // Подушка и кредиты.
        Sticky(Modifier.fillMaxWidth()) {
            SectionTitle("Подушка") { Amount(path.cushion, MoneyText.list) }
            Hint(if (path.norm > Money.ZERO) "Норма ранга — ${moneyText(path.norm)}." else "Подушка лежит отдельно и в «на картах» не входит.")
            TwoButtons("Кредиты", actions.onLoans, "Подушка", actions.onCushion)
        }

        // Лестница: пройденные, текущий, следующие.
        Sticky(Modifier.fillMaxWidth()) {
            SectionTitle("Ранги")
            val from = maxOf(0, path.rank - 1)
            val to = minOf(Ranks.MAX, path.rank + 2)
            for (r in from..to) RankLine(r, path.rank)
            if (to < Ranks.MAX) MoreLink("все ${Ranks.MAX + 1} рангов", onClick = actions.onRanks)
        }
    }
}

/** Ступень лестницы одной строкой: пройдена, сейчас или впереди. */
@Composable
private fun RankLine(rank: Int, current: Int) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RankBadge(rank, size = 40.dp, locked = rank > current, describe = false)
        Column(Modifier.weight(1f)) {
            val state = when {
                rank < current -> " · пройден"
                rank == current -> " · сейчас"
                else -> ""
            }
            Text("$rank. ${Ranks.name(rank)}$state", style = MaterialTheme.typography.bodyLarge, color = if (rank <= current) n.text else n.pencil)
            Text(Ranks.CONDITIONS[rank], style = MaterialTheme.typography.bodySmall, color = if (rank < current) semantic.good else n.pencil)
        }
    }
}

/** Все ранги (доска «Ранги»): значки, металл, что значит; ещё не полученные — серыми силуэтами. */
@Composable
fun RanksContent(current: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("С каждым рангом медаль растёт: форма богаче, металл дороже (бумага, чернила, бронза, серебро, золото, камни), звёзд сверху больше; с 6-го — свечение, с 8-го — лавры.")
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
            Text("В подушке сейчас", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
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
        if (task != null) {
            ReturnTask(forecast, path, task.need, actions)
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
        Hint("Подушка лежит отдельно (вклад, конверт) и в «на картах» не входит. Ранг за взятую подушку не снимается: заработанное остаётся, просто новое не откроется, пока не закрыта старая задача.")
    }
}

/** «Сначала это: вернуть подушку» — кубиками и с темпом. */
@Composable
private fun ReturnTask(forecast: Forecast, path: PathView, need: Money, actions: CushionActions) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val pace = remember(forecast, need) { forecast.suggestReturn(need) }
    val planned = forecast.budget.cushionMoves.any { !it.taken && it.date > forecast.today }
    Sticky(Modifier.fillMaxWidth(), border = semantic.warning) {
        Text("СНАЧАЛА ЭТО", style = MaterialTheme.typography.labelMedium, color = semantic.warning)
        Text("Вернуть подушку", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Amount(path.cushion, MoneyText.big)
            Text("из ${moneyText(path.norm)}", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
        }
        MarkerProgress(
            if (path.norm.kopecks == 0L) 1f else (path.cushion.kopecks.toFloat() / path.norm.kopecks),
            n.ink,
            "в подушке ${(path.cushion.kopecks * 100 / maxOf(1L, path.norm.kopecks))} процентов нормы",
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
    Hint("Платежи по кредитам идут как обычно. А свободные деньги — сначала в подушку, потом снова на долги.")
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
            Hint("Берёте сразу, без ожидания. Вернуть можно в своём темпе — приложение предложит.")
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
        Hint("Здоровье, поломка, обязательное, пропал доход — берёте сразу, без ожидания. Решаете всегда вы.")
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
