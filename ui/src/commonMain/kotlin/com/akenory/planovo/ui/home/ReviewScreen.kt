@file:OptIn(ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.LastCheck
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.Pause
import com.akenory.planovo.core.calc.UncheckedBudget
import com.akenory.planovo.core.calc.UncheckedList
import com.akenory.planovo.core.calc.WeekReview
import com.akenory.planovo.core.calc.pause
import com.akenory.planovo.core.calc.weekReview
import com.akenory.planovo.core.edit.closeRest
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.spreadSpent
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.ActionChip
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

/** Что делают кнопки «Разбора». */
class ReviewActions(
    val open: (Operation) -> Unit = {},
    /** Платежи прошли как в плане. */
    val passed: (List<Operation>) -> Unit = {},
    /** Этих платежей не было. */
    val missed: (List<Operation>) -> Unit = {},
    /** На повседневную статью ушло столько, сколько в плане. */
    val asPlanned: (UncheckedBudget) -> Unit = {},
    /** На неё ушло примерно столько — вместе с уже внесёнными покупками. */
    val spent: (UncheckedBudget, Money) -> Unit = { _, _ -> },
    /** Больше на неё не тратили. */
    val notSpent: (UncheckedBudget) -> Unit = {},
    val adjust: () -> Unit = {},
    /** Загрузить выписку; null — разбора выписок нет. */
    val statement: (() -> Unit)? = null,
) {
    companion object {
        /** Каждый ответ — одна правка с одним «Отменить», сколько бы операций он ни закрыл. */
        fun of(editor: Editor, budget: Budget, adjust: () -> Unit, statement: (() -> Unit)?): ReviewActions {
            fun name(item: UncheckedBudget) = budget.category(item.categoryId).name
            return ReviewActions(
                open = editor::openCard,
                passed = { ops ->
                    editor.apply("Прошло: ${ops.size}", ops.minOfOrNull { it.date }) { editAll(ops) { setStatus(it, OpStatus.FACT) } }
                },
                missed = { ops ->
                    editor.apply("Не было: ${ops.size}", ops.minOfOrNull { it.date }) { editAll(ops) { setStatus(it, OpStatus.SKIPPED) } }
                },
                asPlanned = { item ->
                    editor.apply("${name(item)} — как в плане", item.from) { editAll(item.operations) { setStatus(it, OpStatus.FACT) } }
                },
                spent = { item, total ->
                    editor.apply("${name(item)} — ${total.format()}", item.from) { spreadSpent(item.operations, total) }
                },
                notSpent = { item ->
                    editor.apply("${name(item)} — больше не тратили", item.from) { editAll(item.operations) { closeRest(it) } }
                },
                adjust = adjust,
                statement = statement,
            )
        }
    }
}

/**
 * «Разбор» (этап 25; до него — недельный разбор 15а и список «Не отмечено»). После перерыва сверху — «Начать с
 * сегодня». Платежи — одним списком с галочками: снял лишние и подтвердил остальные одной кнопкой. Повседневное —
 * по статье, а не по дню. Что было до сверки с банком, свёрнуто: остаток уже верен, ответы нужны только отчётам.
 */
@Composable
fun ReviewContent(forecast: Forecast, actions: ReviewActions) {
    val review = remember(forecast) { forecast.weekReview() }
    val pause = remember(forecast) { forecast.pause() }

    if (pause != null) PauseTile(pause, actions)
    if (review.waiting.isEmpty && pause == null) {
        Text(
            if (review.clean) "Всё отмечено — сверьте остаток с банком, и неделя закрыта." else "Ответа ничего не ждёт.",
            style = HandText.note.hand(),
            color = LocalSemanticColors.current.good,
        )
    }
    Questions(review.waiting, forecast, actions, place = "waiting")
    if (!review.unverified.isEmpty) Unverified(review.unverified, forecast, actions)
    if (review.different.isNotEmpty()) Different(review.different, forecast, actions)
    if (review.everydayPlan > Money.ZERO || review.everydaySpent > Money.ZERO) Everyday(review)
    if (pause == null) BankCheck(review.lastCheck, actions)
}

/** После перерыва: одна сверка вместо разбора каждого дня; куда ушли деньги, подскажет выписка. */
@Composable
private fun PauseTile(pause: Pause, actions: ReviewActions) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth(), border = n.accent) {
        Text("Перерыв — ${Words.days(pause.days)}", style = MaterialTheme.typography.titleLarge, color = n.text, modifier = Modifier.semantics { heading() })
        Text(
            "Сверьте карты — и остаток верен, даже если прошлое не разбирать." +
                if (actions.statement != null) " Куда ушли деньги, подскажет выписка." else "",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        InkButton(onClick = actions.adjust, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Начать с сегодня") }
        actions.statement?.let { load ->
            OutlineButton(onClick = load, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp)) { Text("Загрузить выписку") }
        }
    }
}

