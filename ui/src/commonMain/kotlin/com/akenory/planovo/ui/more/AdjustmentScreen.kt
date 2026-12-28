@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.calculatedWithout
import com.akenory.planovo.core.edit.deleteAdjustment
import com.akenory.planovo.core.edit.expectedNow
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.ActionChip
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.InkIconButton
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.NoteDialog
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.balanceColor
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.edit.Choice
import com.akenory.planovo.ui.edit.ChoiceDialog
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.edit.find
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

/**
 * «Сверка с банком» (ТЗ 4.6, этап 25): сколько на каждой карте сейчас. Складывает приложение, долг по кредитке тоже
 * считает оно (лимит − доступно); карты запоминаются, в следующий раз остаётся ввести суммы. Сегодняшние платежи из
 * плана — «уже прошли?», иначе вычлись бы дважды. Ниже — история. Сверка на другой день и правка прежней — одной суммой.
 */
@Composable
fun AdjustmentContent(forecast: Forecast, draft: AdjustmentDraft?, editor: Editor, onSaved: () -> Unit = {}) {
    // Суммы «сейчас» со вчерашнего дня уже неверны — начинаем заново.
    val fresh = remember(forecast) { AdjustmentDraft.now(forecast) }
    val d = draft?.takeIf { it.cards == null || it.date == forecast.today } ?: fresh
    val edit: ((AdjustmentDraft) -> AdjustmentDraft) -> Unit = { change -> editor.editAdjustmentDraft(d) { change(d) } }
    val save = {
        editor.editAdjustmentDraft(d) { d }
        editor.saveAdjustment()
        onSaved()
    }
    Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (d.cards != null) CheckNow(forecast, d, d.cards, edit, save, onOtherDay = { edit { AdjustmentDraft.past(forecast) } })
        else CheckPast(forecast, d, edit, save, onCancel = editor::closeAdjustment)
    }
    History(forecast, editor)
}

// ——— Сверка «сейчас» ———

