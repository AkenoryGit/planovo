package com.akenory.planovo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.WriteField
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import com.akenory.planovo.ui.components.HandWave
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors

/**
 * Первый запуск (ТЗ 5.6, ТЗ дизайна 7) — титульный лист тетради: «Planovo» от руки, подпись «бюджет семьи
 * по дням», две кнопки: перенести из файла или начать с нуля.
 */
@Composable
fun FirstRunScreen(
    files: FileActions,
    onStart: (startBalance: Money, creditLimit: Money) -> Unit,
    /** «У меня семья в Planovo» — войти и загрузить данные семьи (этап 11); null — кнопки нет. */
    onFamily: (() -> Unit)? = null,
) {
    var fromScratch by rememberSaveable { mutableStateOf(false) }
    var balanceText by rememberSaveable { mutableStateOf("") }
    var limitText by rememberSaveable { mutableStateOf("") }
    val n = LocalNotebook.current

    PaperColumn(maxWidth = 560.dp) {
        Column(
            Modifier.sheetText().padding(top = 72.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Титул: название Caveat 48 чернилами, под ним волна и подпись карандашом.
            Column {
                Text(
                    "Planovo",
                    style = HandText.screen.copy(fontSize = 48.sp, lineHeight = 56.sp).hand(),
                    color = n.ink,
                    modifier = Modifier.semantics { heading() },
                )
                HandWave(LocalSemanticColors.current.critical, Modifier.width(150.dp).height(10.dp), seed = 48)
                Text("бюджет семьи по дням", style = HandText.note.hand(), color = n.pencil, modifier = Modifier.padding(top = 8.dp))
            }
            Text(
                "Показывает, сколько денег будет в каждый день вперёд — с учётом всех планов.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 24.dp),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                InkButton(onClick = files.pickFile, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Перенести из файла") }
                Text(
                    "Файл .planovo.json из таблицы «Финансы по дням» (его готовит Claude) или резервная копия Planovo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = n.pencil,
                )
            }

            if (onFamily != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(onClick = onFamily, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Войти в семью") }
                    Text(
                        "Общий бюджет уже ведёт кто-то из семьи — войдите по почте и загрузите его данные.",
                        style = MaterialTheme.typography.bodySmall,
                        color = n.pencil,
                    )
                }
            }

            if (!fromScratch) {
                OutlineButton(onClick = { fromScratch = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Начать с нуля") }
            } else {
                val balance = Money.parse(balanceText)
                val limit = if (limitText.isBlank()) Money.ZERO else Money.parse(limitText)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("Начать с нуля")
                    MoneyField(
                        label = "Сумма на старте, ₽",
                        hint = "Деньги на картах минус долг по кредиткам; долг — с минусом",
                        text = balanceText,
                        onChange = { balanceText = it },
                        error = balanceText.isNotBlank() && balance == null,
                        allowMinus = true,
                    )
                    MoneyField(
                        label = "Лимиты кредиток, ₽",
                        hint = "Общая сумма лимитов; нет кредиток — оставьте пустым",
                        text = limitText,
                        onChange = { limitText = it },
                        error = limit == null || limit.isNegative,
                        allowMinus = false,
                    )
                    InkButton(
                        onClick = { if (balance != null && limit != null) onStart(balance, limit) },
                        enabled = balance != null && limit != null && !limit.isNegative,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text("Готово") }
                }
            }
        }
    }
}

/** Поле суммы: «1 234,56»; кнопка «±» ставит или убирает минус (на цифровой клавиатуре его может не быть). */
@Composable
private fun MoneyField(
    label: String,
    hint: String,
    text: String,
    onChange: (String) -> Unit,
    error: Boolean,
    allowMinus: Boolean,
) {
    WriteField(
        value = text,
        onValueChange = onChange,
        label = { Text(label) },
        supportingText = { Text(if (error) "Не похоже на сумму" else hint) },
        isError = error,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        trailingIcon = if (allowMinus) {
            {
                PenButton(onClick = {
                    val t = text.trim()
                    onChange(if (t.startsWith("-") || t.startsWith("−")) t.drop(1) else "−$t")
                }) { Text("±") }
            }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
