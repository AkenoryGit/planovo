package com.akenory.planovo.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.paneTitle
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.components.PlanovoIcons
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
 * Главная «Графита» (этап 22, холст «Графит», доска «Главная»): плитка «Можно тратить сегодня» с полосой
 * «потрачено», строка «лучше, чем месяц назад», две плитки — «На картах» (касание — сверка с банком) и самый
 * низкий день впереди; трудный день — отдельной плиткой с действием.
 */
@Composable
internal fun MoneyCard(
    budget: Budget,
    home: Home,
    onAdjust: () -> Unit,
    onOpenDate: (kotlinx.datetime.LocalDate) -> Unit,
    onOpenOp: (Operation) -> Unit,
) {
    Column(Modifier.fillMaxWidth().semantics { paneTitle = "Деньги" }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        home.daily?.let { DailyHero(it) }
        home.change?.let { ChangeLine(it) }
        MoneyTiles(budget, home, onAdjust, onOpenDate)
        home.hardDay?.let { hard ->
            val semantic = LocalSemanticColors.current
            Sticky(Modifier.fillMaxWidth(), border = if (hard.critical) semantic.critical else semantic.warning) {
                HardDayRow(budget, home, onOpenDate, onOpenOp)
            }
        }
    }
}

/**
 * «Можно тратить сегодня» — крупно; под суммой полоса «сколько из дневного уже потрачено» и «до дохода N дней».
 * Потратили сегодня больше — «сегодня уже больше на …, завтра — …» оранжевым. План периода уже израсходован —
 * так и пишем, без нуля крупно. TalkBack читает плитку одним узлом, суммы словами.
 */
@Composable
private fun DailyHero(daily: DailyAllowance) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Sticky(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text("Можно тратить сегодня", style = MaterialTheme.typography.titleSmall, color = n.pencil)
        val until = daily.daysToIncome?.let { "до дохода ${Words.days(it)}" } ?: "до конца месяца ${Words.days(daily.daysLeft)}"
        if (daily.overPlan) {
            Text(
                "План до дохода уже потрачен: больше на ${sum(daily.spentBefore - daily.plan)}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 6.dp),
            )
            Caption("$until · дальше — по факту; план статей — во вкладке «План»")
            return@Sticky
        }
        val left = if (daily.overToday) Money.ZERO else daily.todayLeft
        Amount(left, MoneyText.hero.copy(fontSize = 44.sp, lineHeight = 52.sp), color = n.text, animate = true, modifier = Modifier.padding(top = 4.dp))
        val spent = if (daily.perDay > Money.ZERO) (daily.spentToday.kopecks.toFloat() / daily.perDay.kopecks).coerceIn(0f, 1f) else 0f
        Box(
            Modifier.padding(top = 14.dp).fillMaxWidth().height(8.dp)
                .background(n.border, RoundedCornerShape(4.dp)),
        ) {
            Box(
                Modifier.fillMaxWidth(spent).height(8.dp)
                    .background(if (daily.overToday) semantic.warning else n.ink, RoundedCornerShape(4.dp)),
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Caption("потрачено ${sum(daily.spentToday)} из ${sum(daily.perDay)}", modifier = Modifier.weight(1f))
            Caption(until)
        }
        if (daily.overToday) {
            val tomorrow = daily.tomorrow
            Caption(
                "сегодня уже больше на ${sum(-daily.todayLeft)}" + (tomorrow?.let { " · завтра — ${sum(it)}" } ?: ""),
                semantic.warning,
            )
        }
    }
}

/** Две плитки: «На картах» (касание — сверка с банком) и самый низкий день впереди (касание — этот день в ленте). */
@Composable
private fun MoneyTiles(budget: Budget, home: Home, onAdjust: () -> Unit, onOpenDate: (kotlinx.datetime.LocalDate) -> Unit) {
    val n = LocalNotebook.current
    val tiles: List<@Composable (Modifier) -> Unit> = listOfNotNull(
        { m: Modifier ->
            Sticky(m.clickable(onClickLabel = "сверить с банком", onClick = onAdjust)) {
                Caption("На картах")
                val balance = home.balance
                if (balance != null) {
                    val zone = budget.zoneOf(balance)
                    Amount(balance, MoneyText.big, color = zoneColor(zone), animate = true)
                    val check = home.lastCheck
                    Caption(
                        when (zone) {
                            Zone.OK -> (if (check.isAdjustment) "сверка " else "старт ") + Words.daysAgo(check.daysAgo)
                            Zone.BELOW_MINIMUM -> if (budget.settings.minimum == Money.ZERO) "в долг по кредиткам" else "ниже минимума"
                            Zone.BELOW_LIMIT -> "ниже лимитов кредиток"
                        },
                        if (zone == Zone.OK) n.pencil else zoneColor(zone),
                    )
                } else {
                    Text("с ${Words.date(budget.account.startDate)}", style = MaterialTheme.typography.titleMedium)
                }
            }
        },
        home.bottom?.let { bottom ->
            { m: Modifier ->
                Sticky(m.clickable(onClickLabel = "открыть день в ленте") { onOpenDate(bottom.point.date) }) {
                    Caption("Самый низкий")
                    val zone = budget.zoneOf(bottom.point.balance)
                    Amount(bottom.point.balance, MoneyText.big, color = zoneColor(zone), animate = true)
                    Caption(Words.dayMonth(bottom.point.date, withYear = bottom.point.date.year != home.today.year))
                }
            }
        },
    )
    if (com.akenory.planovo.ui.components.largeFont() || tiles.size == 1) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { tiles.forEach { it(Modifier.fillMaxWidth()) } }
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            tiles.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/** «на 12 300 ₽ лучше, чем месяц назад» — зелёным со стрелкой вверх; хуже — спокойно, серым (без красного). */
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
    val color = if (change.better) LocalSemanticColors.current.good else LocalNotebook.current.pencil
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (change.better) {
            Icon(PlanovoIcons.TrendingUp, contentDescription = null, tint = color, modifier = Modifier.size(20.dp).padding(end = 2.dp))
        }
        Text(text + debts, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.padding(start = 6.dp))
    }
}

