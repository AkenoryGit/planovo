@file:OptIn(ExperimentalMaterial3Api::class)

package com.akenory.planovo.ui.home

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Menu
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.BottomInfo
import com.akenory.planovo.core.calc.ExtraSpending
import com.akenory.planovo.core.calc.Goals
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Home
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.PaymentDay
import com.akenory.planovo.core.calc.UpcomingLine
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.io.Release
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.LetterBadge
import com.akenory.planovo.ui.components.categoryColor
import com.akenory.planovo.ui.components.initialOf
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.components.PlanovoIcons
import com.akenory.planovo.ui.components.balanceColor
import com.akenory.planovo.ui.components.labelOf
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.zoneColor
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.ScreenTitle
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.InkIconButton
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.akenory.planovo.ui.components.marginDate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import com.akenory.planovo.ui.components.Spread
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.handUnderline
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import kotlinx.datetime.daysUntil
import com.akenory.planovo.ui.components.dayTitle
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.MarkerProgress
import com.akenory.planovo.ui.more.goalLine
import com.akenory.planovo.ui.more.goalLineSpoken
import com.akenory.planovo.ui.more.goalProgress
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role

/**
 * Главная (ТЗ 5.1, этап 15а). Простой вид (по умолчанию): «На картах» и лучше ли, чем месяц назад, сумма на день,
 * трудный день с действием, итоги месяца 1–3 числа, цель, разбор недели; ниже — сегодня по плану и ближайшие 7 дней.
 * Подробный вид ([detailed], настройка): прежняя главная — самый низкий остаток, «можно сверх плана», график.
 * На развёрнутом Fold — разворот: слева деньги, справа дни.
 */
