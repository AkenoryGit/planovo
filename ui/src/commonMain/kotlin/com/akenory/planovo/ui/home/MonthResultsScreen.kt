package com.akenory.planovo.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.MarkerProgress
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.categoryColor
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

/**
 * «Итоги месяца» (доска «Итоги месяца», этап 15а): «Ноябрь позади» — насколько стали меньше долги, сколько
 * потратили против плана и сколько трат внесли, куда ушло больше всего, одна идея на следующий месяц.
 * «Отлично, дальше» — карточка на главной больше не показывается; «Подробный отчёт» — отчёт месяца.
 * Заголовок страницы («Ноябрь позади») рисует [com.akenory.planovo.ui.ScrollPage].
 */
@Composable
fun MonthResultsContent(
    budget: Budget,
    results: MonthResults,
    onDone: () -> Unit,
    onOpenReport: () -> Unit,
) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Text("ИТОГИ МЕСЯЦА", style = MaterialTheme.typography.labelMedium, color = n.pencil)

    // Долги — главное (принцип 2: вперёд, а не вниз).
    results.debtsPaid?.takeIf { it > Money.ZERO }?.let { paid ->
        Sticky(Modifier.fillMaxWidth(), border = semantic.good) {
            Text("Долги стали меньше на", style = MaterialTheme.typography.bodyLarge, color = semantic.good)
            Amount(paid, MoneyText.hero, color = semantic.good)
        }
    }

    // Потратили и внесли.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Sticky(Modifier.weight(1f)) {
            Text("Потратили", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            Amount(results.expense, MoneyText.list, color = n.text)
            val diff = results.expenseDifference
            val notable = com.akenory.planovo.core.calc.isNotable(diff, results.expensePlan)
            Text(
                expenseVsPlan(results, prefix = ""),
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    !notable -> n.pencil
                    diff < Money.ZERO -> semantic.good
                    else -> semantic.warning
                },
            )
        }
        Sticky(Modifier.weight(1f)) {
            Text("Внесли трат", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            Text(results.entered.toString(), style = MoneyText.list, color = n.text)
            Text(
                if (results.fromStatements > 0) "из них ${results.fromStatements} — из выписок" else "отмечено «прошло»",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
        }
    }

    // Куда ушло больше всего — полосы от самой большой статьи.
    if (results.top.isNotEmpty()) {
        Sticky(Modifier.fillMaxWidth()) {
            SectionTitle("Куда ушло больше всего")
            val max = results.top.first().amount.kopecks.coerceAtLeast(1L)
            val hide = LocalHideAmounts.current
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
                        Amount(t.amount, MoneyText.list, color = n.text)
                    }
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

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        InkButton(onClick = onDone, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Отлично, дальше") }
        MoreLink("Подробный отчёт за ${Words.monthName(results.month.month)}", onOpenReport)
    }
}