/** Вопросы про прошедшее: платежи списком, повседневное — плиткой на статью. [place] — чьё состояние запоминать. */
@Composable
private fun Questions(list: UncheckedList, forecast: Forecast, actions: ReviewActions, place: String) {
    if (list.payments.isNotEmpty()) key(place) { Payments(list.payments, forecast, actions) }
    list.budgets.forEach { item -> key(place, item.categoryId) { EverydayQuestion(item, forecast.budget, actions) } }
}

/**
 * Платежи: галочка — «прошло», стоит у всех; у того, чего не было, её снимают. Кнопка касается только видимых строк:
 * подтверждать то, чего не видно, нельзя. Касание строки — карточка: сумма или день были другими.
 */
@Composable
private fun Payments(ops: List<Operation>, forecast: Forecast, actions: ReviewActions) {
    val n = LocalNotebook.current
    var all by rememberSaveable { mutableStateOf(false) }
    var off by rememberSaveable { mutableStateOf(listOf<String>()) }
    val shown = if (all || ops.size <= FEW + 2) ops else ops.take(FEW)
    val ticked = shown.filter { it.ref !in off }
    val missed = shown.filter { it.ref in off }
    Sticky(Modifier.fillMaxWidth()) {
        Text("Платежи", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        Text("Снимите галочку, если платежа не было.", style = MaterialTheme.typography.bodySmall, color = n.pencil, modifier = Modifier.padding(bottom = 4.dp))
        shown.forEach { op ->
            OperationRow(
                op,
                forecast.budget,
                dense = true,
                onClick = { actions.open(op) },
                onMark = { off = if (op.ref in off) off - op.ref else off + op.ref },
                checked = op.ref !in off,
                day = Words.weekdayDate(op.date, forecast.today),
            )
        }
        if (shown.size < ops.size) MoreLink("показать все ${ops.size}", onClick = { all = true })
        InkButton(
            onClick = { actions.passed(ticked) },
            enabled = ticked.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp),
        ) { Text(passedText(ticked)) }
        if (missed.isNotEmpty()) {
            OutlineButton(onClick = { actions.missed(missed) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp)) {
                Text("Не было: ${missed.size}")
            }
        }
    }
}

/** «Прошло 12 платежей на 86 044 ₽»; вместе с доходами — «Прошло 12 операций»: доход с тратой не складывают. */
@Composable
private fun passedText(ops: List<Operation>): String {
    val count = ops.size
    if (count == 0) return "Ничего не выбрано"
    if (ops.any { it.kind == SectionKind.INCOME }) return Words.plural(count, "Прошла", "Прошли", "Прошло") + " " + Words.operations(count)
    return Words.plural(count, "Прошёл", "Прошли", "Прошло") + " ${Words.payments(count)} на ${moneyText(ops.sumOfMoney { it.amount })}"
}