@Composable
fun HomeScreen(
    budget: Budget,
    home: Home,
    wide: Boolean,
    hideAmounts: Boolean,
    onToggleHide: () -> Unit,
    onOpenDate: (LocalDate) -> Unit,
    onAdjust: () -> Unit,
    onOpenOp: (Operation) -> Unit = {},
    onMarkOp: (Operation) -> Unit = {},
    forecast: Forecast? = null,
    chartRange: ChartRange = ChartRange.M6,
    onChartRange: (ChartRange) -> Unit = {},
    /** «Цели» (0.12): строка под листочками; null или ничего не вписано — строки нет. */
    goals: Goals? = null,
    onOpenGoals: () -> Unit = {},
    /** «Есть новая версия» (этап 14.3, Android); null — карточки нет. */
    update: Release? = null,
    onDownloadUpdate: () -> Unit = {},
    onUpdateLater: () -> Unit = {},
    /** «Подробный вид» (настройка): прежняя главная с графиком и всеми цифрами. */
    detailed: Boolean = false,
    /** «Разбор» (этап 25): всё, что ждёт ответа. */
    onOpenWeek: () -> Unit = {},
    /** Итоги месяца → экран итогов (доска «Итоги месяца»); null — карточки нет (уже посмотрели). */
    onOpenResults: (() -> Unit)? = {},
    /** Своё имя в семье — «Привет, Паша!»; null — просто «Привет!». */
    greetingName: String? = null,
    /** «N трат из банка ждут вас» — разбор выписки не внесён (этап 16); 0 — листочка нет. */
    bankWaiting: Int = 0,
    onOpenImport: () -> Unit = {},
    /** «Путь» (этап 15б): карточка ранга сверху простой главной; null — карточки нет. */
    path: com.akenory.planovo.core.calc.PathView? = null,
    onOpenPath: () -> Unit = {},
    onOpenRanks: () -> Unit = {},
    /** Личный разбор (этап 23): главная «утечка» — строкой под ближайшей задачей; касание — «Советы». */
    leak: com.akenory.planovo.core.calc.Advice.Leak? = null,
    onOpenAdvice: () -> Unit = {},
    /** «Друзья» (этап 21); null — кнопки нет (без семьи на сервере). */
    onOpenFriends: (() -> Unit)? = null,
    /** Меню ☰ «Ещё» в заголовке (вкладки снизу — Главная · Лента · План · Путь); null — кнопки нет. */
    onOpenMore: (() -> Unit)? = null,
) {
    // Левая страница (или верх листа): деньги, листочки, неделя, график.
    val main: @Composable () -> Unit = {
        Header(
            home.today,
            if (detailed) "Сегодня" else "Привет" + (greetingName?.let { ", $it" } ?: "") + "!",
            hideAmounts,
            onToggleHide,
            onOpenMore,
        )
        Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            update?.let { UpdateNote(it, onDownloadUpdate, onUpdateLater) }
            if (detailed) {
                FreeMoney(budget, home, onAdjust)
                Stickies(budget, home, onOpenDate)
                goals?.let { GoalNote(it, onOpenGoals) }
                WaitingNote(home, onAdjust, onOpenWeek)
                if (bankWaiting > 0) BankNote(bankWaiting, onOpenImport)
                forecast?.let { BalanceChartCard(it, chartRange, onChartRange, onOpenDate, Modifier.fillMaxWidth(), height = if (wide) 268.dp else 228.dp) }
            } else {
                // «Графит»: одна главная сумма, под ней — короткие плитки; пояснения — по касанию, на своих экранах.
                // Сверху — свой ранг и путь (04.12, Дмитрий): кто я, куда иду и сколько шагов до следующего.
                path?.let { com.akenory.planovo.ui.path.RankCard(it, onOpenPath, onOpenRanks) }
                // После перерыва первым делом — «Начать с сегодня»: пока не сверились, суммы ниже неверны.
                if (home.pause != null) WaitingNote(home, onAdjust, onOpenWeek)
                MoneyCard(budget, home, onAdjust, onOpenDate, onOpenOp, today = if (wide) null else { { TodayBlock(budget, home, onOpenOp, onMarkOp, onOpenDate) } })
                path?.task?.let { NextTaskTile(it, onOpenPath) }
                leak?.let { LeakNote(it, onOpenAdvice) }
                if (path == null) goals?.let { GoalNote(it, onOpenGoals) }
                val results = home.results
                if (results != null && onOpenResults != null) ResultsNote(results, onOpenResults)
                if (bankWaiting > 0) BankNote(bankWaiting, onOpenImport)
                if (home.pause == null) WaitingNote(home, onAdjust, onOpenWeek)
            }
        }
    }
    // Правая страница (или низ листа): сегодня по плану, ближайшие 7 дней.
    val days: @Composable () -> Unit = {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(top = if (wide) 16.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // В простом виде на узком экране «Сегодня» — наверху, под суммой на день.
            if (detailed || wide) TodayBlock(budget, home, onOpenOp, onMarkOp, onOpenDate)
            // Подробный вид — ещё крупные операции на неделю; в простом они в ленте.
            if (detailed) UpcomingBlock(budget, home, onOpenDate)
        }
        Spacer(Modifier.height(96.dp)) // под кнопкой «+»
    }
    if (wide) {
        // Развёрнутый Fold — разворот тетради (ТЗ дизайна 8).
        Spread(
            left = { PaperColumn { main(); Spacer(Modifier.height(24.dp)) } },
            right = { PaperColumn { days() } },
        )
    } else {
        PaperColumn {
            main()
            days()
        }
    }
}

/** Шапка: дата мелко, «Привет, Паша!» крупно; справа — «глаз» и меню «Ещё» в серых кругах. */
@Composable
private fun Header(today: LocalDate, title: String, hideAmounts: Boolean, onToggleHide: () -> Unit, onOpenMore: (() -> Unit)?) {
    val n = LocalNotebook.current
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "${Words.weekday(today.dayOfWeek)}, ${Words.dayMonth(today)}".replaceFirstChar { it.uppercaseChar() },
                style = MaterialTheme.typography.bodyMedium,
                color = n.pencil,
            )
            Text(title, style = HandText.screen.hand(), color = n.text, modifier = Modifier.semantics { heading() })
        }
        InkIconButton(
            if (hideAmounts) PlanovoIcons.VisibilityOff else PlanovoIcons.Visibility,
            contentDescription = if (hideAmounts) "Показать суммы" else "Скрыть суммы",
            onClick = onToggleHide,
        )
        if (onOpenMore != null) {
            InkIconButton(
                androidx.compose.material.icons.Icons.Filled.Menu,
                contentDescription = "Ещё: настройки, отчёты, семья",
                onClick = onOpenMore,
            )
        }
    }
}

@Composable
private fun Caption(text: String, color: Color = LocalNotebook.current.pencil) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

