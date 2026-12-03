@file:OptIn(ExperimentalMaterial3Api::class)

package com.akenory.planovo.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.OperationRow
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.PaperSheet
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import com.akenory.planovo.ui.components.dayTitle

/** «Не отмечено за прошлые дни» (ТЗ 5.1): список на подтверждение и «Всё как в плане». */
@Composable
fun UncheckedSheet(
    ops: List<Operation>,
    budget: Budget,
    today: LocalDate,
    onMark: (Operation) -> Unit,
    onOpen: (Operation) -> Unit,
    onAllDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        UncheckedContent(ops, budget, today, onMark, onOpen, onAllDone)
    }
}

@Composable
fun UncheckedContent(
    ops: List<Operation>,
    budget: Budget,
    today: LocalDate,
    onMark: (Operation) -> Unit,
    onOpen: (Operation) -> Unit,
    onAllDone: () -> Unit,
) {
    // Лист шторки с клеткой и полями; клетка едет вместе с прокруткой, даты — на полях (ТЗ дизайна 7).
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().paper(rememberPaper(scroll)).verticalScroll(scroll).padding(bottom = 24.dp)) {
        Column(Modifier.sheetText()) {
            Text("Не отмечено за прошлые дни", style = MaterialTheme.typography.titleLarge, color = LocalNotebook.current.ink)
            Text(
                "Пока не отмечено, считается по плану. Квадратик — «прошло», касание строки — поправить сумму или дату.",
                style = MaterialTheme.typography.bodyMedium,
                color = LocalNotebook.current.pencil,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            if (ops.isEmpty()) {
                Text("Всё отмечено", style = HandText.note.hand(), color = LocalNotebook.current.pencil, modifier = Modifier.padding(vertical = 16.dp))
            }
        }
        ops.groupBy { it.date }.forEach { (date, dayOps) ->
            MarginRow(note = marginDate(date), spoken = Words.dayMonth(date), modifier = Modifier.padding(top = 4.dp)) {
                Column {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        Text(
                            dayTitle(date, today),
                            style = MaterialTheme.typography.labelLarge,
                            color = LocalNotebook.current.ink,
                        )
                    }
                    dayOps.forEach { op -> OperationRow(op, budget, onClick = { onOpen(op) }, onMark = { onMark(op) }) }
                }
            }
        }
        if (ops.isNotEmpty()) {
            InkButton(onClick = onAllDone, modifier = Modifier.sheetText().fillMaxWidth().padding(top = 12.dp).height(52.dp)) {
                Text("Всё как в плане (${ops.size})")
            }
        }
    }
}
