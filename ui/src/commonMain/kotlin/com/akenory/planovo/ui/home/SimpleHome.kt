package com.akenory.planovo.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.akenory.planovo.core.calc.NextTask
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.MoreLink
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
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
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
    today: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().semantics { paneTitle = "Деньги" }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 06.12, Дмитрий: «На картах» и дно — одной узкой полосой под рангом, ниже сумма на день и сразу «Сегодня»
        // (видеть траты при открытии, без прокрутки). «Лучше, чем месяц назад» — в «Отчётах».
        MoneyStrip(budget, home, onAdjust, onOpenDate)
        home.daily?.let { DailyHero(it) }
        today?.invoke()
        HardDayTile(budget, home, onOpenDate)
    }
}

/**
 * «Можно тратить сегодня» — одна сумма крупно, полоса «сколько из дневного потрачено» и одна строка под ней.
 * Сумма согласована со всем планом (05.12): впереди трудный день — урезана, запас — чуть больше плана.
 * Касание — «Как считается»: план, поправка по самому низкому дню и итог. TalkBack читает плитку одним узлом.
 */
@Composable
private fun DailyHero(daily: DailyAllowance) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    var open by rememberSaveable { mutableStateOf(false) }
    // Главная цифра экрана — единственная салатовая плитка; перерасход или урезано до нуля — плитка тёплого цвета.
    val warn = daily.overPlan || daily.overToday || daily.perDay == Money.ZERO
    val fill = if (warn) semantic.warningContainer else n.accent
    val ink = if (warn) n.text else n.onAccent
    val quiet = if (warn) n.pencil else n.onAccent.copy(alpha = 0.72f)
    Sticky(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = if (open) "скрыть расчёт" else "как считается") { open = !open }
            .semantics(mergeDescendants = true) {},
        fill = fill,
    ) {
        Text("Можно тратить сегодня", style = MaterialTheme.typography.labelLarge, color = quiet)
        val until = daily.daysToIncome?.let { "до дохода ${Words.days(it)}" } ?: "до конца месяца ${Words.days(daily.daysLeft)}"
        val left = if (warn) Money.ZERO else daily.todayLeft
        Amount(
            left,
            MoneyText.hero.copy(fontSize = 52.sp, lineHeight = 60.sp),
            color = if (daily.overPlan || daily.perDay == Money.ZERO) semantic.warning else ink,
            animate = true,
        )
        if (!daily.overPlan && daily.spentToday > Money.ZERO) {
            val spent = if (daily.perDay > Money.ZERO) (daily.spentToday.kopecks.toFloat() / daily.perDay.kopecks).coerceIn(0f, 1f) else 0f
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(6.dp).background(ink.copy(alpha = 0.15f), RoundedCornerShape(3.dp))) {
                Box(
                    Modifier.fillMaxWidth(spent).height(6.dp)
                        .background(if (daily.overToday) semantic.warning else ink, RoundedCornerShape(3.dp)),
                )
            }
        }
        val lowDay = daily.low?.let { Words.dayMonth(it) }
        when {
            daily.overPlan -> Caption("план до дохода потрачен · $until", semantic.warning)
            daily.overToday -> Caption("сегодня больше на ${sum(-daily.todayLeft)} · $until", semantic.warning)
            // Ноль на день — не повод не показать, сколько на еду всё-таки заложено (этап 25).
            daily.short && lowDay != null && daily.perDay == Money.ZERO -> {
                Caption("По плану ${sum(daily.planDay)} в день", n.text)
                Caption("впереди не хватает — дотянуть до $lowDay · $until", semantic.warning)
            }
            daily.short && lowDay != null -> Caption("меньше плана — дотянуть до $lowDay · $until", if (warn) semantic.warning else quiet)
            daily.spentToday > Money.ZERO -> Caption("потрачено ${sum(daily.spentToday)} из ${sum(daily.perDay)} · $until", quiet)
            else -> Caption(until, quiet)
        }
        if (open) DailyExplain(daily, if (warn) n.text else n.onAccent, quiet)
    }
}

