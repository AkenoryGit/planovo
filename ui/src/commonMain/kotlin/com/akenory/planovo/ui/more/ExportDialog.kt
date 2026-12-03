@file:OptIn(ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.edit.PickDateDialog
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.NoteDialog
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.MoneyText

/** Период выгрузки операций. */
private enum class Period(val title: String) { MONTH("Этот месяц"), LAST_MONTH("Прошлый месяц"), YEAR("Этот год"), CUSTOM("Свой период") }

/**
 * Экспорт операций в CSV (ТЗ 9): период — этот месяц, прошлый, этот год или свой; [onExport] получает
 * начало и конец (включительно), дальше — системное окно «Сохранить как».
 */
@Composable
fun ExportDialog(forecast: Forecast, onDismiss: () -> Unit, onExport: (LocalDate, LocalDate) -> Unit) {
    val today = forecast.today
    val month = today.yearMonth
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    var from by rememberSaveable { mutableStateOf(month.firstDay.toEpochDays()) }
    var to by rememberSaveable { mutableStateOf(month.lastDay.toEpochDays()) }
    var picking by rememberSaveable { mutableStateOf<Int?>(null) } // 0 — начало, 1 — конец
    val first = minOf(forecast.startDate, LocalDate(today.year, 1, 1))
    val range: Pair<LocalDate, LocalDate> = when (period) {
        Period.MONTH -> month.firstDay to month.lastDay
        Period.LAST_MONTH -> month.plusMonths(-1).let { it.firstDay to it.lastDay }
        Period.YEAR -> LocalDate(today.year, 1, 1) to LocalDate(today.year, 12, 31)
        Period.CUSTOM -> LocalDate.fromEpochDays(from) to LocalDate.fromEpochDays(to)
    }
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text("Операции в CSV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Файл откроется в Excel: дата, раздел, статья, сумма (доходы с плюсом, расходы с минусом), статус, план, заметка.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalNotebook.current.pencil,
                )
                // Период — словами, выбранный обведён овалом (ТЗ дизайна 7).
                ChoiceRow(Modifier.fillMaxWidth()) {
                    Period.entries.forEach { p -> ChoiceWord(selected = period == p, onClick = { period = p }) { Text(p.title) } }
                }
                if (period == Period.CUSTOM) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        PenButton(onClick = { picking = 0 }) { Text("с ${Words.date(range.first)}") }
                        PenButton(onClick = { picking = 1 }) { Text("по ${Words.date(range.second)}") }
                    }
                } else {
                    Text("${Words.date(range.first)} — ${Words.date(range.second)}", style = MoneyText.list, color = LocalNotebook.current.ink)
                }
            }
        },
        confirmButton = { PenButton(onClick = { onExport(range.first, range.second) }, enabled = range.first <= range.second) { Text("Сохранить файл") } },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
    )
    picking?.let { which ->
        PickDateDialog(
            initial = if (which == 0) range.first else range.second,
            first = first,
            last = forecast.horizonEnd,
            confirmText = "Выбрать",
            onPick = { d ->
                picking = null
                if (which == 0) from = d.toEpochDays() else to = d.toEpochDays()
            },
            onDismiss = { picking = null },
        )
    }
}
