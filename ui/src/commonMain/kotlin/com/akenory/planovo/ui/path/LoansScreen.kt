package com.akenory.planovo.ui.path

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.DebtPlan
import com.akenory.planovo.core.calc.EarlyMode
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Goals
import com.akenory.planovo.core.calc.LoanView
import com.akenory.planovo.core.calc.annuity
import com.akenory.planovo.core.calc.earlyChoice
import com.akenory.planovo.core.calc.earlyEffect
import com.akenory.planovo.core.calc.loansView
import com.akenory.planovo.core.calc.similarLoanPayment
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

// «Кредиты» (этап 17, раздел «Пути»): должны сейчас, переплата по графику, кредиты от самого дорогого, досрочка
// «что если» (оценка «≈»), новый кредит с проверкой дублей. Банк главнее: платёж и остаток из банка — истина,
// расчёт — подсказка. Платежи кредита — операции его статьи в «Плане», отдельного списка нет.

/** Что делать с экрана «Кредиты». */
class LoansActions(
    val onNew: () -> Unit = {},
    /** Карточка кредита — сверка остатка и ставки (шторка долга «Целей»). */
    val onOpen: (Long) -> Unit = {},
    /** Запланировать досрочку: статья, дата, сумма. */
    val onEarly: (Long, LocalDate, Money) -> Unit = { _, _, _ -> },
)

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalNotebook.current.pencil, modifier = modifier)
}

/** «19,9 %» из сотых долей процента. */
fun rateText(rate: Int?): String = when (rate) {
    null -> "без процентов"
    else -> {
        val whole = rate / 100
        val part = rate % 100
        if (part == 0) "$whole %" else "$whole,${part.toString().padStart(2, '0').trimEnd('0')} %"
    }
}

private fun kindText(kind: DebtKind): String = when (kind) {
    DebtKind.LOAN -> "кредит"
    DebtKind.CARD -> "кредитка"
    DebtKind.MORTGAGE -> "ипотека"
    DebtKind.FAMILY -> "долг родным"
}

/** Экран «Кредиты». */
@Composable
fun LoansContent(forecast: Forecast, goals: Goals, actions: LoansActions) {
    val n = LocalNotebook.current
    val view = remember(goals) { goals.loansView() }
    var early by rememberSaveable { mutableStateOf<Long?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (view.loans.isEmpty()) {
            Text("Кредитов нет — или они ещё не вписаны.", style = MaterialTheme.typography.bodyLarge)
            Hint("Заведите кредит здесь: статья, платёж в плане и данные договора — одной правкой. Уже есть платёж в «Плане» — привяжем к нему.")
        } else {
            Column {
                Text("Должны сейчас", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
                Amount(view.owe, MoneyText.hero)
                if (view.overpay > Money.ZERO) {
                    Text("Переплата, если платить по графику", style = MaterialTheme.typography.bodyMedium, color = n.pencil, modifier = Modifier.padding(top = 8.dp))
                    Amount(view.overpay, MoneyText.big, color = LocalSemanticColors.current.warning)
                }
            }
            view.loans.forEach { loan ->
                LoanCard(forecast, loan, expanded = early == loan.debt.categoryId, onToggle = {
                    early = if (early == loan.debt.categoryId) null else loan.debt.categoryId
                }, actions)
            }
            EarlyChoiceNote(goals)
        }
        InkButton(onClick = actions.onNew, modifier = Modifier.fillMaxWidth()) { Text("Новый кредит") }
        Hint("Расчёт — подсказка со знаком «≈»: банк может насчитать немного иначе. Остаток из приложения банка — главнее: впишите его в карточке кредита, и дальше считаем от него.")
    }
}

/** Кредит в списке: ставка, остаток, платёж, месяц закрытия, переплата; «гасить первым»; досрочка. */
@Composable
private fun LoanCard(forecast: Forecast, loan: LoanView, expanded: Boolean, onToggle: () -> Unit, actions: LoansActions) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val plan = loan.plan
    Sticky(Modifier.fillMaxWidth(), border = if (loan.first) semantic.warning else n.ink) {
        Column(
            Modifier.fillMaxWidth().clickable(onClickLabel = "сверить с банком", role = Role.Button) { actions.onOpen(loan.debt.categoryId) },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(plan.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                Amount(plan.now, MoneyText.list)
            }
            val parts = buildList {
                add(kindText(loan.debt.kind))
                add(rateText(loan.rate))
                (loan.debt.payment ?: plan.next?.amount)?.let { add("платёж ${moneyText(it)}") }
                plan.payoff?.let { add("закроется: ${Words.month(it.yearMonth).lowercase()}") }
            }
            Hint(parts.joinToString(" · "))
            loan.overpay?.let { if (it > Money.ZERO) Hint("переплата по графику ≈ ${moneyText(it)}") }
            if (loan.first) Text("гасить первым — самая высокая ставка", style = MaterialTheme.typography.labelLarge, color = semantic.warning)
            if (plan.payoff == null && loan.debt.kind != DebtKind.CARD) Hint("Платежей в плане не хватает до закрытия — проверьте регулярную или впишите остаток.")
        }
        if (loan.debt.kind != DebtKind.CARD && loan.rate != null) {
            PenButton(onClick = onToggle) { Text(if (expanded) "Скрыть досрочку" else "Досрочный платёж") }
            if (expanded) EarlyBlock(forecast, plan, actions)
        }
    }
}