/**
 * Трудный день (принцип 3: проблема → действие): «Трудный день — 9 февраля. Чтобы пройти его спокойно,
 * отложите по 30 000 ₽ в декабре и январе» или перенести покупку. Красным — только если не хватит даже кредиток.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HardDayRow(
    budget: Budget,
    home: Home,
    onOpenDate: (kotlinx.datetime.LocalDate) -> Unit,
    onOpenOp: (Operation) -> Unit,
) {
    val hard = home.hardDay
    val n = LocalNotebook.current
    if (hard == null) return
    }
    val semantic = LocalSemanticColors.current
    val pen = if (hard.critical) semantic.critical else semantic.warning
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 2.dp, end = 10.dp).size(32.dp)
                .background(if (hard.critical) semantic.criticalContainer else semantic.warningContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(PlanovoIcons.Flag, contentDescription = null, tint = pen, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                "Трудный день — ${Words.dayMonth(hard.date, withYear = hard.date.year != home.today.year)}",
                style = MaterialTheme.typography.titleMedium,
                color = n.text,
                modifier = Modifier.semantics { heading() },
            )
            val problem = when {
                hard.critical -> "Не хватит даже кредиток: ${sum(hard.belowLimitBy!!)}."
                budget.settings.minimum == Money.ZERO -> "На картах будет ${sum(hard.balance)} — в долг по кредиткам."
                else -> "Остаток будет ниже минимума на ${sum(hard.shortfall)}."
            }
            Caption("${Words.inDays(hard.daysUntil).replaceFirstChar { it.uppercaseChar() }}. $problem", color = if (hard.critical) pen else n.pencil)
            val movable = hard.movable
            val calm = if (hard.critical) "Чтобы хватило" else "Чтобы пройти его спокойно"
            val action = when {
                movable != null && hard.movingFixes ->
                    "$calm, перенесите «${budget.labelOf(movable).title}» на после ${Words.dayMonth(hard.date)}."
                hard.months.size == 1 && hard.months.single() == hard.date.yearMonth ->
                    "$calm, отложите ${sum(hard.setAside)} до ${Words.dayMonth(hard.date)}."
                hard.months.size > 3 -> "$calm, откладывайте по ${sum(hard.setAside)} в месяц до ${Words.dayMonth(hard.date)}."
                else -> "$calm, отложите по ${sum(hard.setAside)} ${Words.inMonths(hard.months)}."
            }
            Text(action, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 2.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PenButton(onClick = { onOpenDate(hard.date) }) { Text("Открыть день →") }
                movable?.let { op ->
                    PenButton(onClick = { onOpenOp(op) }) {
                        Text("Перенести «${budget.labelOf(op).title}»", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * Итоги месяца на главной 1–3 числа (доска «Итоги месяца»): «Ноябрь позади», насколько уменьшились долги и траты
 * против плана; касание — экран итогов. После «Отлично, дальше» карточка не показывается.
 */
@Composable
internal fun ResultsNote(results: MonthResults, onOpen: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Sticky(Modifier.fillMaxWidth().clickable(onClickLabel = "посмотреть итоги", onClick = onOpen), border = semantic.good) {
        Text(results.title, style = HandText.section.hand(), color = n.text, modifier = Modifier.semantics { heading() })
        results.debtsPaid?.takeIf { it > Money.ZERO }?.let {
            Text("Долги стали меньше на ${sum(it)}", style = MaterialTheme.typography.bodyLarge, color = semantic.good)
        }
        Text(expenseVsPlan(results), style = MaterialTheme.typography.bodyLarge)
        Text("Посмотреть итоги →", style = MaterialTheme.typography.labelLarge, color = n.ink, modifier = Modifier.padding(top = 6.dp))
    }
}

/** «на 7 300 ₽ меньше плана», «больше плана на …» или «как в плане» — по заметности (от 500 ₽ и 5 %). */
@Composable
internal fun expenseVsPlan(results: MonthResults, prefix: String = "Траты "): String {
    val diff = results.expenseDifference
    return when {
        !com.akenory.planovo.core.calc.isNotable(diff, results.expensePlan) -> prefix + "как в плане"
        diff > Money.ZERO -> prefix + "больше плана на ${sum(diff)}"
        else -> prefix + "меньше плана на ${sum(-diff)}"
    }
}

/** «12 трат из банка ждут вас» — разбор выписки начат, но не внесён (этап 16); касание — экран разбора. */
@Composable
internal fun BankNote(waiting: Int, onOpen: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Sticky(Modifier.fillMaxWidth().clickable(onClickLabel = "разобрать выписку", onClick = onOpen), border = semantic.warning) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$waiting ${Words.plural(waiting, "трата", "траты", "трат")} из банка ${Words.plural(waiting, "ждёт", "ждут", "ждут")} вас",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Text("Разобрать", style = MaterialTheme.typography.labelLarge, color = n.ink)
        }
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
