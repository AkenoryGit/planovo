package com.akenory.planovo.ui.statement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.theme.LocalNotebook
import kotlinx.coroutines.flow.StateFlow

// Траты из уведомлений банков (этап 19): только Android — iPhone не даёт читать чужие уведомления.
// Список банков в приложении не зашит: телефон сам спрашивает «Это банк?» о приложениях, чьи уведомления
// похожи на трату. Текст уведомлений не хранится — только разобранная трата до разбора.

/** Приложение, приславшее уведомление с суммой: [isBank] — null, пока человек не ответил. */
data class BankApp(val pkg: String, val label: String, val isBank: Boolean?)

/** [access] — система разрешила читать уведомления; [apps] — кого спросить «это банк?» и кто уже ответил. */
data class BankNoticesState(val access: Boolean = false, val apps: List<BankApp> = emptyList())

/** Что даёт оболочка Android: состояние, системное окно доступа, «это банк» / «не банк», перечитать. */
class BankNoticesUi(
    val state: StateFlow<BankNoticesState>,
    val openAccess: () -> Unit,
    val setBank: (pkg: String, isBank: Boolean) -> Unit,
)

/** Раздел настроек «Траты из уведомлений банков». */
@Composable
fun BankNoticesSettings(ui: BankNoticesUi) {
    val n = LocalNotebook.current
    val s by ui.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Planovo читает уведомления только тех приложений, которые вы назовёте банком, и берёт из них сумму и описание " +
                "траты — они ждут вас на главной, как разбор выписки. Сам текст уведомлений не хранится.",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
        if (!s.access) {
            InkButton(onClick = ui.openAccess, modifier = Modifier.fillMaxWidth()) { Text("Разрешить читать уведомления") }
        } else {
            Text("Чтение уведомлений разрешено.", style = MaterialTheme.typography.bodyMedium)
            OutlineButton(onClick = ui.openAccess) { Text("Выключить в настройках телефона") }
        }
        if (s.access && s.apps.isEmpty()) {
            Text("Как только придёт уведомление с суммой, здесь появится вопрос «Это банк?».", style = MaterialTheme.typography.bodySmall, color = n.pencil)
        }
        s.apps.sortedWith(compareBy<BankApp> { it.isBank != null }.thenBy { it.label }).forEach { app ->
            Text(if (app.isBank == null) "${app.label} — это банк?" else app.label, style = MaterialTheme.typography.bodyLarge)
            ChoiceRow {
                ChoiceWord(selected = app.isBank == true, onClick = { ui.setBank(app.pkg, true) }) { Text("Банк") }
                ChoiceWord(selected = app.isBank == false, onClick = { ui.setBank(app.pkg, false) }) { Text("Не банк") }
            }
        }
    }
}
