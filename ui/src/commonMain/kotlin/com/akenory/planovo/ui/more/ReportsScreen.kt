@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.akenory.planovo.core.calc.notable
import com.akenory.planovo.ui.components.MoreLink
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.MonthReport
import com.akenory.planovo.core.calc.MonthState
import com.akenory.planovo.core.calc.MonthSummary
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.PlanFactLine
import com.akenory.planovo.core.calc.SectionPlanFact
import com.akenory.planovo.core.calc.isFinished
import com.akenory.planovo.core.calc.isIncome
import com.akenory.planovo.core.calc.monthReport
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.components.balanceColor
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.PaperSheet
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.hatch
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.components.spokenMoney
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/**
 * Отчёты (ТЗ 5.5, ТЗ дизайна 7): итоги по месяцам — строки ведомости по годам: пришло, ушло, остаток
 * на конец, под строкой — самый низкий остаток. Касание месяца — подробно: план, факт и разница по статьям.
 * Здесь же удобно сверять Planovo с Excel.
 */
@Composable
fun ReportsContent(
    budget: Budget,
    months: List<MonthSummary>,
    wide: Boolean,
    onOpenMonth: (YearMonth) -> Unit = {},
    change: com.akenory.planovo.core.calc.MonthChange? = null,
) {
    // «Лучше, чем месяц назад» — переехало сюда с главной (06.12).
    change?.let { com.akenory.planovo.ui.home.ChangeLine(it) }
    Text(
        "Итоги по месяцам. Коснитесь месяца — план, факт и разница по статьям.",
        style = MaterialTheme.typography.bodyMedium,
        color = LocalNotebook.current.pencil,
    )
    val large = largeFont()
    months.groupBy { it.month.year }.forEach { (year, list) ->
        Column {
            SectionTitle("$year")
            if (!large) LedgerHeader()
            list.forEach { m -> LedgerRow(m, budget, large) { onOpenMonth(m.month) } }
        }
    }
}

/** Ширина столбца суммы в ведомости; не влезает — сумма сама уменьшается. */
private val LedgerCell = 78.dp

/** Шапка ведомости: подписи столбцов карандашом, под ними черта чернилами. */
@Composable
private fun LedgerHeader() {
    val n = LocalNotebook.current
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawLine(n.ink, Offset(0f, size.height), Offset(size.width, size.height), 1.5.dp.toPx()) }
            .padding(bottom = 4.dp)
            .clearAndSetSemantics {},
    ) {
        Spacer(Modifier.weight(1f))
        listOf("пришло", "ушло", "на конец").forEach {
            Text(it, style = MaterialTheme.typography.labelSmall, color = n.pencil, textAlign = TextAlign.End, modifier = Modifier.width(LedgerCell))
        }
    }
}

/**
 * Строка ведомости: месяц от руки, три суммы столбиками; ниже карандашом — самый низкий остаток и «не разобрано».
 * Крупный шрифт: столбцам тесно — остаток на конец рядом с месяцем, «пришло · ушло» строкой ниже.
 */
@Composable
private fun LedgerRow(m: MonthSummary, budget: Budget, large: Boolean, onClick: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val end = m.endBalance
    val endColor = end?.let { balanceColor(budget, it) } ?: n.text
    val notes = buildList {
        if (large) add("пришло ${moneyText(m.income, showPlus = true)} · ушло ${moneyText(-m.expense)}")
        m.minBalance?.let { add("самый низкий ${moneyText(it.balance)}, ${Words.short(it.date)}") }
        if (m.checks != Money.ZERO) add("${checksLabel(m.checks).replaceFirstChar { it.lowercaseChar() }} ${moneyText(if (m.checks.isNegative) -m.checks else m.checks)}")
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "открыть месяц", onClick = onClick)
            .drawBehind {
                val y = size.height - 0.5.dp.toPx()
                drawLine(n.pencil.copy(alpha = 0.45f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            .heightIn(min = 56.dp)
            .padding(vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                Words.month(m.month).substringBefore(' '),
                style = HandText.more.hand(),
                color = n.text,
                modifier = Modifier.weight(1f),
            )
            // TalkBack читает сумму вместе с подписью столбца: шапка ведомости для него скрыта.
            if (!large) {
                LedgerAmount(m.income, semantic.good, showPlus = true, label = "пришло")
                LedgerAmount(-m.expense, n.text, label = "ушло")
            }
            if (end != null) LedgerAmount(end, endColor, bold = true, cell = !large, label = "на конец") else Text("—", style = MoneyText.caption, color = n.pencil)
        }
        if (notes.isNotEmpty()) {
            Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = n.pencil)
        }
    }
}

