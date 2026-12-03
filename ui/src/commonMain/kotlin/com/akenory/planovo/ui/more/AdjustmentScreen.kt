@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.calculatedWithout
import com.akenory.planovo.core.edit.deleteAdjustment
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.balanceColor
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.edit.Choice
import com.akenory.planovo.ui.edit.ChoiceDialog
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.theme.MoneyText
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.components.largeFont
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * «Ещё» → «Корректировка счёта» (ТЗ 4.6, 5.5, ТЗ дизайна 7): одна сумма из банка — деньги на всех картах минус
 * долг по кредиткам; «По расчёту / У вас / Разница» — столбиком, как вычитание в тетради, с чертой перед
 * разницей; «Сохранить» записывает операцию на разницу. Ниже — история, даты на полях.
 * Страница во всю ширину листа: текст сам отступает за поля, у истории даты стоят на полях.
 */
@Composable
fun AdjustmentContent(forecast: Forecast, draft: AdjustmentDraft?, editor: Editor) {
    val budget = forecast.budget
    val today = forecast.today
    val n = LocalNotebook.current
    val d = draft ?: remember(forecast) { AdjustmentDraft.new(forecast, Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).hour) }
    // Правка корректировки, которой уже нет (удалили, отменили), сохранится как новая.
    val editing = d.id != null && budget.adjustments.any { it.id == d.id }
    val edit: ((AdjustmentDraft) -> AdjustmentDraft) -> Unit = { change -> editor.editAdjustmentDraft(d, change) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf<Long?>(null) }
    // История корректировок — новые сверху; разница — как она действует сейчас.
    val history = forecast.operations.filter { it.source == OperationSource.ADJUSTMENT }.sortedByDescending { it.date }

    Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            "Сумма на всех картах минус долг по кредиткам (долг = лимит − доступно) на конец выбранного дня. " +
                "Разница с расчётом станет операцией «Корректировка счёта», остальные операции не меняются; " +
                "с этого дня прогноз совпадает с банком.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        Text(
            "Утром сверяйте на вчера — сегодняшние траты лягут после сверки. Вечером, когда всё за день внесено, — на сегодня.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        if (editing) {
            Text("Правка корректировки от ${Words.date(d.date)}", style = MaterialTheme.typography.titleMedium, color = n.ink)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("На конец дня", style = MaterialTheme.typography.labelLarge, color = n.pencil)
            val yesterday = today.plusDays(-1)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NoteChip(selected = d.date == today, onClick = { edit { it.copy(date = today) } }, label = { Text("Сегодня") })
                if (yesterday >= forecast.startDate) {
                    NoteChip(selected = d.date == yesterday, onClick = { edit { it.copy(date = yesterday) } }, label = { Text("Вчера") })
                }
                val other = d.date != today && d.date != yesterday
                NoteChip(
                    selected = other,
                    onClick = { pickingDate = true },
                    label = { Text(if (other) Words.date(d.date) else "Другой день…") },
                )
            }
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
            label = { Text("Сумма из банка") },
            prefix = { Text(if (d.negative) "−" else "") },
            suffix = { Text("₽") },
            isError = amountError != null,
            supportingText = if (amountError != null) { { Text(amountError) } } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )

        // «По расчёту −148 291, у вас −151 530, разница −3 239» (ТЗ 3) — столбиком, разница — под чертой.
        val calculated = remember(forecast, d.id, d.date) { forecast.calculatedWithout(d.id, d.date) }
        val actual = d.actual
        Column {
            Line("По расчёту на ${Words.short(d.date)}", calculated, calculated?.let { balanceColor(budget, it) })
            Line("У вас", actual, actual?.let { balanceColor(budget, it) })
            if (calculated != null && actual != null) {
                val diff = actual - calculated
                TotalRow("Разница", Modifier.padding(top = 4.dp), labelStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)) {
                    Amount(diff, MoneyText.list.copy(fontWeight = FontWeight.Bold), color = n.text, showPlus = true)
                }
            }
        }
        if (d.date == today) {
            val pending = forecast.operationsOn(today).filter { it.source != OperationSource.ADJUSTMENT && it.status == OpStatus.PLAN }
            if (pending.isNotEmpty()) {
                val sum = Money(pending.sumOf { it.effect.kopecks })
                Sticky(Modifier.fillMaxWidth(), border = LocalSemanticColors.current.warning) {
                    Text(
                        "Сегодня в плане ещё ${Words.operations(pending.size)} на ${moneyText(sum, showPlus = true)}. " +
                            "Если их ещё не было — отметьте или сверяйте на вчера.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        WriteField(
            value = d.note,
            onValueChange = { v -> edit { it.copy(note = v) } },
            label = { Text("Заметка") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val save: @Composable (Modifier) -> Unit = { m ->
            InkButton(
                onClick = { editor.editAdjustmentDraft(d) { it }; editor.saveAdjustment() },
                enabled = actual != null && calculated != null,
                modifier = m.height(52.dp),
            ) { Text("Сохранить") }
        }
        if (largeFont()) {
            // Крупный шрифт: «Сохранить» во всю ширину, «Очистить» — под ней, слова не режутся.
            save(Modifier.fillMaxWidth())
            if (draft != null) PenButton(onClick = editor::closeAdjustment) { Text(if (editing) "Отмена правки" else "Очистить") }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                save(Modifier.weight(1f))
                if (draft != null) PenButton(onClick = editor::closeAdjustment) { Text(if (editing) "Отмена правки" else "Очистить") }
            }
        }

        Column {
            SectionTitle("История", Modifier.padding(top = 8.dp))
            if (history.isEmpty()) {
                Text(
                    "Корректировок ещё не было — прогноз считается от суммы на старте ${Words.date(forecast.startDate)}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = n.pencil,
                )
            }
        }
    }

    // Даты — на полях красной ручкой (ТЗ дизайна 7); касание — изменить или удалить. Строки — подряд, одним столбцом.
    Column {
        history.forEach { op ->
            val adj = budget.adjustments.firstOrNull { it.id == op.sourceId }
            val otherYear = op.date.year != today.year
            MarginRow(
                note = marginDate(op.date),
                spoken = Words.dayMonth(op.date, withYear = otherYear),
                modifier = Modifier.clickable(onClickLabel = "изменить или удалить") { asking = op.sourceId },
            ) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(adj?.let { "в банке ${moneyText(it.actual)}" } ?: "корректировка", style = MaterialTheme.typography.bodyLarge)
                        val details = listOfNotNull(op.date.year.takeIf { otherYear }?.toString(), op.note.takeIf { it.isNotBlank() })
                        if (details.isNotEmpty()) {
                            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = n.pencil)
                        }
                    }
                    Amount(op.effect, MoneyText.list, showPlus = true, color = n.pencil)
                }
            }
        }
    }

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
    asking?.let { id ->
        val adj = budget.adjustments.firstOrNull { it.id == id }
        if (adj == null) {
            asking = null
        } else {
            ChoiceDialog(
                title = "Корректировка ${Words.date(adj.date)}",
                text = "В банке было ${adj.actual.format()}.",
                choices = listOf(
                    Choice("Изменить", "сумму, день или заметку") { asking = null; editor.openAdjustment(adj) },
                    Choice("Удалить", "прогноз снова считается от предыдущей сверки", danger = true) {
                        asking = null
                        editor.apply("Корректировка удалена", adj.date) { deleteAdjustment(id) }
                    },
                ),
                onDismiss = { asking = null },
            )
        }
    }
}

@Composable
private fun Line(label: String, value: Money?, color: Color?, showPlus: Boolean = false, bold: Boolean = false) {
    Row(Modifier.heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (value != null) {
            Amount(
                value,
                MoneyText.list.copy(fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal),
                color = color ?: MaterialTheme.colorScheme.onSurface,
                showPlus = showPlus,
            )
        } else {
            Text("—", style = MoneyText.list)
        }
    }
}