/** Досрочка «что если»: сумма, дата, срок или платёж → оценка; «Запланировать» — разовая в статье кредита. */
@Composable
private fun EarlyBlock(forecast: Forecast, plan: DebtPlan, actions: LoansActions) {
    val n = LocalNotebook.current
    var text by rememberSaveable(plan.debt.id) { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(EarlyMode.TERM) }
    var date by rememberSaveable(plan.debt.id) { mutableStateOf(forecast.today.toString()) }
    var picking by remember { mutableStateOf(false) }
    var done by rememberSaveable(plan.debt.id) { mutableStateOf(false) }
    val amount = AmountInput.parse(text)?.takeIf { it > Money.ZERO }
    val day = LocalDate.parse(date)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WriteField(
            value = text,
            onValueChange = { text = it; done = false },
            label = { Text("Сколько внести досрочно") },
            suffix = { Text("₽") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlineButton(onClick = { picking = true }) { Text("Дата: ${Words.dayMonth(day, withYear = day.year != forecast.today.year)}") }
        ChoiceRow {
            ChoiceWord(selected = mode == EarlyMode.TERM, onClick = { mode = EarlyMode.TERM }) { Text("уменьшить срок") }
            ChoiceWord(selected = mode == EarlyMode.PAYMENT, onClick = { mode = EarlyMode.PAYMENT }) { Text("уменьшить платёж") }
        }
        if (amount != null) {
            val effect = remember(plan, amount, mode) { earlyEffect(plan, amount, mode) }
            if (effect == null) {
                Hint("Посчитать не выйдет: нужен платёж и ставка — дополните кредит.")
            } else {
                val line = when (mode) {
                    EarlyMode.TERM -> "≈ переплата меньше на ${moneyText(effect.saved)}, закроется на ${effect.monthsEarlier} ${Words.plural(effect.monthsEarlier, "месяц", "месяца", "месяцев")} раньше"
                    EarlyMode.PAYMENT -> "≈ платёж станет ${moneyText(effect.newPayment ?: Money.ZERO)}, переплата меньше на ${moneyText(effect.saved)}"
                }
                Text(line, style = HandText.note.hand(), color = n.text)
                Hint("Оценка: банк может насчитать немного иначе.")
            }
            if (done) {
                Text("Запланировано. Когда банк пересчитает — откройте кредит и впишите новый остаток или платёж.", style = MaterialTheme.typography.bodyMedium)
            } else {
                InkButton(onClick = { actions.onEarly(plan.debt.categoryId, day, amount); done = true }) { Text("Запланировать") }
            }
        }
    }
    if (picking) {
        PickDateDialog(
            initial = day,
            first = forecast.today,
            last = forecast.horizonEnd,
            confirmText = "Готово",
            onPick = { date = it.toString(); picking = false },
            onDismiss = { picking = false },
        )
    }
}

/** «Куда выгоднее досрочка 100 000 ₽»: где сэкономите больше и где быстрее освободится платёж. */
@Composable
private fun EarlyChoiceNote(goals: Goals) {
    val amount = Money.rub(100_000)
    val choice = remember(goals) { goals.earlyChoice(amount) }
    val saved = choice.mostSaved ?: return
    Sticky(Modifier.fillMaxWidth()) {
        Text("Куда выгоднее досрочка", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Text(
            "Если внести ${moneyText(amount)}: больше всего сэкономите на «${saved.first.name}» — ≈ ${moneyText(saved.second.saved)}." +
                (choice.soonestFree?.takeIf { it != saved.first }?.let { " Быстрее всего освободится платёж «${it.name}»." } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

// ——— Новый кредит ———

/** Новый кредит: что ввели. */
data class NewLoanInput(
    val name: String,
    val kind: DebtKind,
    val balance: Money,
    val balanceDate: LocalDate,
    val rate: Int?,
    val payment: Money?,
    val firstPayment: LocalDate?,
    val months: Int?,
    val amount: Money?,
    val issued: LocalDate?,
    val linkRule: Rule?,
)

/** «19,9» → 1990; пусто — null; ошибка — -1. */
private fun parseRate(text: String): Int? {
    val t = text.trim().replace(',', '.').removeSuffix("%").trim()
    if (t.isEmpty()) return null
    val v = t.toDoubleOrNull() ?: return -1
    if (v < 0 || v > 200) return -1
    return kotlin.math.round(v * 100).toInt()
}

/**
 * Новый кредит (этап 17): вид, название, сумма или остаток, ставка, срок и первый платёж → расчёт платежа
 * «Так в банке?» → проверка дублей («Похоже, платёж уже в плане») → кредит, статья и регулярная одной правкой.
 */
@Composable
fun NewLoanContent(forecast: Forecast, onSave: (NewLoanInput) -> Unit) {
    val n = LocalNotebook.current
    val budget = forecast.budget
    val today = forecast.today
    var kind by rememberSaveable { mutableStateOf(DebtKind.LOAN) }
    var name by rememberSaveable { mutableStateOf("") }
    var running by rememberSaveable { mutableStateOf(false) }
    var sumText by rememberSaveable { mutableStateOf("") }
    var rateText by rememberSaveable { mutableStateOf("") }
    var monthsText by rememberSaveable { mutableStateOf("") }
    var paymentText by rememberSaveable { mutableStateOf("") }
    var first by rememberSaveable { mutableStateOf(today.plus(1, DateTimeUnit.MONTH).toString()) }
    var picking by remember { mutableStateOf(false) }
    var notThis by rememberSaveable { mutableStateOf<Long?>(null) }

    val card = kind == DebtKind.CARD
    val sum = AmountInput.parse(sumText)?.takeIf { it > Money.ZERO }
    val rate = parseRate(rateText)
    val months = monthsText.trim().toIntOrNull()?.takeIf { it in 1..600 }
    val firstDate = LocalDate.parse(first)
    val suggested = if (!card && !running && sum != null && months != null && rate != null && rate >= 0) annuity(sum, rate, months) else null
    val payment = AmountInput.parse(paymentText)?.takeIf { it > Money.ZERO } ?: suggested
    val similar = if (!card && payment != null) budget.similarLoanPayment(payment, firstDate.dayOfMonth)?.takeIf { it.id != notThis } else null
    var link by rememberSaveable { mutableStateOf<Long?>(null) }
    val linked = link?.let { id -> budget.rules.firstOrNull { it.id == id } }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Что это", style = MaterialTheme.typography.labelLarge, color = n.pencil)
        ChoiceRow(Modifier.fillMaxWidth()) {
            listOf(DebtKind.LOAN to "Кредит или рассрочка", DebtKind.MORTGAGE to "Ипотека", DebtKind.CARD to "Кредитка", DebtKind.FAMILY to "Долг родным").forEach { (k, t) ->
                ChoiceWord(selected = kind == k, onClick = { kind = k }) { Text(t) }
            }
        }
        WriteField(value = name, onValueChange = { name = it }, label = { Text("Название — как в банке") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (!card) {
            ChoiceRow(Modifier.fillMaxWidth()) {
                ChoiceWord(selected = !running, onClick = { running = false }) { Text("новый") }
                ChoiceWord(selected = running, onClick = { running = true }) { Text("уже плачу") }
            }
        }
        WriteField(
            value = sumText,
            onValueChange = { sumText = it },
            label = { Text(if (card || running) "Остаток долга сейчас — из банка" else "Сумма кредита") },
            suffix = { Text("₽") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        WriteField(
            value = rateText,
            onValueChange = { rateText = it },
            label = { Text("Ставка, % годовых") },
            supportingText = { Text(if (rate == -1) "Число, например 19,9" else "пусто — без процентов (рассрочка 0 %, долг родным)") },
            isError = rate == -1,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!card) {
            OutlineButton(onClick = { picking = true }) {
                Text((if (running) "Следующий платёж: " else "Первый платёж: ") + Words.dayMonth(firstDate, withYear = firstDate.year != today.year))
            }
            WriteField(
                value = monthsText,
                onValueChange = { monthsText = it.filter(Char::isDigit) },
                label = { Text(if (running) "Сколько платежей осталось" else "Срок, месяцев") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            WriteField(
                value = paymentText,
                onValueChange = { paymentText = it },
                label = { Text("Платёж в месяц — как в банке") },
                placeholder = suggested?.let { { Text(moneyText(it)) } },
                supportingText = suggested?.let { { Text("по расчёту ${moneyText(it)} — так в банке? Не сходится — впишите свой.") } },
                suffix = { Text("₽") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (similar != null && linked == null) {
            Sticky(Modifier.fillMaxWidth(), border = LocalSemanticColors.current.warning) {
                Text(
                    "Похоже, платёж уже в плане: «${budget.category(similar.categoryId).name}» ${moneyText(similar.amount)} ${firstDate.dayOfMonth}-го. Это он?",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    InkButton(onClick = { link = similar.id }) { Text("Да, привязать") }
                    PenButton(onClick = { notThis = similar.id }) { Text("Нет, другой") }
                }
            }
        }
        if (linked != null) {
            Hint("Привяжем к «${budget.category(linked.categoryId).name}»: новая регулярная не создаётся, платежи — из плана.")
            PenButton(onClick = { link = null }) { Text("Не привязывать") }
        }
        val ready = sum != null && rate != -1 && (card || linked != null || (payment != null && months != null))
        InkButton(
            onClick = {
                if (sum == null) return@InkButton
                onSave(
                    NewLoanInput(
                        name = name.trim(),
                        kind = kind,
                        balance = sum,
                        balanceDate = today,
                        rate = rate?.takeIf { it > 0 },
                        payment = if (card) null else payment,
                        firstPayment = if (card) null else firstDate,
                        months = if (card) null else months,
                        amount = if (!running && !card) sum else null,
                        issued = if (!running && !card) today else null,
                        linkRule = linked,
                    ),
                )
            },
            enabled = ready,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Завести кредит") }
        Hint(
            if (card) "Кредитка: долг уже внутри «на картах», поэтому платежа в плане нет — только остаток и ставка (для переплаты и ранга «Без долгов»)."
            else "Создадим статью в разделе «Кредиты и ипотеки», регулярный платёж и сам кредит — одной правкой, «Отменить» уберёт всё вместе.",
        )
    }
    if (picking) {
        PickDateDialog(
            initial = firstDate,
            first = today,
            last = forecast.horizonEnd,
            confirmText = "Готово",
            onPick = { first = it.toString(); picking = false },
            onDismiss = { picking = false },
        )
    }
}
