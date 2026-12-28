package com.akenory.planovo.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.MonthResults
import com.akenory.planovo.core.calc.NOTABLE_MIN
import com.akenory.planovo.core.calc.isNotable
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.MarkerProgress
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.categoryColor
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

/**
 * «Итоги месяца» (доска «Итоги месяца», этап 15а): «Ноябрь позади» — насколько стали меньше долги, сколько
 * потратили против плана и сколько трат внесли, куда ушло больше всего, одна идея на следующий месяц.
 * «Отлично, дальше» — карточка на главной больше не показывается; «Подробный отчёт» — отчёт месяца.
 * Больше половины трат без отметки ([MonthResults.unconfirmed], этап 25) — это ещё не итоги: ни похвалы, ни сравнения
 * с планом, а сколько не подтверждено и кнопка в «Разбор».
 * Заголовок страницы («Ноябрь позади») рисует [com.akenory.planovo.ui.ScrollPage].
 */
@Composable
fun MonthResultsContent(
    budget: Budget,
    results: MonthResults,
    onDone: () -> Unit,
    onOpenReport: () -> Unit,
    /** «Разобрать» — открыть «Разбор» с неподтверждённым. */
    onReview: () -> Unit = {},
) {
    if (results.unconfirmed) {
        Unconfirmed(results, onReview)
        Unexplained(results)
    } else {
        Confirmed(budget, results)
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val wide = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        if (results.unconfirmed) {
            OutlineButton(onClick = onDone, modifier = wide) { Text("Дальше") }
        } else {
            InkButton(onClick = onDone, modifier = wide) { Text("Отлично, дальше") }
        }
        MoreLink("Подробный отчёт за ${Words.monthName(results.month.month)}", onOpenReport)
    }
}

/** Месяц почти без отметок: сколько из трат — только план, и куда идти, чтобы стало фактом. */
@Composable
private fun Unconfirmed(results: MonthResults, onReview: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Sticky(Modifier.fillMaxWidth(), border = semantic.warning) {
        Text("Не подтверждено", style = MaterialTheme.typography.bodyLarge, color = semantic.warning)
        Amount(results.unchecked, MoneyText.hero, color = n.text)
        Text(
            "Из ${moneyText(results.expense)} за месяц. Это план, а не факт: загрузите выписку или ответьте в «Разборе» — тогда будут и итоги.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.text,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        InkButton(onClick = onReview, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Разобрать") }
    }
}

/** «Не разобрано»: деньги ушли — это показала сверка с банком, — а на что, не записано. Итог месяца с ними верен. */
@Composable
private fun Unexplained(results: MonthResults) {
    if (results.unexplained < NOTABLE_MIN) return
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Не разобрано", style = MaterialTheme.typography.bodyLarge, color = n.text, modifier = Modifier.weight(1f))
            Amount(results.unexplained, MoneyText.list, color = n.text)
        }
        Text("Ушло сверх записей: столько показали сверки с банком.", style = MaterialTheme.typography.bodySmall, color = n.pencil)
    }
}

@Composable
private fun Confirmed(budget: Budget, results: MonthResults) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current

    // Долги — главное (принцип 2: вперёд, а не вниз).
    results.debtsPaid?.takeIf { it > Money.ZERO }?.let { paid ->
        Sticky(Modifier.fillMaxWidth(), border = semantic.good) {
            Text("Долги стали меньше на", style = MaterialTheme.typography.bodyLarge, color = semantic.good)
            Amount(paid, MoneyText.hero, color = semantic.good)
        }
    }

    // Потратили и внесли — рядом; при крупном шрифте — друг под другом, иначе слова рвутся посередине.
    val spent: @Composable (Modifier) -> Unit = { m ->
        Sticky(m) {
            Text("Потратили", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            Amount(results.total, MoneyText.list, color = n.text)
            val diff = results.expenseDifference
            Text(
                expenseVsPlan(results, prefix = ""),
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    !isNotable(diff, results.expensePlan) -> n.pencil
                    diff < Money.ZERO -> semantic.good
                    else -> semantic.warning
                },
            )
        }
    }
    val entered: @Composable (Modifier) -> Unit = { m ->
        Sticky(m) {
            Text("Внесли трат", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            Text(results.entered.toString(), style = MoneyText.list, color = n.text)
            Text(
                if (results.fromStatements > 0) "из них ${results.fromStatements} — из выписок" else "отмечено «прошло»",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
        }
    }
    if (largeFont()) {
        spent(Modifier.fillMaxWidth())
        entered(Modifier.fillMaxWidth())
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            spent(Modifier.weight(1f).fillMaxHeight())
            entered(Modifier.weight(1f).fillMaxHeight())
        }
    }
    Unexplained(results)

    // Куда ушло больше всего — полосы от самой большой статьи.
    if (results.top.isNotEmpty()) {
        Sticky(Modifier.fillMaxWidth()) {
            SectionTitle("Куда ушло больше всего")
            val max = results.top.first().amount.kopecks.coerceAtLeast(1L)
            val hide = LocalHideAmounts.current
            // Шрифт от 150 %: сумма — под названием, иначе «Непредвиденное» рвётся посреди слова.
            val large = largeFont()
            results.top.forEach { t ->
                val name = budget.category(t.categoryId).name
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = titleLines(),
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!large) Amount(t.amount, MoneyText.list, color = n.text)
                    }
                    if (large) Amount(t.amount, MoneyText.list, Modifier.align(Alignment.End), color = n.text)
                    MarkerProgress(
                        t.amount.kopecks.toFloat() / max,
                        categoryColor(budget, t.categoryId),
                        description = "$name: " + if (hide) "скрыто" else Spoken.money(t.amount),
                        modifier = Modifier.height(6.dp),
                    )
                }
            }
        }
    }

    // Одна идея на следующий месяц.
    Sticky(Modifier.fillMaxWidth(), fill = n.highlight) {
        Text(
            "Одна идея на ${Words.monthName(results.month.plusMonths(1).month)}",
            style = HandText.note.hand(),
            color = n.text,
            modifier = Modifier.semantics { heading() },
        )
        Text(results.thought, style = MaterialTheme.typography.bodyLarge)
    }
}
