package com.akenory.planovo.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.io.Release
import com.akenory.planovo.core.io.Updates
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.theme.LocalNotebook

/**
 * «Есть новая версия» на главной (этап 14.3, Android): версия, коротко что нового, «Скачать» (APK в браузере —
 * ставится поверх, данные сохраняются) и «Позже» (до следующей версии; в «Ещё» строка остаётся).
 */
@Composable
fun UpdateNote(release: Release, onDownload: () -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    Sticky(modifier.fillMaxWidth(), border = n.ink) {
        Text(
            "Есть новая версия — Planovo ${release.version}",
            style = MaterialTheme.typography.titleMedium,
            color = n.ink,
            modifier = Modifier.semantics { heading() },
        )
        val notes = Updates.shortNotes(release.notes)
        if (notes.isNotEmpty()) {
            Text(notes, style = MaterialTheme.typography.bodyMedium, color = n.pencil, modifier = Modifier.padding(top = 4.dp))
        }
        Text(
            "Скачается файл — откройте его и нажмите «Установить». Данные останутся.",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InkButton(onClick = onDownload) { Text("Скачать") }
            PenButton(onClick = onLater) { Text("Позже") }
        }
    }
}
