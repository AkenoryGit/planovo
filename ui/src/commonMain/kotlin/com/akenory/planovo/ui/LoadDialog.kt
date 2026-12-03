package com.akenory.planovo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.NoteDialog
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.theme.LocalNotebook

/**
 * Подтверждение перед заменой данных (ТЗ 9, ТЗ дизайна 7) — листочек: «что в файле» столбиком
 * (подпись слева, число справа), что будет с текущими данными — листочком с оранжевой рамкой.
 */
@Composable
fun LoadDialog(p: PendingLoad, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text("Загрузить данные?") },
        text = { LoadSummary(p, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { PenButton(onClick = onConfirm) { Text("Загрузить") } },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** «Что в файле» — столбиком; что будет с текущими данными — листочком. */
@Composable
fun LoadSummary(p: PendingLoad, modifier: Modifier = Modifier) {
    val s = p.stats
    val n = LocalNotebook.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(p.title, style = MaterialTheme.typography.bodyLarge, color = n.ink)
        val made = listOfNotNull(p.createdAt?.let(Fmt::stamp), p.source).joinToString(" · ")
        if (made.isNotEmpty()) Text("Сделан: $made", style = MaterialTheme.typography.bodySmall, color = n.pencil)
        Text("Что в файле", style = MaterialTheme.typography.labelLarge, color = n.pencil, modifier = Modifier.padding(top = 10.dp))
        DataLine("На старте, ${Fmt.date(s.startDate)}", s.startBalance.format(), money = true)
        DataLine("Регулярных", "${s.rules}")
        DataLine("Изменённых вхождений", "${s.edits}")
        DataLine("Разовых операций", "${s.operations}")
        DataLine("Разделов · статей", "${s.sections} · ${s.categories}")
        DataLine("Покупок", "${s.purchases}")
        DataLine("Корректировок счёта", "${s.adjustments}" + (s.lastAdjustment?.let { " · последняя ${Fmt.date(it)}" } ?: ""))
        if (s.calendarDays == 0) {
            Text(
                "Праздников в файле нет — возьму встроенный производственный календарь РФ 2026–2028.",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        val current = p.current
        if (current != null) {
            Sticky(Modifier.fillMaxWidth().padding(top = 10.dp), border = LocalSemanticColors.current.warning) {
                Text(
                    "Сейчас в приложении: регулярных ${current.rules}, разовых ${current.operations}, " +
                        "старт ${Fmt.date(current.startDate)}. Они заменятся — перед этим сохраню их копию " +
                        "(«Ещё» → «Копии перед заменой»).",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