/** Сумма в столбце ведомости — без «₽» (рубли и так понятны, столбцам тесно); TalkBack читает её словами. */
@Composable
private fun LedgerAmount(value: Money, color: Color, showPlus: Boolean = false, bold: Boolean = false, cell: Boolean = true, label: String) {
    val spoken = "$label ${spokenMoney(value, showPlus)}"
    if (!cell) {
        Box(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
            Amount(value, MoneyText.list.copy(fontWeight = FontWeight.Bold), color = color, showPlus = showPlus)
        }
        return
    }
    val style = if (bold) MoneyText.caption.copy(fontWeight = FontWeight.Bold) else MoneyText.caption
    Text(
        moneyText(value, showPlus).removeSuffix("${Money.NBSP}₽"),
        style = style,
        color = color,
        textAlign = TextAlign.End,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.width(LedgerCell).clearAndSetSemantics { contentDescription = spoken },
    )
}

/** Чем кончились сверки с банком: денег меньше, чем по записям, — «не разобрано» (этап 25), больше — нашлись. */
private fun checksLabel(checks: Money): String = if (checks.isNegative) "Не разобрано" else "Нашлось при сверке"

/**
 * Итоги месяца столбиком (ТЗ дизайна 7): пришло, ушло, «не разобрано» и подушка (если были), двойная черта, итог —
 * столбик сходится; ниже — остаток на конец и самый низкий.
 */
@Composable
private fun MonthTotals(m: MonthSummary, budget: Budget) {
    val semantic = LocalSemanticColors.current
    val n = LocalNotebook.current
    Column {
        FigureLine("Пришло", m.income, semantic.good, showPlus = true)
        FigureLine("Ушло", -m.expense, n.text)
        if (m.checks != Money.ZERO) FigureLine(checksLabel(m.checks), m.checks, n.pencil, showPlus = true)
        if (m.cushion != Money.ZERO) FigureLine(if (m.cushion.isNegative) "В подушку" else "Из подушки", m.cushion, n.pencil, showPlus = true)
        TotalRow("Итог", Modifier.padding(top = 4.dp), double = true, labelStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)) {
            Amount(m.net, MoneyText.list.copy(fontWeight = FontWeight.Bold), color = if (m.net.isNegative) n.text else semantic.good, showPlus = true)
        }
        Spacer(Modifier.height(8.dp))
        m.endBalance.let { FigureLine("На конец месяца", it, it?.let { e -> balanceColor(budget, e) } ?: n.text) }
        m.minBalance.let { low ->
            FigureLine(
                if (low != null) "Самый низкий, ${Words.short(low.date)}" else "Самый низкий",
                low?.balance,
                low?.let { balanceColor(budget, it.balance) } ?: n.text,
            )
        }
    }
}

@Composable
private fun FigureLine(label: String, value: Money?, color: Color, showPlus: Boolean = false) {
    val amount: @Composable (Modifier) -> Unit = { m ->
        if (value != null) Amount(value, MoneyText.list, modifier = m, color = color, showPlus = showPlus)
        else Text("—", style = MoneyText.list, modifier = m)
    }
    if (largeFont()) {
        // Крупный шрифт: подпись строкой, сумма — под ней справа; «Корректировки» не рвутся по слогам.
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            amount(Modifier.align(Alignment.End))
        }
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        amount(Modifier)
    }
}