@Composable
private fun CheckNow(
    forecast: Forecast,
    d: AdjustmentDraft,
    cards: List<CardInput>,
    edit: ((AdjustmentDraft) -> AdjustmentDraft) -> Unit,
    onSave: () -> Unit,
    onOtherDay: () -> Unit,
) {
    val n = LocalNotebook.current
    // Какую карту правят: номер; новая — номер за последней.
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    var newCredit by rememberSaveable { mutableStateOf(false) }
    fun change(index: Int, card: CardInput?) = edit { old ->
        val list = old.cards.orEmpty()
        old.copy(
            cards = when {
                card == null -> list.filterIndexed { i, _ -> i != index }
                index >= list.size -> list + card
                else -> list.mapIndexed { i, c -> if (i == index) card else c }
            },
        )
    }

    Sticky(Modifier.fillMaxWidth()) {
        Text("Сколько сейчас на картах", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        Text("Перепишите из приложения банка — сложим сами.", style = MaterialTheme.typography.bodySmall, color = n.pencil, modifier = Modifier.padding(bottom = 8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cards.forEachIndexed { i, card ->
                CardLine(
                    card,
                    last = i == cards.lastIndex,
                    onAmount = { change(i, card.copy(amount = it)) },
                    onOpen = { opened = i },
                )
            }
        }
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip(onClick = { newCredit = false; opened = cards.size }) { Text("+ Карта") }
            ActionChip(onClick = { newCredit = true; opened = cards.size }) { Text("+ Кредитка") }
        }
    }

    val pending = remember(forecast) { forecast.todayPayments() }
    if (pending.isNotEmpty()) {
        Sticky(Modifier.fillMaxWidth()) {
            Text("Сегодня уже прошло?", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
            Text("Отметьте, если деньги с карты уже ушли.", style = MaterialTheme.typography.bodySmall, color = n.pencil, modifier = Modifier.padding(bottom = 4.dp))
            pending.forEach { op ->
                val ref = OpRef.of(op)
                val toggle = { edit { it.copy(passed = if (ref in it.passed) it.passed - ref else it.passed + ref) } }
                OperationRow(op, forecast.budget, dense = true, onClick = toggle, onMark = toggle, checked = ref in d.passed)
            }
        }
    }

    val actual = d.actual
    val expected = remember(forecast, d.passed) { forecast.expectedNow(d.passed.mapNotNull { forecast.find(it) }) }
    Difference(forecast, "По записям", expected, "На картах", actual)
    InkButton(onClick = onSave, enabled = actual != null, modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
    if (forecast.today > forecast.startDate) MoreLink("сверить на конец другого дня", onClick = onOtherDay)

    opened?.let { index ->
        val card = cards.getOrNull(index)
        CardDialog(
            card ?: CardInput(newName(cards, newCredit), limit = if (newCredit) "" else null),
            isNew = card == null,
            canRemove = card != null && cards.size > 1,
            onDone = { change(index, it); opened = null },
            onRemove = { change(index, null); opened = null },
            onDismiss = { opened = null },
        )
    }
}

/** Сегодняшние платежи и поступления из плана без отметки. Бюджеты не спрашиваем: они берутся из внесённых покупок. */
private fun Forecast.todayPayments(): List<Operation> = operationsOn(today).filter {
    it.status == OpStatus.PLAN && it.envelope == null && (it.source == OperationSource.RULE || it.source == OperationSource.ONE_OFF)
}

private fun newName(cards: List<CardInput>, credit: Boolean): String {
    val base = if (credit) "Кредитка" else "Карта"
    val names = cards.map { it.name }.toSet()
    return if (base !in names) base else (2..99).first { "$base $it" !in names }.let { "$base $it" }
}

/** Карта одной строкой: имя — подпись поля; у кредитки под ним — лимит и долг, который посчитало приложение. */
@Composable
private fun CardLine(card: CardInput, last: Boolean, onAmount: (String) -> Unit, onOpen: () -> Unit) {
    val error = card.amountError ?: card.limitError ?: if (card.limit?.isBlank() == true) "Впишите лимит — карандаш справа" else null
    val limit = card.limit?.let { Money.parse(it) }
    val debt = card.sum?.let { -it.net }
    val hint = when {
        error != null -> error
        limit == null -> null
        debt == null -> "Лимит ${moneyText(limit)}"
        debt > Money.ZERO -> "Лимит ${moneyText(limit)}, долг ${moneyText(debt)}"
        else -> "Лимит ${moneyText(limit)}, долга нет"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WriteField(
            value = card.amount,
            onValueChange = onAmount,
            label = { Text(if (card.isCredit) "${card.name}, доступно" else card.name) },
            suffix = { Text("₽") },
            isError = error != null,
            supportingText = if (hint != null) { { Text(hint) } } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next),
            modifier = Modifier.weight(1f),
        )
        InkIconButton(Icons.Filled.Edit, contentDescription = "Изменить карту «${card.name}»", onClick = onOpen)
    }
}

/** Название карты и лимит кредитки; здесь же карту убирают. */
@Composable
private fun CardDialog(
    card: CardInput,
    isNew: Boolean,
    canRemove: Boolean,
    onDone: (CardInput) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(card.name) }
    var limit by rememberSaveable { mutableStateOf(card.limit.orEmpty()) }
    val edited = card.copy(name = name.trim(), limit = if (card.isCredit) limit else null)
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (!isNew) "Карта" else if (card.isCredit) "Новая кредитка" else "Новая карта") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WriteField(value = name, onValueChange = { name = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (card.isCredit) {
                    WriteField(
                        value = limit,
                        onValueChange = { limit = it },
                        label = { Text("Кредитный лимит") },
                        suffix = { Text("₽") },
                        isError = edited.limitError != null,
                        supportingText = { Text(edited.limitError ?: "Он есть в приложении банка. Долг посчитаем сами.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (canRemove) {
                    PenButton(onClick = onRemove, colors = com.akenory.planovo.ui.components.InkButtons.danger()) { Text("Убрать карту") }
                }
            }
        },
        confirmButton = {
            val ready = edited.name.isNotEmpty() && (!card.isCredit || Money.parse(limit) != null)
            PenButton(onClick = { onDone(edited) }, enabled = ready) { Text("Готово") }
        },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** «По записям», «На картах» и разница под чертой — столбиком; чего не хватает в записях — словами. */
@Composable
private fun Difference(forecast: Forecast, calculatedLabel: String, calculated: Money?, actualLabel: String, actual: Money?) {
    val budget = forecast.budget
    val n = LocalNotebook.current
    Column {
        Line(actualLabel, actual, actual?.let { balanceColor(budget, it) })
        Line(calculatedLabel, calculated, calculated?.let { balanceColor(budget, it) })
        if (calculated == null || actual == null) return@Column
        val diff = actual - calculated
        TotalRow("Разница", Modifier.padding(top = 4.dp), labelStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)) {
            Amount(diff, MoneyText.list.copy(fontWeight = FontWeight.Bold), color = n.text, showPlus = true)
        }
        Text(
            when {
                diff == Money.ZERO -> "Сходится."
                diff < Money.ZERO -> "На столько в записях не хватает трат. В отчётах это будет «не разобрано»."
                else -> "На столько денег больше, чем по записям."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (diff == Money.ZERO) LocalSemanticColors.current.good else n.pencil,
        )
    }
}

// ——— На конец другого дня и правка прежней сверки ———

@Composable
private fun CheckPast(
    forecast: Forecast,
    d: AdjustmentDraft,
    edit: ((AdjustmentDraft) -> AdjustmentDraft) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    val today = forecast.today
    val yesterday = today.plusDays(-1)
    val n = LocalNotebook.current
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    // Правка корректировки, которой уже нет (удалили, отменили), сохранится как новая.
    val editing = d.id != null && forecast.budget.adjustments.any { it.id == d.id }

    Text(
        if (editing) "Правка сверки от ${Words.date(d.date)}" else "Сверка на конец дня",
        style = MaterialTheme.typography.titleMedium,
        color = n.text,
        modifier = Modifier.semantics { heading() },
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (yesterday >= forecast.startDate) {
            NoteChip(selected = d.date == yesterday, onClick = { edit { it.copy(date = yesterday) } }, label = { Text("Вчера") })
        }
        val other = d.date != yesterday
        NoteChip(selected = other, onClick = { pickingDate = true }, label = { Text(if (other) Words.date(d.date) else "Другой день…") })
    }
    ChoiceRow(Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
        ChoiceWord(selected = !d.negative, onClick = { edit { it.copy(negative = false) } }) { Text("В плюсе") }
        ChoiceWord(selected = d.negative, onClick = { edit { it.copy(negative = true) } }) { Text("В минусе") }
    }
    val amountError = d.amountError
    WriteField(
        value = d.amount,
        // Знак задаёт переключатель выше — минус в поле не нужен.
        onValueChange = { v -> edit { it.copy(amount = v.filterNot { c -> c == '-' || c == '−' }) } },
        label = { Text("На всех картах") },
        prefix = { Text(if (d.negative) "−" else "") },
        suffix = { Text("₽") },
        isError = amountError != null,
        supportingText = { Text(amountError ?: "Минус долг по кредиткам: лимит − доступно.") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
    WriteField(
        value = d.note,
        onValueChange = { v -> edit { it.copy(note = v) } },
        label = { Text("Заметка") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    val calculated = remember(forecast, d.id, d.date) { forecast.calculatedWithout(d.id, d.date) }
    Difference(forecast, "По записям на ${Words.short(d.date)}", calculated, "На картах", d.actual)
    InkButton(onClick = onSave, enabled = d.actual != null && calculated != null, modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
    PenButton(onClick = onCancel) { Text(if (editing) "Отмена правки" else "Сверить на сейчас") }

    if (pickingDate) {
        PickDateDialog(
            initial = d.date,
            first = forecast.startDate,
            last = today,
            confirmText = "Выбрать",
            onPick = { picked -> pickingDate = false; edit { it.copy(date = picked) } },
            onDismiss = { pickingDate = false },
        )
    }
}

// ——— История ———

/** Прежние сверки, новые сверху: настоящий день на полях, сколько было на картах и насколько разошлось с записями. */
@Composable
private fun History(forecast: Forecast, editor: Editor) {
    val budget = forecast.budget
    val today = forecast.today
    val n = LocalNotebook.current
    var asking by rememberSaveable { mutableStateOf<Long?>(null) }
    val history = forecast.operations.filter { it.source == OperationSource.ADJUSTMENT }.sortedByDescending { it.date }
    Column(Modifier.sheetText()) {
        SectionTitle("История", Modifier.padding(top = 8.dp))
        if (history.isEmpty()) {
            Text(
                "Сверок ещё не было — прогноз считается от суммы на старте ${Words.date(forecast.startDate)}.",
                style = MaterialTheme.typography.bodyMedium,
                color = n.pencil,
            )
        }
    }
    Column {
        history.forEach { op ->
            val adj = budget.adjustments.firstOrNull { it.id == op.sourceId }
            val check = CheckNote.parse(op.note)
            val day = check?.date ?: op.date
            val otherYear = day.year != today.year
            MarginRow(
                note = marginDate(day),
                spoken = Words.dayMonth(day, withYear = otherYear),
                modifier = Modifier.clickable(onClickLabel = "изменить или удалить") { asking = op.sourceId },
            ) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            (check?.total ?: adj?.actual)?.let { "на картах ${moneyText(it)}" } ?: "сверка с банком",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        val cards = check?.cards?.takeIf { it.size > 1 }?.map { "${it.name} ${moneyText(it.net)}" }.orEmpty()
                        val details = listOfNotNull(day.year.takeIf { otherYear }?.toString()) + cards +
                            listOfNotNull((if (check != null) check.comment else op.note).takeIf { it.isNotBlank() })
                        if (details.isNotEmpty()) {
                            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = n.pencil)
                        }
                    }
                    Amount(op.effect, MoneyText.list, showPlus = true, color = n.pencil)
                }
            }
        }
    }
    asking?.let { id ->
        val adj = budget.adjustments.firstOrNull { it.id == id }
        if (adj == null) asking = null else AskCheck(adj, editor, onClose = { asking = null })
    }
}

@Composable
private fun AskCheck(adj: Adjustment, editor: Editor, onClose: () -> Unit) {
    val check = CheckNote.parse(adj.note)
    val delete = Choice("Удалить", "прогноз снова считается от предыдущей сверки", danger = true) {
        onClose()
        editor.apply("Сверка удалена", adj.date) { deleteAdjustment(adj.id) }
    }
    ChoiceDialog(
        title = "Сверка ${Words.date(check?.date ?: adj.date)}",
        text = "На картах было ${moneyText(check?.total ?: adj.actual)}.",
        // Сверку по картам не правим: ошиблись — сверьте заново, она заменит сегодняшнюю.
        choices = if (check != null) listOf(delete) else listOf(Choice("Изменить", "сумму, день или заметку") { onClose(); editor.openAdjustment(adj) }, delete),
        onDismiss = onClose,
    )
}

@Composable
private fun Line(label: String, value: Money?, color: Color?) {
    Row(Modifier.heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (value != null) Amount(value, MoneyText.list, color = color ?: MaterialTheme.colorScheme.onSurface) else Text("—", style = MoneyText.list)
    }
}
