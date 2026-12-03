package com.akenory.planovo.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.sync.History
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.HistoryPage
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.theme.LocalNotebook
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Строка «Истории»: когда (по часам того телефона), кто и что. */
private class HistoryLine(val at: LocalDateTime, val who: String, val mine: Boolean, val text: String)

/**
 * «Ещё» → «История изменений» (ТЗ «Planovo для двоих», шаг 11.3): кто и что менял — новые сверху. Дата — на полях
 * красной ручкой у первой правки дня, ниже — «14:05 · Марина» карандашом и что сделала правка. Свои правки — «Вы».
 * Суммы при «глазе» скрыты. Страница во всю ширину листа (даты на полях).
 */
@Composable
fun HistoryContent(page: HistoryPage, budget: Budget, people: People, inFamily: Boolean, onMore: () -> Unit, zone: TimeZone = TimeZone.currentSystemDefault()) {
    val n = LocalNotebook.current
    val hide = LocalHideAmounts.current
    val lines = remember(page.entries, budget, people, hide) {
        val money: (Money) -> String = { m -> if (hide) "•••${Money.NBSP}₽" else m.format() }
        page.entries.map { it.line(budget, people, money, zone) }
    }
    Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (inFamily) "Кто и что менял в общем бюджете — новые сверху. Время — по часам телефона, с которого правили."
            else "Что и когда менялось в бюджете на этом телефоне — новые сверху.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        if (!page.loading && lines.isEmpty()) {
            Text("Правок пока нет — они появятся здесь после первой.", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
        }
    }
    // Правки подряд, одним столбцом; дата на полях — у первой правки дня.
    Column {
        lines.forEachIndexed { i, line ->
            val newDay = i == 0 || lines[i - 1].at.date != line.at.date
            MarginRow(
                note = if (newDay) marginDate(line.at.date) else null,
                spoken = if (newDay) Words.dayMonth(line.at.date, withYear = true) else null,
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    val time = "${line.at.hour.toString().padStart(2, '0')}:${line.at.minute.toString().padStart(2, '0')}"
                    Text("$time · ${line.who}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                    Text(line.text, style = MaterialTheme.typography.bodyMedium, color = if (line.mine) n.text else n.ink)
                }
            }
        }
    }
    Column(Modifier.sheetText()) {
        when {
            page.loading -> Text("Секунду…", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            page.more -> PenButton(onClick = onMore) { Text("Показать ещё") }
            lines.isNotEmpty() -> Text(
                "Это все сохранённые правки (хранятся последние 20 000).",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
        }
    }
}

private fun JournalEntry.line(budget: Budget, people: People, money: (Money) -> String, zone: TimeZone) = HistoryLine(
    at = Instant.fromEpochMilliseconds(hlc.millis).toLocalDateTime(zone),
    who = people.name(author),
    mine = people.isMe(author),
    text = History.summary(change, budget, money),
)