// ——— Месяц подробно ———

/**
 * Месяц подробно (ТЗ 5.5): итоги, столбики по разделам, план / факт / разница по статьям и подкатегориям,
 * корректировки — отдельной строкой. Касание статьи — её операции за месяц и её регулярные («К правилу»).
 */
@Composable
fun MonthReportContent(
    forecast: Forecast,
    month: YearMonth,
    wide: Boolean,
    onOpenRule: (Rule) -> Unit,
    /** Выгрузить отчёт месяца в CSV (ТЗ 9); null — кнопки нет. */
    onExport: ((MonthReport) -> Unit)? = null,
) {
    val budget = forecast.budget
    val report = remember(forecast, month) { forecast.monthReport(month) }
    val n = LocalNotebook.current
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }

    Text(
        when (report.state) {
            MonthState.PAST -> "Месяц прошёл: факт против всего плана."
            MonthState.CURRENT -> "Месяц идёт: факт сравнивается с планом по сегодня, ${Words.short(forecast.today)}."
            MonthState.FUTURE -> "Месяц впереди — пока только план."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = n.pencil,
    )
    MonthTotals(report.summary, budget)
    if (onExport != null) {
        PenButton(onClick = { onExport(report) }) { Text("Выгрузить в CSV для Excel") }
    }

    if (report.sections.isEmpty()) {
        Text("В этом месяце операций нет.", style = MaterialTheme.typography.bodyLarge)
    } else {
        SectionBars(report)
        report.sections.forEach { s -> SectionTable(budget, report, s) { opened = it } }
    }

    val checks = report.adjustments.filter { it.source == OperationSource.ADJUSTMENT }
    if (checks.isNotEmpty()) {
        Column {
            SectionTitle("Сверки с банком")
            if (report.summary.checks.isNegative) {
                Text(
                    "Минус — ушло сверх записей. На что, подскажет выписка.",
                    style = MaterialTheme.typography.bodySmall,
                    color = n.pencil,
                )
            }
            checks.forEach { op ->
                Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Words.dayMonth(op.date), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Amount(op.effect, MoneyText.list, showPlus = true, color = n.pencil)
                }
            }
        }
    }

    opened?.let { id ->
        if (budget.categories.none { it.id == id }) {
            opened = null
        } else {
            CategoryMonthSheet(forecast, report, id, onDismiss = { opened = null }, onOpenRule = { r -> opened = null; onOpenRule(r) })
        }
    }
}

/**
 * Столбики по разделам (ТЗ 5.5, ТЗ дизайна 7): план — штриховка карандашом в рамке, факт — полоса чернилами
 * (доход — зелёной ручкой) поверх. Факт больше плана — полоса выходит за рамку. Рисунок — украшение:
 * суммы сказаны словами над ним.
 */
