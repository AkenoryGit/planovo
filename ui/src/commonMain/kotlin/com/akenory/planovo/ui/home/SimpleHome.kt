package com.akenory.planovo.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calc.DailyAllowance
import com.akenory.planovo.core.calc.HardDay
import com.akenory.planovo.core.calc.Home
import com.akenory.planovo.core.calc.MonthChange
import com.akenory.planovo.core.calc.MonthResults
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.handUnderline
import com.akenory.planovo.ui.components.labelOf
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.components.zoneColor
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

// Новая главная (этап 15а): сверху — «Деньги» (на картах, лучше ли, чем месяц назад, трудный день → действие),
// сумма на день, итоги месяца 1–3 числа и недельный разбор. Подробные цифры — «Подробный вид» в настройках.

/** Сумма для фразы: «12 300 ₽» или точки, если суммы скрыты. */
@Composable
private fun sum(m: Money): String = moneyText(m)

@Composable
private fun Caption(text: String, color: Color = LocalNotebook.current.pencil, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = modifier)
}

/**
 * «На картах» (было «Свободные деньги»): крупная сумма в цвете зоны, ниже — лучше ли, чем месяц назад, и когда
 * сверялись с банком. Касание — сверка с банком.
 */
@Composable
internal fun MoneyBlock(budget: Budget, home: Home, onAdjust: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "сверить с банком", onClick = onAdjust)) {
        Text("На картах", style = MaterialTheme.typography.bodyMedium, color = LocalNotebook.current.pencil)
        val balance = home.balance
        if (balance != null) {
            val zone = budget.zoneOf(balance)
            val color = zoneColor(zone)
            Amount(
                balance,
                MoneyText.hero,
                Modifier.handUnderline(color, seed = 7, fraction = 0.94f).padding(bottom = 8.dp),
                color = color,
                animate = true,
            )
            when (zone) {
                Zone.OK -> Unit
                Zone.BELOW_MINIMUM -> Caption(if (budget.settings.minimum == Money.ZERO) "в долг по кредиткам" else "ниже минимума", color)
                Zone.BELOW_LIMIT -> Caption("ниже лимитов кредиток", color)
            }
            home.change?.let { ChangeLine(it) }
        } else {
            Text("Расчёт начнётся с ${Words.date(budget.account.startDate)}", style = MaterialTheme.typography.titleMedium)
        }
        val check = home.lastCheck
        Caption(
            (if (check.isAdjustment) "сверка с банком " else "сумма на старте ") +
                "${Words.short(check.date)} · ${Words.daysAgo(check.daysAgo)}",
        )
    }
}

/** «на 12 300 ₽ лучше, чем месяц назад» — зелёным; хуже — спокойно, карандашом (без красного). */
@Composable
private fun ChangeLine(change: MonthChange) {
    val hide = LocalHideAmounts.current
    val total = change.total
    val text = when {
        total == Money.ZERO -> "как месяц назад"
        hide -> if (change.better) "лучше, чем месяц назад" else "хуже, чем месяц назад"
        change.better -> "на ${sum(total)} лучше, чем месяц назад"
        else -> "на ${sum(-total)} хуже, чем месяц назад"
    }
    val debts = if (change.debts > Money.ZERO && !hide) " · долги меньше на ${sum(change.debts)}" else ""
    Text(
        text + debts,
        style = MaterialTheme.typography.bodyLarge,
        color = if (change.better) LocalSemanticColors.current.good else LocalNotebook.current.pencil,
    )
}

/**
 * Сумма на день: «На повседневное — 1 200 ₽ в день, до дохода 9 дней». Потратили сегодня больше — «сегодня уже
 * больше на 300 ₽, завтра — 1 150 ₽». План периода уже израсходован — так и пишем, без нуля крупно.
 */
@Composable
internal fun DailyNote(daily: DailyAllowance) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth(), border = n.ink) {
        Text("На повседневное", style = HandText.note.hand(), color = n.ink)
        val until = daily.daysToIncome?.let { "до дохода ${Words.days(it)}" } ?: "до конца месяца ${Words.days(daily.daysLeft)}"
        if (daily.overPlan) {
            Text(
                "План до дохода уже потрачен: больше на ${sum(daily.spentBefore - daily.plan)}",
                style = MaterialTheme.typography.bodyLarge,
            )
            Caption("$until · дальше — по факту; план статей — во вкладке «План»")
            return@Sticky
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Amount(daily.perDay, MoneyText.big, color = n.text, animate = true)
            Text(" в день", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 2.dp))
        }
        Caption(until)
        when {
            daily.overToday -> {
                val tomorrow = daily.tomorrow
                Caption(
                    "сегодня уже больше на ${sum(-daily.todayLeft)}" + (tomorrow?.let { " · завтра — ${sum(it)}" } ?: ""),
                    LocalSemanticColors.current.warning,
                )
            }
            daily.spentToday > Money.ZERO -> Caption("сегодня осталось ${sum(daily.todayLeft)}")
        }
    }
}