/** Повседневная статья одной плиткой: за сколько дней, сколько в плане и сколько уже внесено — и четыре ответа. */
@Composable
private fun EverydayQuestion(item: UncheckedBudget, budget: Budget, actions: ReviewActions) {
    val n = LocalNotebook.current
    var typing by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    val plan = item.operations.sumOfMoney { it.envelope?.planned ?: it.amount }
    val entered = item.spent > Money.ZERO
    Sticky(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryBadge(budget, item.categoryId, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    budget.category(item.categoryId).name,
                    style = MaterialTheme.typography.titleMedium,
                    color = n.text,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    "${Words.period(item.from, item.to)} · по плану ${moneyText(plan)}" + if (entered) ", внесено ${moneyText(item.spent)}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = n.pencil,
                )
            }
        }
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip(onClick = { actions.asPlanned(item) }) { Text("Как в плане") }
            NoteChip(selected = typing, onClick = { typing = !typing }, label = { Text("Другая сумма") })
            ActionChip(onClick = { actions.notSpent(item) }) { Text(if (entered) "Больше не тратили" else "Не тратили") }
        }
        if (typing) {
            val total = AmountInput.parse(text)?.takeIf { it > Money.ZERO }
            val less = total != null && total < item.spent
            val save = {
                if (total != null && !less) {
                    typing = false
                    text = ""
                    actions.spent(item, total)
                }
            }
            WriteField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Всего ушло, примерно") },
                suffix = { Text("₽") },
                supportingText = if (!entered) null else ({
                    Text(if (less) "Внесено уже ${moneyText(item.spent)} — нужно не меньше" else "Вместе с уже внесёнными ${moneyText(item.spent)}")
                }),
                isError = less,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            InkButton(onClick = save, enabled = total != null && !less, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp)) {
                Text("Записать")
            }
        }
    }
}

/** «Не проверено»: было до сверки с банком. Свёрнуто — на остаток уже не влияет, а разобрать можно когда угодно. */
@Composable
private fun Unverified(list: UncheckedList, forecast: Forecast, actions: ReviewActions) {
    val n = LocalNotebook.current
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text("Не проверено", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        Text(
            "Было до сверки с банком: остаток уже верен, ответы нужны только отчётам.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        MoreLink(if (open) "свернуть" else "разобрать · ${list.questions}", onClick = { open = !open })
    }
    if (open) Questions(list, forecast, actions, place = "unverified")
}

/** Что за неделю прошло не так, как планировали: другая сумма или день, траты без плана. */
@Composable
private fun Different(ops: List<Operation>, forecast: Forecast, actions: ReviewActions) {
    val n = LocalNotebook.current
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = if (all || ops.size <= FEW + 2) ops else ops.take(FEW)
    Sticky(Modifier.fillMaxWidth()) {
        Text("Не по плану за неделю", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        shown.forEach { op ->
            OperationRow(op, forecast.budget, dense = true, onClick = { actions.open(op) }, day = Words.weekdayDate(op.date, forecast.today))
        }
        if (shown.size < ops.size) MoreLink("показать все ${ops.size}", onClick = { all = true })
    }
}

@Composable
private fun Everyday(week: WeekReview) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth()) {
        Text("Повседневное, ${Words.period(week.from, week.to)}", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        SumRow("По плану", week.everydayPlan)
        SumRow("Потрачено", week.everydaySpent)
        // «Меньше плана», пока за неделю ничего не ответили, — не экономия, а незаписанное.
        if (week.waiting.budgets.isEmpty() && week.everydaySpent > Money.ZERO) EverydayTotal(week)
    }
}

@Composable
private fun SumRow(label: String, amount: Money) {
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Amount(amount, MoneyText.list, color = LocalNotebook.current.text)
    }
}

/** Итог: потратили больше или меньше плана — словами; больше — оранжевым, меньше — зелёным. */
@Composable
private fun EverydayTotal(week: WeekReview) {
    val d = week.everydayDifference
    val semantic = LocalSemanticColors.current
    val text = when {
        d == Money.ZERO -> "Ровно по плану"
        d > Money.ZERO -> "Больше плана на ${moneyText(d)}"
        else -> "Меньше плана на ${moneyText(-d)}"
    }
    TotalRow(
        text,
        labelColor = when {
            d > Money.ZERO -> semantic.warning
            d < Money.ZERO -> semantic.good
            else -> LocalNotebook.current.text
        },
    ) {}
}

@Composable
private fun BankCheck(check: LastCheck, actions: ReviewActions) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth()) {
        Text("Сверка с банком", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        Text(
            if (check.isAdjustment) "Последняя — ${Words.daysAgo(check.daysAgo)}, ${Words.dayMonth(check.date)}." else "Сверок ещё не было.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        OutlineButton(onClick = actions.adjust, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Сверить с банком") }
    }
}

/** Ключ операции для запоминания снятых галочек: переживает пересчёт и складывание Fold. */
private val Operation.ref: String get() = OpRef.of(this).toString()

/** Сколько строк видно сразу; остальные — «показать все». */
private const val FEW = 8