/** «На картах» (подробный вид): сумма 38 sp в цвете зоны с волной под ней (макет C); касание — сверка с банком. */
@Composable
private fun FreeMoney(budget: Budget, home: Home, onAdjust: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "сверить с банком", onClick = onAdjust)) {
        Text("На картах", style = MaterialTheme.typography.bodySmall, color = LocalNotebook.current.pencil)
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
            zoneHint(zone)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = color) }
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

private fun zoneHint(zone: Zone): String? = when (zone) {
    Zone.OK -> null
    Zone.BELOW_MINIMUM -> "в долг по кредиткам"
    Zone.BELOW_LIMIT -> "ниже лимитов кредиток"
}

/** «Самый низкий» и «Можно сверх плана» — два листочка с наклоном; при крупном шрифте — друг под другом и ровно. */
@Composable
private fun Stickies(budget: Budget, home: Home, onOpenDate: (LocalDate) -> Unit) {
    val bottom = home.bottom
    val extra = home.extra
    if (bottom == null && extra == null) return
    if (largeFont()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            bottom?.let { BottomSticky(budget, it, home.today, Modifier.fillMaxWidth(), onOpenDate) }
            extra?.let { ExtraSticky(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            bottom?.let { BottomSticky(budget, it, home.today, Modifier.weight(1f).fillMaxHeight(), onOpenDate) }
            extra?.let { ExtraSticky(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/** Листочек «Самый низкий» (было «Дно»): рамка по смыслу — красная ниже лимитов, оранжевая ниже минимума; касание — день. */
@Composable
private fun BottomSticky(budget: Budget, bottom: BottomInfo, today: LocalDate, modifier: Modifier, onOpenDate: (LocalDate) -> Unit) {
    val zone = budget.zoneOf(bottom.point.balance)
    val pen = if (zone == Zone.OK) LocalNotebook.current.ink else zoneColor(zone)
    Sticky(modifier.clickable(onClickLabel = "открыть день в ленте") { onOpenDate(bottom.point.date) }, tilt = -1f, border = pen) {
        Text("Самый низкий", style = HandText.note.hand(), color = pen)
        Amount(bottom.point.balance, MoneyText.big, color = balanceColor(budget, bottom.point.balance), animate = true)
        Caption("${Words.dayMonth(bottom.point.date, withYear = bottom.point.date.year != today.year)} · ${Words.inDays(bottom.daysUntil)}")
        bottom.belowLimitBy?.let { Caption("ниже лимитов на ${moneyText(it)}", LocalSemanticColors.current.critical) }
    }
}

/** Листочек «Можно сверх плана». */
@Composable
private fun ExtraSticky(extra: ExtraSpending, modifier: Modifier) {
    val ink = LocalNotebook.current.ink
    Sticky(modifier, tilt = 1f, border = ink) {
        Text("Можно сверх плана", style = HandText.note.hand(), color = ink)
        if (extra.allowed) {
            Amount(extra.amount, MoneyText.big, color = LocalSemanticColors.current.good, animate = true)
            Caption("и остаток нигде не опустится ниже минимума")
        } else {
            Text("Сверх плана тратить нельзя", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Caption("самый низкий остаток — ниже минимума")
        }
    }
}

/**
 * Строка цели (0.12): «Уровень 2 — апрель 2028 · осталось 1,43 млн» и полоса пройденного; касание — «Цели».
 * Суммы коротко; при «глазе» — точки. TalkBack читает строку целиком, суммы словами.
 */
@Composable
private fun GoalNote(goals: Goals, onOpen: () -> Unit) {
    val hide = LocalHideAmounts.current
    val line = goalLine(goals) { if (hide) "•••" else it.formatBrief() } ?: return
    val spoken = if (hide) goalLine(goals) { "сумма скрыта" } else goalLineSpoken(goals)
    val n = LocalNotebook.current
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "открыть цели", onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = "Цели. $spoken"
                role = Role.Button
            }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Цель", style = HandText.note.hand(), color = n.text, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = n.ink, modifier = Modifier.size(20.dp))
        }
        Text(line, style = MaterialTheme.typography.bodyLarge)
        goalProgress(goals)?.let { MarkerProgress(it, LocalSemanticColors.current.good, "") }
    }
}

/**
 * «Сегодня»: плитка — сколько записей и сколько ждёт отметки, ниже — сами операции с кружком «прошло»; под ними —
 * ближайшие платежи одной строкой (этап 25): «Завтра: ипотека, квартплата и ещё 12 на 86 044 ₽».
 */
@Composable
private fun TodayBlock(
    budget: Budget,
    home: Home,
    onOpenOp: (Operation) -> Unit,
    onMarkOp: (Operation) -> Unit,
    onOpenDate: (LocalDate) -> Unit,
) {
    val n = LocalNotebook.current
    val ops = home.todayOperations
    Sticky(Modifier.fillMaxWidth()) {
        val waiting = ops.count { it.needsCheck }
        Text(
            if (ops.isEmpty()) "Сегодня" else "Сегодня · ${Words.plural(ops.size, "запись", "записи", "записей").let { "${ops.size} $it" }}",
            style = MaterialTheme.typography.titleMedium,
            color = n.text,
            modifier = Modifier.semantics { heading() },
        )
        if (ops.isEmpty()) {
            Caption("операций нет")
        } else {
            if (waiting > 0) Caption("$waiting ${Words.plural(waiting, "ждёт", "ждут", "ждут")} отметки", LocalSemanticColors.current.warning)
            ops.forEach { op -> OperationRow(op, budget, dense = true, onClick = { onOpenOp(op) }, onMark = { onMarkOp(op) }) }
        }
        home.next?.let { NextPayments(budget, it, home.today, onOpenDate) }
    }
}

/** Ближайший день с платежами: когда, за что и сколько всего; касание — этот день в ленте. */
@Composable
private fun NextPayments(budget: Budget, next: PaymentDay, today: LocalDate, onOpenDate: (LocalDate) -> Unit) {
    val n = LocalNotebook.current
    val hide = LocalHideAmounts.current
    Row(
        Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(n.highlight)
            .clickable(role = Role.Button, onClickLabel = "открыть день в ленте") { onOpenDate(next.date) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(Words.relativeDay(next.date, today).replaceFirstChar { it.uppercaseChar() })
                }
                append(": " + next.text(budget) { if (hide) "•••" else it.format() })
            },
            style = MaterialTheme.typography.bodyMedium,
            color = n.text,
            modifier = Modifier.weight(1f),
        )
        Icon(PlanovoIcons.Chevron, contentDescription = null, tint = n.pencil, modifier = Modifier.size(20.dp))
    }
}

/** «Ближайшие 7 дней»: крупные операции; слева — день мелко, справа — сумма; касание — день в ленте. */
@Composable
private fun UpcomingBlock(budget: Budget, home: Home, onOpenDate: (LocalDate) -> Unit) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth()) {
        Text("Ближайшие 7 дней", style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
        Caption("крупные операции, от ${budget.settings.largeOperation.format()}")
        if (home.upcoming.isEmpty()) {
            Caption("крупных операций нет")
        }
        home.upcoming.groupBy { it.date }.forEach { (date, lines) ->
            Text(
                dayTitle(date, home.today),
                style = MaterialTheme.typography.labelMedium,
                color = n.pencil,
                modifier = Modifier.padding(top = 10.dp),
            )
            lines.forEach { UpcomingRow(budget, it, onClick = { onOpenDate(date) }) }
        }
    }
}

/** Строка ближайших: название и подпись карандашом в одну строку (при крупном шрифте — в две), сумма справа. */
@Composable
private fun UpcomingRow(budget: Budget, line: UpcomingLine, onClick: () -> Unit) {
    val section = budget.section(line.sectionId)
    val single = line.single
    val title: String
    val subtitle: String?
    if (single != null) {
        val label = budget.labelOf(single)
        title = label.title
        subtitle = label.subtitle
    } else {
        title = section.name
        subtitle = if (section.kind == SectionKind.INCOME) Words.incomes(line.operations.size) else Words.payments(line.operations.size)
    }
    val pencil = LocalNotebook.current.pencil
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            buildAnnotatedString {
                append(title)
                subtitle?.let { withStyle(SpanStyle(color = pencil, fontSize = 13.sp)) { append(" · $it") } }
            },
            style = MaterialTheme.typography.bodyLarge,
            maxLines = titleLines(),
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val income = section.kind == SectionKind.INCOME
        Amount(
            line.effect,
            MoneyText.list,
            color = if (income) LocalSemanticColors.current.good else LocalNotebook.current.text,
            showPlus = income,
        )
    }
}

