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
import com.akenory.planovo.core.model.StartAnswers
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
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
 * Первый запуск (ТЗ 5.6, этап 20 «для своих») — титульный лист тетради: «Planovo» от руки, подпись «бюджет семьи
 * по дням», три пути: начать с нуля (2–3 вопроса), попробовать на примере (Паша и Аня), загрузить копию.
 */
@Composable
fun FirstRunScreen(
    files: FileActions,
    onStart: (StartAnswers) -> Unit,
    /** «Попробовать на примере» — демо-семья; null — кнопки нет (уже пример). */
    onDemo: (() -> Unit)? = null,
    /** «У меня семья в Planovo» — войти и загрузить данные семьи (этап 11); null — кнопки нет. */
    onFamily: (() -> Unit)? = null,
    /** Вернуться к примеру («Начать свой» передумали); null — кнопки нет. */
    onBack: (() -> Unit)? = null,
) {
    var fromScratch by rememberSaveable { mutableStateOf(false) }
    var balanceText by rememberSaveable { mutableStateOf("") }
    var limitText by rememberSaveable { mutableStateOf("") }
    var incomeText by rememberSaveable { mutableStateOf("") }
    var spendText by rememberSaveable { mutableStateOf("") }
    var hasLoans by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var loanText by rememberSaveable { mutableStateOf("") }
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

            if (!fromScratch) {
                InkButton(onClick = { fromScratch = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Начать с нуля") }
                if (onDemo != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton(onClick = onDemo, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Попробовать на примере") }
                        Text(
                            "Выдуманная семья Паши и Ани: зарплаты, ипотека, кредит, подушка. Правьте смело — потом начнёте свой.",
                            style = MaterialTheme.typography.bodySmall,
                            color = n.pencil,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(onClick = files.pickFile, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Загрузить копию") }
                    Text("Резервная копия Planovo или файл .planovo.json.", style = MaterialTheme.typography.bodySmall, color = n.pencil)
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
                if (onBack != null) PenButton(onClick = onBack) { Text("Вернуться к примеру") }
            } else {
                val balance = Money.parse(balanceText)
                val limit = if (limitText.isBlank()) Money.ZERO else Money.parse(limitText)
                val income = if (incomeText.isBlank()) Money.ZERO else Money.parse(incomeText)
                val spend = if (spendText.isBlank()) Money.ZERO else Money.parse(spendText)
                val loan = if (hasLoans != true || loanText.isBlank()) Money.ZERO else Money.parse(loanText)
                val ok = balance != null && limit != null && !limit.isNegative &&
                    income != null && !income.isNegative && spend != null && !spend.isNegative && loan != null && !loan.isNegative
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("Начать с нуля")
                    Text(
                        "Несколько вопросов — примерно, по памяти. Ответы станут планом, его потом легко уточнить. Можно пропустить.",
                        style = MaterialTheme.typography.bodySmall,
                        color = n.pencil,
                    )
                    MoneyField(
                        label = "Сколько денег сейчас, ₽",
                        hint = "На картах минус долг по кредиткам; долг — с минусом",
                        text = balanceText,
                        onChange = { balanceText = it },
                        error = balanceText.isNotBlank() && balance == null,
                        allowMinus = true,
                    )
                    MoneyField(
                        label = "Сколько примерно приходит в месяц, ₽",
                        hint = "Зарплаты и другие доходы вместе",
                        text = incomeText,
                        onChange = { incomeText = it },
                        error = income == null || income.isNegative,
                        allowMinus = false,
                    )
                    MoneyField(
                        label = "Сколько примерно уходит в месяц, ₽",
                        hint = "Всё вместе: еда, дом, дорога, кредиты",
                        text = spendText,
                        onChange = { spendText = it },
                        error = spend == null || spend.isNegative,
                        allowMinus = false,
                    )
                    Text("Есть ли кредиты?", style = MaterialTheme.typography.bodyLarge)
                    ChoiceRow {
                        ChoiceWord(selected = hasLoans == true, onClick = { hasLoans = true }) { Text("Да") }
                        ChoiceWord(selected = hasLoans == false, onClick = { hasLoans = false }) { Text("Нет") }
                    }
                    if (hasLoans == true) {
                        MoneyField(
                            label = "Платежи по кредитам в месяц, ₽",
                            hint = "Все вместе; по каждому — потом в «Пути» → «Кредиты»",
                            text = loanText,
                            onChange = { loanText = it },
                            error = loan == null || loan.isNegative,
                            allowMinus = false,
                        )
                    }
                    MoneyField(
                        label = "Лимиты кредиток, ₽",
                        hint = "Общая сумма лимитов; нет кредиток — оставьте пустым",
                        text = limitText,
                        onChange = { limitText = it },
                        error = limit == null || limit.isNegative,
                        allowMinus = false,
                    )
                    InkButton(
                        onClick = {
                            if (ok) onStart(
                                StartAnswers(
                                    balance = balance!!,
                                    creditLimit = limit!!,
                                    income = income?.takeIf { it > Money.ZERO },
                                    spend = spend?.takeIf { it > Money.ZERO },
                                    loanPayment = loan?.takeIf { it > Money.ZERO },
                                ),
                            )
                        },
                        enabled = ok,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text("Готово") }
                    PenButton(onClick = { fromScratch = false }) { Text("Назад") }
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