@Composable
private fun SectionBars(report: MonthReport) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val max = report.sections.maxOf { maxOf(it.plan.kopecks, it.fact.kopecks) }.coerceAtLeast(1L)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("По разделам")
        Text("штриховка — план месяца, полоса — факт", style = MaterialTheme.typography.bodySmall, color = n.pencil)
        report.sections.forEach { s ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Название и «факт из плана» в строку; не влезают (крупный шрифт) — суммы строкой ниже.
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        s.section.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterVertically).padding(end = 12.dp),
                    )
                    Text(
                        "${moneyText(s.fact)} из ${moneyText(s.plan)}",
                        style = MoneyText.caption,
                        color = n.pencil,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                val fill = if (s.isIncome) semantic.good else n.ink
                val planShare = s.plan.kopecks.toFloat() / max
                val factShare = s.fact.kopecks.coerceAtLeast(0L).toFloat() / max
                Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                    val planW = size.width * planShare
                    if (planW > 0f) {
                        hatch(Rect(0f, 0f, planW, size.height), n.pencil.copy(alpha = 0.7f), spacing = 4.dp.toPx())
                        drawRect(n.pencil, Offset.Zero, Size(planW, size.height), style = Stroke(1.dp.toPx()))
                    }
                    val factW = size.width * factShare
                    if (factW > 0f) {
                        val h = size.height * 0.5f
                        drawRect(fill, Offset(0f, (size.height - h) / 2f), Size(factW, h))
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTable(budget: Budget, report: MonthReport, s: SectionPlanFact, onOpen: (Long) -> Unit) {
    // Раздел — заголовок Caveat, справа разница словами; статьи — строками на бумаге.
    Column {
        SectionTitle(s.section.name) {
            DifferenceText(report, s.isIncome, s.planToDate, s.difference, MoneyText.caption.copy(fontWeight = FontWeight.Medium))
        }
        // Этап 15а: без шума — только заметные отклонения (от 500 ₽ и 5 %), остальное — «ещё N статей как в плане»
        // по касанию. Будущий месяц — только план: показываем всё.
        var all by rememberSaveable(s.section.id) { mutableStateOf(false) }
        val future = report.state == MonthState.FUTURE
        val (shown, calm) = s.lines.partition { line -> future || all || line.notable || line.subs.any { it.notable } }
        shown.forEach { line ->
            LineRow(budget, report, s.isIncome, line, sub = false) { onOpen(line.categoryId) }
            line.subs.forEach { sub -> LineRow(budget, report, s.isIncome, sub, sub = true) { onOpen(sub.categoryId) } }
        }
        if (calm.isNotEmpty()) {
            MoreLink("ещё ${calm.size} ${Words.plural(calm.size, "статья", "статьи", "статей")} как в плане", onClick = { all = true })
        }
    }
}

/** Строка статьи: факт крупно, ниже — план и разница словами («перерасход 4 000 ₽», «экономия 620 ₽»). */
@Composable
private fun LineRow(budget: Budget, report: MonthReport, income: Boolean, line: PlanFactLine, sub: Boolean, onClick: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    // Шрифт от 150 %: факт и разница — под названием, иначе название рвётся посреди слова (ТЗ дизайна 9).
    val large = largeFont()
    val figures: @Composable (Modifier) -> Unit = { m ->
        Column(m, horizontalAlignment = Alignment.End) {
            val shown = if (report.state == MonthState.FUTURE) line.plan else line.fact
            Amount(
                if (income) shown else -shown,
                if (sub) MoneyText.caption else MoneyText.list,
                color = if (income) semantic.good else n.text,
                showPlus = income,
            )
            DifferenceText(report, income, line.planToDate, line.difference, MoneyText.caption)
        }
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = if (sub) 48.dp else 56.dp)
            .padding(start = if (sub) 42.dp else 0.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!sub) CategoryBadge(budget, line.categoryId, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(
                budget.category(line.categoryId).name,
                style = if (sub) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                maxLines = titleLines(),
                overflow = TextOverflow.Ellipsis,
            )
            val plan = when (report.state) {
                MonthState.PAST -> "план ${moneyText(line.plan)}"
                MonthState.CURRENT -> "план к сегодня ${moneyText(line.planToDate)} из ${moneyText(line.plan)}"
                MonthState.FUTURE -> "план ${moneyText(line.plan)}"
            }
            Text(plan, style = MaterialTheme.typography.bodySmall, color = n.pencil, maxLines = if (large) 3 else 2)
            if (line.unchecked != Money.ZERO) {
                Text("не отмечено ${moneyText(line.unchecked)}", style = MaterialTheme.typography.bodySmall, color = semantic.warning)
            }
            if (large) figures(Modifier.align(Alignment.End))
        }
        if (!large) figures(Modifier)
    }
}

/** Разница словами; у будущего месяца и без плана к дате — ничего. */
@Composable
private fun DifferenceText(report: MonthReport, income: Boolean, planToDate: Money, difference: Money, style: androidx.compose.ui.text.TextStyle) {
    if (report.state == MonthState.FUTURE) return
    val semantic = LocalSemanticColors.current
    val abs = if (difference.isNegative) -difference else difference
    val (words, color) = when {
        difference == Money.ZERO -> (if (planToDate == Money.ZERO) "" else "как в плане") to LocalNotebook.current.pencil
        income && !difference.isNegative -> "больше на" to semantic.good
        income -> "меньше на" to semantic.warning
        !difference.isNegative -> "перерасход" to semantic.warning
        else -> "экономия" to semantic.good
    }
    if (words.isEmpty()) return
    // Слова — обычным шрифтом, сумма — моноширинным [style].
    val amount = if (difference == Money.ZERO) null else moneyText(abs)
    val text = buildAnnotatedString {
        append(words)
        if (amount != null) {
            append(" ")
            withStyle(style.toSpanStyle().copy(color = Color.Unspecified)) { append(amount) }
        }
    }
    Text(text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = style.fontWeight), color = color)
}

