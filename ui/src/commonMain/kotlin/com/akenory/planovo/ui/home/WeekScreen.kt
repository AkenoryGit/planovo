package com.akenory.planovo.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.WeekReview
import com.akenory.planovo.core.calc.weekReview
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.dayTitle
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

/**
 * Недельный разбор (этап 15а) вместо горы «Не отмечено»: что прошло как в плане — одной кнопкой; повседневные
 * планы и то, что прошло иначе, — проверить; повседневное недели против плана; сверка с банком.
 * Страница во всю ширину листа (даты — на полях).
 */
@Composable
fun WeekContent(
    forecast: Forecast,
    onMark: (Operation) -> Unit,
    onOpen: (Operation) -> Unit,
    onAllAsPlanned: (List<Operation>) -> Unit,
    onAdjust: () -> Unit,
) {
    val week = forecast.weekReview()
    val budget = forecast.budget
    val n = LocalNotebook.current
    Column(Modifier.sheetText()) {
        Text(
            "${Words.dayMonth(week.from)} – ${Words.dayMonth(week.to)}",
            style = MaterialTheme.typography.bodyLarge,
            color = n.pencil,
        )
        if (week.clean) {
            Text(
                "Всё отмечено — сверьте остаток с банком, и неделя закрыта.",
                style = HandText.note.hand(),
                color = LocalSemanticColors.current.good,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
    }

    // ——— Как в плане ———
    if (week.asPlanned.isNotEmpty()) {
        Column(Modifier.sheetText()) {
            SectionTitle("Как в плане")
            Hint("Прошли по плану, но без отметки. Квадратик — «прошло», касание строки — поправить сумму или дату.")
        }
        Days(week.asPlanned, forecast, onMark, onOpen)
        InkButton(
            onClick = { onAllAsPlanned(week.asPlanned) },
            modifier = Modifier.sheetText().fillMaxWidth().height(52.dp),
        ) { Text("Всё прошло как в плане (${week.asPlanned.size})") }
    }

    // ——— Проверить ———
    if (week.envelopes.isNotEmpty() || week.different.isNotEmpty()) {
        Column(Modifier.sheetText()) { SectionTitle("Проверить") }
        if (week.envelopes.isNotEmpty()) {
            Column(Modifier.sheetText()) {
                Hint(
                    "Повседневные планы (еда, топливо, проезд) сами не отмечаются: внесите траты и уберите план — " +
                        "или отметьте его, если потратили столько же.",
                )
            }
            Days(week.envelopes, forecast, onMark, onOpen)
        }
        if (week.different.isNotEmpty()) {
            Column(Modifier.sheetText()) { Hint("Прошло не как в плане: другая сумма, другой день или без плана.") }
            Days(week.different, forecast, onMark = null, onOpen = onOpen)
        }
    }

    // ——— Повседневное за неделю ———
    if (week.everydayPlan > Money.ZERO || week.everydaySpent > Money.ZERO) {
        Sticky(Modifier.sheetText().fillMaxWidth().padding(top = 12.dp)) {
            SectionTitle("Повседневное за неделю")
            Row2("По плану", week.everydayPlan)
            Row2("Потрачено", week.everydaySpent)
            EverydayTotal(week)
        }
    }

    // ——— Сверка с банком ———
    Sticky(Modifier.sheetText().fillMaxWidth().padding(top = 12.dp)) {
        SectionTitle("Сверка с банком")
        val check = week.lastCheck
        Hint(
            if (check.isAdjustment) "Последняя сверка — ${Words.daysAgo(check.daysAgo)}, ${Words.dayMonth(check.date)}."
            else "Сверок ещё не было: расчёт идёт от суммы на старте.",
        )
        OutlineButton(onClick = onAdjust, modifier = Modifier.fillMaxWidth()) { Text("Сверить с банком") }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = LocalNotebook.current.pencil,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

/** Операции по дням: дата на полях, день чернилами, строки с отметкой «прошло» (если [onMark] не null). */
@Composable
private fun Days(ops: List<Operation>, forecast: Forecast, onMark: ((Operation) -> Unit)?, onOpen: (Operation) -> Unit) {
    val today = forecast.today
    ops.groupBy { it.date }.forEach { (date, dayOps) ->
        MarginRow(note = marginDate(date), spoken = Words.dayMonth(date), modifier = Modifier.padding(top = 4.dp)) {
            Column {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    Text(dayTitle(date, today), style = MaterialTheme.typography.labelLarge, color = LocalNotebook.current.text)
                }
                dayOps.forEach { op ->
                    OperationRow(
                        op,
                        forecast.budget,
                        onClick = { onOpen(op) },
                        onMark = onMark?.let { mark -> { mark(op) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun Row2(label: String, amount: Money) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Amount(amount, MoneyText.list, color = LocalNotebook.current.text)
    }
}

/** Итог: потратили больше или меньше плана — словами; больше — оранжевым, меньше — зелёным. */
@Composable
private fun EverydayTotal(week: WeekReview) {
    val d = week.everydayDifference
    val semantic = LocalSemanticColors.current
    val text = when {
        d == Money.ZERO -> "Ровно по плану"
        d > Money.ZERO -> "Больше плана на ${moneyText(d)}"
        else -> "Меньше плана на ${moneyText(-d)}"
    }
    TotalRow(
        text,
        labelColor = when {
            d > Money.ZERO -> semantic.warning
            d < Money.ZERO -> semantic.good
            else -> LocalNotebook.current.text
        },
    ) {}
}
