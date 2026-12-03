package com.akenory.planovo.ui.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.SearchResult
import com.akenory.planovo.core.calc.search
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.theme.LocalNotebook

/**
 * Поиск по ленте (этап 15а): по названию статьи, заметке, покупке и сумме. Сверху — строка запроса, ниже —
 * «Впереди» (ближние первыми, на три месяца) и «Было» (новые первыми). Касание — карточка операции.
 */
@Composable
fun FeedSearch(forecast: Forecast, onOpen: (Operation) -> Unit, onClose: () -> Unit, initial: String = "") {
    var query by rememberSaveable { mutableStateOf(initial) }
    val result: SearchResult = remember(forecast, query) { forecast.search(query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.sheetText().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            WriteField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                label = { Text("Найти: статья, заметка или сумма") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть поиск", tint = LocalNotebook.current.ink)
            }
        }
        val status = when {
            query.isBlank() -> "Например: «кафе», «аптека» или «1500»."
            result.isEmpty -> "Ничего не нашлось."
            else -> "Найдено: впереди — ${result.upcoming.size}, было — ${result.past.size}."
        }
        Text(
            status,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalNotebook.current.pencil,
            modifier = Modifier.sheetText().padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (result.upcoming.isNotEmpty()) {
                item { Box(Modifier.sheetText()) { SectionTitle("Впереди") } }
                items(result.upcoming, key = { "u" + it.key() }) { op -> Found(op, forecast, onOpen) }
            }
            if (result.past.isNotEmpty()) {
                item { Box(Modifier.sheetText()) { SectionTitle("Было") } }
                items(result.past, key = { "p" + it.key() }) { op -> Found(op, forecast, onOpen) }
            }
        }
    }
}

private fun Operation.key(): String = "${source.name}:$sourceId:${nominalDate ?: date}:$date"

/** Найденная операция: дата на полях, строка как в ленте; касание — карточка. */
@Composable
private fun Found(op: Operation, forecast: Forecast, onOpen: (Operation) -> Unit) {
    MarginRow(note = marginDate(op.date), spoken = Words.dayMonth(op.date, withYear = op.date.year != forecast.today.year)) {
        Column(Modifier.heightIn(min = 48.dp)) {
            OperationRow(op, forecast.budget, onClick = { onOpen(op) })
        }
    }
}