/** «Как считается» под суммой на день: план повседневного, поправка по самому низкому дню, итог. */
@Composable
private fun DailyExplain(daily: DailyAllowance, ink: androidx.compose.ui.graphics.Color, quiet: androidx.compose.ui.graphics.Color) {
    val period = daily.daysToIncome?.let { "до дохода" } ?: "до конца месяца"
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Как считается", style = MaterialTheme.typography.titleSmall, color = ink)
        Text(
            "Повседневное по плану $period — ${sum(daily.plan)}, уже потрачено ${sum(daily.spentBefore)}: " +
                "по ${sum(daily.planDay)} в день на ${Words.days(daily.daysLeft)}.",
            style = MaterialTheme.typography.bodySmall, color = ink,
        )
        val low = daily.low
        val reserve = daily.reserve
        if (low != null && reserve != null) {
            val day = Words.dayMonth(low, withYear = low.year != daily.today.year)
            val per = sum(daily.adjust.abs())
            Text(
                if (daily.short) {
                    "С учётом всех трат из плана — платежей, ремонтов, подарков — самый низкий день впереди $day: " +
                        "на ${sum(reserve.abs())} ниже минимума. Чтобы дотянуть, — минус $per в день."
                } else {
                    "С учётом всех трат из плана — платежей, ремонтов, подарков — самый низкий день впереди $day: " +
                        "запас ${sum(reserve)} сверх минимума. Его можно тратить понемногу — плюс $per в день."
                },
                style = MaterialTheme.typography.bodySmall, color = ink,
            )
        }
        Text("Итого на сегодня — ${sum(daily.perDay)}. Тратите столько — план сбудется.", style = MaterialTheme.typography.bodySmall, color = quiet)
    }
}

/**
 * Узкая полоса (06.12, Дмитрий): слева «На картах» (касание — сверка с банком), справа «Дно · дата» — самый низкий
 * остаток впереди (касание — этот день в ленте). Высотой с плашку ранга.
 */
@Composable
private fun MoneyStrip(budget: Budget, home: Home, onAdjust: () -> Unit, onOpenDate: (kotlinx.datetime.LocalDate) -> Unit) {
    val n = LocalNotebook.current
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(24.dp)).background(n.sheet),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).clickable(onClickLabel = "сверить с банком", onClick = onAdjust)
                .padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
        ) {
            Caption("На картах")
            val balance = home.balance
            if (balance != null) {
                Amount(balance, MoneyText.big.copy(fontSize = 20.sp, lineHeight = 26.sp), color = zoneColor(budget.zoneOf(balance)), animate = true)
                // Когда сверяли: давно — оранжевым, сумме уже нельзя верить (этап 25).
                val check = home.lastCheck
                Caption(
                    when {
                        !check.isAdjustment -> "ещё не сверяли"
                        check.daysAgo <= 1 -> "сверено " + Words.relativeDay(check.date, home.today)
                        else -> "сверено " + Words.dayMonth(check.date, withYear = check.date.year != home.today.year)
                    },
                    if (check.daysAgo > STALE_DAYS) LocalSemanticColors.current.warning else n.pencil,
                )
            } else {
                Text("с ${Words.date(budget.account.startDate)}", style = MaterialTheme.typography.titleSmall)
            }
        }
        val bottom = home.bottom
        if (bottom != null) {
            Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 10.dp).background(n.border))
            Column(
                Modifier.weight(1f).clickable(onClickLabel = "открыть день в ленте") { onOpenDate(bottom.point.date) }
                    .padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
            ) {
                Caption("Дно · " + Words.dayMonth(bottom.point.date, withYear = bottom.point.date.year != home.today.year))
                Amount(bottom.point.balance, MoneyText.big.copy(fontSize = 20.sp, lineHeight = 26.sp), color = zoneColor(budget.zoneOf(bottom.point.balance)), animate = true)
            }
        }
    }
}

/** «на 12 300 ₽ лучше, чем месяц назад» — зелёным со стрелкой вверх; хуже — спокойно, серым (без красного). */
@Composable
internal fun ChangeLine(change: MonthChange) {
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
            Icon(PlanovoIcons.TrendingUp, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        }
        Text(text + debts, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(start = 6.dp))
    }
}