/** Статья за месяц: её операции (касание — в ленту не нужно, всё видно здесь) и регулярные с «К правилу». */
@Composable
private fun CategoryMonthSheet(forecast: Forecast, report: MonthReport, categoryId: Long, onDismiss: () -> Unit, onOpenRule: (Rule) -> Unit) {
    val budget = forecast.budget
    val month = report.summary.month
    val ids = setOf(categoryId) + budget.categories.filter { it.parentId == categoryId }.map { it.id }
    val ops: List<Operation> = forecast.operations.filter { op ->
        op.categoryId in ids && (op.date in month || op.plannedDate?.let { it in month } == true)
    }
    val rules = budget.rules.filter { it.categoryId in ids && !it.isFinished(month.firstDay) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        CategoryMonthContent(forecast, month, categoryId, ops, rules, onOpenRule)
    }
}

/** Статья за месяц на листе с полями: регулярные с «К правилу», операции — даты на полях, как в «Не отмечено». */
@Composable
fun CategoryMonthContent(
    forecast: Forecast,
    month: YearMonth,
    categoryId: Long,
    ops: List<Operation>,
    rules: List<Rule>,
    onOpenRule: (Rule) -> Unit,
) {
    val budget = forecast.budget
    val n = LocalNotebook.current
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().paper(rememberPaper(scroll)).verticalScroll(scroll).padding(bottom = 24.dp)) {
        Column(Modifier.sheetText().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CategoryBadge(budget, categoryId, size = 40.dp)
                Column {
                    Text(budget.category(categoryId).name, style = MaterialTheme.typography.titleLarge, color = n.text, modifier = Modifier.semantics { heading() })
                    Text(Words.month(month), style = MaterialTheme.typography.bodySmall, color = n.pencil)
                }
            }
            if (rules.isNotEmpty()) {
                Text("Регулярные", style = MaterialTheme.typography.labelLarge, color = n.pencil, modifier = Modifier.padding(top = 8.dp))
                rules.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.title.ifBlank { budget.category(r.categoryId).name }, style = MaterialTheme.typography.bodyLarge)
                            Text("${moneyText(r.amount)} · ${Words.schedule(r)}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                        }
                        PenButton(onClick = { onOpenRule(r) }) { Text("К правилу") }
                    }
                }
            }
            Text("Операции за месяц", style = MaterialTheme.typography.labelLarge, color = n.pencil, modifier = Modifier.padding(top = 8.dp))
            if (ops.isEmpty()) Text("Нет", style = MaterialTheme.typography.bodyLarge)
        }
        ops.forEach { op ->
            MarginRow(note = marginDate(op.date), spoken = Words.dayMonth(op.date)) {
                OperationRow(op, budget, dense = true)
            }
        }
    }
}