/**
 * Трудный день вместо «дна» (принцип 3: проблема → действие): когда и чего не хватит, и что сделать — отложить
 * с каждого поступления или перенести покупку. Красным — только если не хватит даже кредиток.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HardDayNote(
    budget: Budget,
    home: Home,
    onOpenDate: (kotlinx.datetime.LocalDate) -> Unit,
    onOpenOp: (Operation) -> Unit,
) {
    val hard = home.hardDay
    val n = LocalNotebook.current
    if (hard == null) {
        val extra = home.extra?.takeIf { it.allowed }
        Caption(
            "Трудных дней впереди нет" + (extra?.let { " · сверх плана можно ${sum(it.amount)}" } ?: ""),
            modifier = Modifier.padding(vertical = 4.dp),
        )
        return
    }
    val semantic = LocalSemanticColors.current
    val pen = if (hard.critical) semantic.critical else n.ink
    Sticky(Modifier.fillMaxWidth(), border = pen, fill = if (hard.critical) semantic.criticalContainer else n.sheet) {
        Text(
            "Трудный день — ${Words.dayMonth(hard.date, withYear = hard.date.year != home.today.year)}",
            style = HandText.note.hand(),
            color = pen,
            modifier = Modifier.semantics { heading() },
        )
        Caption(Words.inDays(hard.daysUntil))
        val problem = when {
            hard.critical -> "Не хватит даже кредиток: ${sum(hard.belowLimitBy!!)}."
            budget.settings.minimum == Money.ZERO -> "На картах будет ${sum(hard.balance)} — в долг по кредиткам."
            else -> "Остаток будет ниже минимума на ${sum(hard.shortfall)}."
        }
        Text(problem, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
        val movable = hard.movable
        val goal = if (hard.critical) "чтобы хватило" else "чтобы обойтись без долга"
        val action = when {
            movable != null && hard.movingFixes ->
                "Перенесите «${budget.labelOf(movable).title}» на после ${Words.dayMonth(hard.date)} — и хватит."
            hard.incomes > 0 -> "Откладывайте по ${sum(hard.setAside)} с каждого поступления до него — $goal."
            else -> "Урежьте траты до него на ${sum(hard.setAside)} — $goal."
        }
        Text(action, style = MaterialTheme.typography.bodyLarge, color = n.ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PenButton(onClick = { onOpenDate(hard.date) }) { Text("Открыть день") }
            movable?.let { op ->
                PenButton(onClick = { onOpenOp(op) }) {
                    Text("Перенести «${budget.labelOf(op).title}»", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * «Ноябрь позади» — итоги месяца 1–3 числа: насколько уменьшились долги, траты против плана, главные статьи и одна
 * мысль на следующий месяц; «Подробно» — отчёт месяца.
 */
@Composable
internal fun ResultsNote(budget: Budget, results: MonthResults, onOpenReport: (YearMonth) -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Sticky(Modifier.fillMaxWidth(), border = n.ink) {
        Text(results.title, style = HandText.note.hand(), color = n.ink, modifier = Modifier.semantics { heading() })
        results.debtsPaid?.takeIf { it > Money.ZERO }?.let {
            Text("Долги меньше на ${sum(it)}", style = MaterialTheme.typography.bodyLarge, color = semantic.good)
        }
        val diff = results.expenseDifference
        val plan = when {
            !com.akenory.planovo.core.calc.isNotable(diff, results.expensePlan) -> "Траты — как в плане"
            diff > Money.ZERO -> "Траты больше плана на ${sum(diff)}"
            else -> "Траты меньше плана на ${sum(-diff)}"
        }
        Text(plan, style = MaterialTheme.typography.bodyLarge)
        if (results.top.isNotEmpty()) {
            Caption("Больше всего ушло:", modifier = Modifier.padding(top = 4.dp))
            results.top.forEach { t ->
                Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        budget.category(t.categoryId).name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = titleLines(),
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Amount(t.amount, MoneyText.caption, color = n.text)
                }
            }
        }
        Text(results.thought, style = MaterialTheme.typography.bodyMedium, color = n.ink, modifier = Modifier.padding(top = 4.dp))
        PenButton(onClick = { onOpenReport(results.month) }) { Text("Подробно") }
    }
}

/** «Разобрать неделю»: сколько прошлого плана без отметки — касание открывает недельный разбор. */
@Composable
internal fun WeekNote(unchecked: Int, onOpen: () -> Unit) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth().clickable(onClickLabel = "разобрать неделю", onClick = onOpen), border = n.ink) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Разобрать неделю", style = MaterialTheme.typography.bodyLarge)
                Caption("без отметки: ${Words.operations(unchecked)}")
            }
            Text("Разобрать", style = MaterialTheme.typography.labelLarge, color = n.ink)
        }
    }
}