/**
 * Трудный день (принцип 3: проблема → действие) — одной плиткой: «Трудный день — 9 декабря» и что сделать, коротко
 * («отложите по 16 900 ₽ в октябре и ноябре»). Касание — этот день в ленте, там подробности.
 */
@Composable
private fun HardDayTile(budget: Budget, home: Home, onOpenDate: (kotlinx.datetime.LocalDate) -> Unit) {
    val hard = home.hardDay ?: return
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val pen = if (hard.critical) semantic.critical else semantic.warning
    val movable = hard.movable
    val action = when {
        movable != null && hard.movingFixes -> "перенесите «${budget.labelOf(movable).title}» на после ${Words.dayMonth(hard.date)}"
        hard.months.size == 1 && hard.months.single() == hard.date.yearMonth -> "отложите ${sum(hard.setAside)} до ${Words.dayMonth(hard.date)}"
        hard.months.size > 3 -> "откладывайте по ${sum(hard.setAside)} в месяц"
        else -> "отложите по ${sum(hard.setAside)} ${Words.inMonths(hard.months)}"
    }
    NoticeTile(onClickLabel = "открыть день", onClick = { onOpenDate(hard.date) }, border = pen) {
        Box(
            Modifier.size(32.dp).background(if (hard.critical) semantic.criticalContainer else semantic.warningContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(PlanovoIcons.Flag, contentDescription = null, tint = pen, modifier = Modifier.size(18.dp)) }
        Column(Modifier.weight(1f)) {
            Text(
                "Трудный день — ${Words.dayMonth(hard.date, withYear = hard.date.year != home.today.year)}",
                style = MaterialTheme.typography.titleMedium,
                color = n.text,
                modifier = Modifier.semantics { heading() },
            )
            Caption(action.replaceFirstChar { it.uppercaseChar() }, if (hard.critical) pen else n.pencil)
        }
    }
}

/** Плитка-строка: содержимое в ряд и шеврон справа; вся плитка — одно касание. */
@Composable
internal fun NoticeTile(
    onClickLabel: String,
    onClick: () -> Unit,
    border: Color = Color.Unspecified,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth().clickable(onClickLabel = onClickLabel, onClick = onClick), border = border) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
            Icon(PlanovoIcons.Chevron, contentDescription = null, tint = n.pencil, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Итоги месяца на главной 1–3 числа (доска «Итоги месяца»): «Ноябрь позади» и, если есть, «долги меньше на …»;
 * касание — экран итогов. После «Отлично, дальше» карточка не показывается.
 */
@Composable
internal fun ResultsNote(results: MonthResults, onOpen: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    NoticeTile(onClickLabel = "посмотреть итоги", onClick = onOpen, border = if (results.unconfirmed) Color.Unspecified else semantic.good) {
        Column(Modifier.weight(1f)) {
            Text(results.title, style = MaterialTheme.typography.titleSmall, color = n.text, modifier = Modifier.semantics { heading() })
            // Месяц почти без отметок — хвалить не за что: сначала разобрать.
            val paid = results.debtsPaid?.takeIf { it > Money.ZERO && !results.unconfirmed }
            Caption(if (paid != null) "Долги меньше на ${sum(paid)}" else "Посмотреть итоги", if (paid != null) semantic.good else n.pencil)
        }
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
    NoticeTile(onClickLabel = "разобрать выписку", onClick = onOpen) {
        Text(
            "$waiting ${Words.plural(waiting, "трата", "траты", "трат")} из банка ${Words.plural(waiting, "ждёт", "ждут", "ждут")} вас",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Что ждёт ответа (этап 25). После перерыва — «Начать с сегодня»: одна сверка вместо разбора каждого дня; прошлое —
 * отдельно, когда захочется. Без перерыва — одна строка в «Разбор»; ничего не ждёт — плитки нет.
 */
@Composable
internal fun WaitingNote(home: Home, onAdjust: () -> Unit, onOpen: () -> Unit) {
    val pause = home.pause
    if (pause == null) {
        val count = home.waiting.questions
        if (count > 0) {
            NoticeTile(onClickLabel = "открыть разбор", onClick = onOpen) {
                Text("Разобрать прошедшее · $count", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            }
        }
        return
    }
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth(), border = n.accent) {
        Text("Перерыв — ${Words.days(pause.days)}", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        Caption("Сверьте карты — и суммы снова верны. Прошлое разберёте потом.", modifier = Modifier.padding(bottom = 10.dp))
        InkButton(onClick = onAdjust, modifier = Modifier.fillMaxWidth()) { Text("Начать с сегодня") }
        MoreLink("разобрать прошлое", onClick = onOpen)
    }
}

/** Через столько дней после сверки дата под «На картах» — оранжевая. */
private const val STALE_DAYS = 14

/**
 * «Ближайшая задача» (04.12, Дмитрий): что делать сейчас ради следующего ранга и сколько уже сделано — полосой.
 * Срочное («вернуть взятое из подушки») — оранжевой меткой «Сначала это». Касание — «Путь».
 */
@Composable
internal fun NextTaskTile(task: NextTask, onOpen: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val title = when (task.kind) {
        NextTask.Kind.RETURN_CUSHION -> "Вернуть подушку"
        NextTask.Kind.CLOSE_DEBTS -> "Закрыть новый кредит"
        NextTask.Kind.RETURN_TAKEN -> "Вернуть взятое из подушки"
        NextTask.Kind.CUSHION_STEP -> "Подушка до «${task.rankName}»"
        NextTask.Kind.DEBT_STEP -> "Кредиты до «${task.rankName}»"
    }
    val line = when (task.kind) {
        NextTask.Kind.RETURN_CUSHION -> "${sum(task.have)} из ${sum(task.goal)} · не хватает ${sum(task.goal - task.have)}"
        NextTask.Kind.CLOSE_DEBTS -> "осталось ${sum(task.goal)}" + (task.note?.let { " · $it" } ?: "")
        NextTask.Kind.RETURN_TAKEN -> "вернули ${sum(task.have)} из ${sum(task.goal)}"
        NextTask.Kind.CUSHION_STEP -> "${sum(task.have)} из ${sum(task.goal)}" + (task.stepLeft?.let { " · до шага ещё ${sum(it)}" } ?: "")
        NextTask.Kind.DEBT_STEP -> "шаг ${task.stepNo} из ${task.stepTotal}" + (task.note?.let { " · $it" } ?: "")
    }
    val color = if (task.urgent) semantic.warning else n.ink
    NoticeTile(onClickLabel = "открыть путь", onClick = onOpen) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (task.urgent) "СНАЧАЛА ЭТО" else "БЛИЖАЙШАЯ ЗАДАЧА", style = MaterialTheme.typography.labelMedium, color = color)
            Text(title, style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
            task.progress?.let { p ->
                Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(6.dp).background(n.border, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(p).height(6.dp).background(color, RoundedCornerShape(3.dp)))
                }
            }
            Caption(line)
        }
    }
}

/** Личный разбор (этап 23) одной строкой: «Кафе −2 000 ₽ в месяц → на 2 месяца раньше»; касание — «Советы». */
@Composable
internal fun LeakNote(leak: com.akenory.planovo.core.calc.Advice.Leak, onOpen: () -> Unit) {
    val n = LocalNotebook.current
    val earlier = leak.monthsEarlier
    val months = { m: Int -> "$m ${Words.plural(m, "месяц", "месяца", "месяцев")}" }
    NoticeTile(onClickLabel = "открыть советы", onClick = onOpen) {
        Column(Modifier.weight(1f)) {
            Text("«${leak.name}» на ${sum(leak.cut)} меньше в месяц", style = MaterialTheme.typography.titleSmall, color = n.text)
            Caption(
                if (earlier != null && earlier > 0) "${leak.goalName} на ${months(earlier)} раньше"
                else "${leak.goalName} через ${months(leak.monthsWith)}",
                LocalSemanticColors.current.good,
            )
        }
    }
}
