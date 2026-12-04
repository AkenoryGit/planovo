@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.akenory.planovo.ui.components.BackHandler
import com.akenory.planovo.core.calc.MonthSummary
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.isRule
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.toggleDone
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.AppState
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.OperationRow
import com.akenory.planovo.ui.components.balanceColor
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.edit.find
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.Sheet
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.paperPatch
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.rememberStillPaper
import com.akenory.planovo.ui.components.LocalPaper
import com.akenory.planovo.ui.components.sheetText
import androidx.compose.runtime.CompositionLocalProvider
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.FloatingNote
import com.akenory.planovo.ui.components.Spread
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.InkIconButton
import com.akenory.planovo.ui.components.HandWave
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.TotalRow
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.currentCompositeKeyHash
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.akenory.planovo.core.calc.DayBalance
import com.akenory.planovo.core.Money
import com.akenory.planovo.ui.components.spokenMoney
import com.akenory.planovo.ui.components.selectedWords

/**
 * Лента (ТЗ 5.2): дни сверху вниз с остатком на конец дня, закреплённый заголовок месяца,
 * «К сегодня» и переход к дате; переключатель «Лента / Месяц».
 * На развёрнутом Fold — две панели: слева лента или сетка месяца, справа карточка дня.
 */
@Composable
fun FeedScreen(
    state: AppState.Ready,
    nav: FeedNav,
    wide: Boolean,
    monthView: Boolean,
    onMonthView: (Boolean) -> Unit,
    editor: Editor,
) {
    val feed = state.feed
    val forecast = state.forecast
    val budget = forecast.budget
    val today = state.today
    var picking by rememberSaveable { mutableStateOf(false) }
    var movingSelection by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = searching) { searching = false }

    val actions = remember(editor, nav) {
        OpActions(
            open = { editor.openCard(it) },
            toggleDone = { op ->
                editor.apply(if (op.status == OpStatus.FACT) "Вернули в план" else "Прошло", op.date) { toggleDone(op) }
            },
            move = { op ->
                nav.moveTarget = null
                nav.moving = OpRef.of(op)
            },
            select = { op -> nav.toggleSelection(OpRef.of(op)) },
        )
    }

    // Переходы: с главной, «К сегодня», выбор даты. В виде «Месяц» — страница месяца.
    LaunchedEffect(nav.jumpToken, monthView) {
        val target = nav.jumpTarget ?: return@LaunchedEffect
        if (monthView) {
            nav.pager.scrollToPage(feed.monthIndex(target))
        } else {
            nav.list.scrollToDay(feed.indexOf(target)) { nav.headerPx }
        }
        nav.jumpTarget = null
    }

    BackHandler(enabled = nav.selection.isNotEmpty()) { nav.selection.clear() }

    // Лента или сетка месяца со своей шапкой; на развёрнутом Fold справа — карточка дня (разворот тетради).
    val list: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().paper(rememberStillPaper())) {
            if (searching) {
                FeedSearch(forecast, onOpen = actions.open, onClose = { searching = false })
                return@Column
            }
            if (nav.selection.isNotEmpty()) {
                SelectionBar(
                    count = nav.selection.size,
                    onClose = { nav.selection.clear() },
                    onMove = { movingSelection = true },
                    onDelete = {
                        val ops = forecast.resolve(nav.selection.toList())
                        nav.selection.clear()
                        // Разовые удаляются, у регулярных — только этот раз (пропуск): прочие разы не трогаем.
                        editor.apply("Удалено: ${ops.size}", ops.minOfOrNull { it.date }) {
                            editAll(ops) { if (it.isRule) setStatus(it, OpStatus.SKIPPED) else delete(it) }
                        }
                    },
                )
            } else {
                FeedHeader(monthView, onMonthView, onPickDate = { picking = true }, onSearch = { searching = true })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            if (monthView) MonthView(feed, budget, today, nav, showDetails = !wide, actions = actions)
            else FeedList(feed, budget, today, nav, wide = wide, actions = actions)
        }
    }
    if (wide) {
        Spread(
            left = list,
            right = { DayPanel(feed.day(feed.clamp(nav.selected)), budget, today, Modifier.fillMaxSize(), actions) },
        )
    } else {
        list()
    }

    nav.moving?.let { ref ->
        val op = forecast.find(ref)
        if (op == null) {
            nav.moving = null
        } else {
            MoveDialogs(
                op = op,
                forecast = forecast,
                editor = editor,
                target = nav.moveTarget,
                onTarget = { nav.moveTarget = it },
                onFinish = {
                    nav.moving = null
                    nav.moveTarget = null
                },
            )
        }
    }

    if (movingSelection) {
        val ops = forecast.resolve(nav.selection.toList())
        PickDateDialog(
            initial = ops.minOfOrNull { it.date } ?: today,
            first = minOf(forecast.startDate, ops.minOfOrNull { it.date } ?: today),
            last = forecast.horizonEnd,
            confirmText = "Перенести",
            onPick = { date ->
                movingSelection = false
                nav.selection.clear()
                editor.apply("Перенесено на ${Words.short(date)}: ${ops.size}", minOf(date, ops.minOfOrNull { it.date } ?: date)) {
                    editAll(ops) { move(it, date) }
                }
            },
            onDismiss = { movingSelection = false },
        )
    }

    if (picking) {
        PickDateDialog(
            initial = feed.clamp(nav.selected),
            first = feed.first,
            last = feed.last,
            confirmText = "Перейти",
            onPick = {
                picking = false
                nav.jumpTo(it)
            },
            onDismiss = { picking = false },
        )
    }
}

/** Режим выбора нескольких (долгое нажатие): листочек с действиями — перенести или удалить вместе. */
@Composable
private fun SelectionBar(count: Int, onClose: () -> Unit, onMove: () -> Unit, onDelete: () -> Unit) {
    Sticky(
        Modifier.fillMaxWidth().padding(start = Sheet.End, end = Sheet.End, top = 8.dp, bottom = 8.dp),
        fill = LocalNotebook.current.highlight,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Снять выбор", tint = LocalNotebook.current.ink) }
            Text(
                "Выбрано: $count",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f),
            )
            PenButton(onClick = onMove) { Text("Перенести") }
            PenButton(onClick = onDelete, colors = InkButtons.danger()) { Text("Удалить") }
        }
    }
}

/**
 * Шапка ленты («Графит»): «Лента / Месяц» — переключатель-«таблетка», справа — поиск и переход к дате.
 */
@Composable
private fun FeedHeader(monthView: Boolean, onMonthView: (Boolean) -> Unit, onPickDate: () -> Unit, onSearch: () -> Unit) {
    val n = LocalNotebook.current
    Box(Modifier.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).padding(end = 8.dp).clip(RoundedCornerShape(percent = 50)).background(n.sheet).padding(4.dp).selectableGroup(),
            ) {
                HeaderWord("Лента", !monthView, Modifier.weight(1f)) { onMonthView(false) }
                HeaderWord("Месяц", monthView, Modifier.weight(1f)) { onMonthView(true) }
            }
            InkIconButton(Icons.Filled.Search, contentDescription = "Поиск по ленте", onClick = onSearch)
            InkIconButton(Icons.Filled.DateRange, contentDescription = "Перейти к дате", onClick = onPickDate)
        }
    }
}

@Composable
private fun HeaderWord(word: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val n = LocalNotebook.current
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(if (selected) n.highlight else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .selectedWords(selected),
        contentAlignment = Alignment.Center,
    ) {
        Text(word, style = MaterialTheme.typography.labelLarge, color = if (selected) n.text else n.pencil)
    }
}

@Composable
private fun FeedList(feed: Feed, budget: Budget, today: LocalDate, nav: FeedNav, wide: Boolean, actions: OpActions) {
    val todayIndex = feed.indexOf(today)
    val awayFromToday by remember(todayIndex) {
        derivedStateOf {
            val visible = nav.list.layoutInfo.visibleItemsInfo
            visible.isNotEmpty() && visible.none { it.index == todayIndex }
        }
    }
    val paper = rememberPaper(nav.list)
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalPaper provides paper) {
            LazyColumn(state = nav.list, modifier = Modifier.fillMaxSize().paper(paper), contentPadding = PaddingValues(bottom = 96.dp)) {
                feed.entries.forEach { entry ->
                    when (entry) {
                        is FeedEntry.Month -> stickyHeader(key = entry.key, contentType = "month") {
                            MonthHeader(entry.summary, budget, Modifier.onSizeChanged { nav.headerPx = it.height })
                        }
                        is FeedEntry.Day -> item(key = entry.key, contentType = "day") {
                            val day = entry.day
                            FeedDayRow(
                                day = day,
                                budget = budget,
                                today = today,
                                expanded = day.date in nav.expanded,
                                selected = wide && day.date == nav.selected,
                                onClick = {
                                    if (wide) nav.selected = day.date
                                    else if (day.collapsed.isCollapsed) nav.toggle(day.date)
                                },
                                onToggle = { nav.toggle(day.date) },
                                actions = actions,
                                nav = nav,
                            )
                        }
                    }
                }
            }
        }
        if (awayFromToday) {
            FloatingNote("К сегодня", onClick = { nav.jumpTo(today) }, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp))
        }
    }
}

/** Закреплённый заголовок месяца: месяц крупно и три суммы — пришло, ушло, остаток на конец. */
@Composable
private fun MonthHeader(summary: MonthSummary, budget: Budget, modifier: Modifier = Modifier) {
    // Шапка закреплена над списком: она непрозрачная, но на ней та же клетка, что под строками.
    Column(modifier.fillMaxWidth().paperPatch()) {
        Column(Modifier.padding(start = Sheet.TextStart, end = Sheet.End, top = 6.dp, bottom = 8.dp)) {
            Text(
                Words.month(summary.month),
                style = HandText.month.hand(),
                color = LocalNotebook.current.text,
                modifier = Modifier.semantics { heading() },
            )
            MonthFigures(summary, budget)
        }
    }
}

@Composable
fun MonthFigures(summary: MonthSummary, budget: Budget) {
    val income = figureColor(summary.income, LocalSemanticColors.current.good)
    val expense = figureColor(summary.expense, LocalNotebook.current.text)
    val end = summary.endBalance
    val endColor = end?.let { balanceColor(budget, it) } ?: LocalNotebook.current.text
    if (largeFont()) {
        // Шрифт от 150 %: три столбца не влезают (подписи рвутся, суммы мельчают) — строками.
        Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            FigureLine("пришло", summary.income, income, showPlus = true)
            FigureLine("ушло", -summary.expense, expense)
            FigureLine("на конец", end, endColor)
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Figure("пришло", summary.income, income, Modifier.weight(1f), showPlus = true)
        Figure("ушло", -summary.expense, expense, Modifier.weight(1f))
        Figure("на конец", end, endColor, Modifier.weight(1f))
    }
}

/** Итог месяца строкой: подпись карандашом слева, сумма справа. */
@Composable
private fun FigureLine(label: String, value: com.akenory.planovo.core.Money?, color: Color, showPlus: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = LocalNotebook.current.pencil, modifier = Modifier.weight(1f))
        val style = MoneyText.caption.copy(fontWeight = FontWeight.Bold)
        if (value != null) Amount(value, style, color = color, showPlus = showPlus) else Text("—", style = style, color = color)
    }
}

/** Цвет суммы-итога: ноль — карандашом, остальное — как задано. */
@Composable
private fun figureColor(value: com.akenory.planovo.core.Money, color: Color): Color =
    if (value == com.akenory.planovo.core.Money.ZERO) LocalNotebook.current.pencil else color

/** Подпись карандашом и сумма моноширинным; сумма не обрезается — при крупном шрифте уменьшается до ширины колонки. */
@Composable
private fun Figure(label: String, value: com.akenory.planovo.core.Money?, color: Color, modifier: Modifier, showPlus: Boolean = false) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = LocalNotebook.current.pencil, maxLines = 2)
        val style = MoneyText.caption.copy(fontWeight = FontWeight.Bold)
        if (value != null) Amount(value, style, color = color, showPlus = showPlus) else Text("—", style = style, color = color)
    }
}

/** Число дня слева — крупно, на высоте строки дня. */
@Composable
private fun DayNumber(date: LocalDate) {
    Text(
        date.dayOfMonth.toString(),
        style = HandText.dayNumber.hand(1.2f),
        color = LocalNotebook.current.text,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.clearAndSetSemantics {}.padding(top = 4.dp),
    )
}

/**
 * Строка заголовка дня: день недели Caveat чернилами и метка «сегодня»; при шрифте от 150 % число уходит
 * с полей сюда. TalkBack читает целиком: «четверг, 8 октября 2026, сегодня».
 */
@Composable
private fun DayHeader(date: LocalDate, today: LocalDate, totals: DayBalance) {
    val large = largeFont()
    val isToday = date == today
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    // Итог дня рядом с днём недели (замечание Дмитрия к 0.8.2): пришло − ушло, без корректировок.
    // Минус — красным, плюс — зелёным со знаком «+», ноль — карандашом; дня без операций — нет.
    val net = totals.income - totals.expense
    val hasFlows = totals.income != Money.ZERO || totals.expense != Money.ZERO
    val netColor = when {
        net.isNegative -> semantic.critical
        net == Money.ZERO -> n.pencil
        else -> semantic.good
    }
    val spoken = Words.fullDate(date) + (if (isToday) ", сегодня" else "") +
        (if (hasFlows) ", за день ${spokenMoney(net, showPlus = true)}" else "")
    FlowRow(
        Modifier.heightIn(min = 40.dp).clearAndSetSemantics { contentDescription = spoken; heading() },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            (if (large) "${date.dayOfMonth} · " else "") + Words.weekday(date.dayOfWeek),
            style = HandText.note.hand(),
            color = n.text,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        if (isToday) Box(Modifier.align(Alignment.CenterVertically)) { TodayPill() }
        if (hasFlows) {
            Amount(
                net,
                MoneyText.list.copy(fontWeight = FontWeight.Bold),
                color = netColor,
                showPlus = true,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
    }
}

/** Метка «сегодня» — салатовая «таблетка». */
@Composable
private fun TodayPill() {
    val n = LocalNotebook.current
    Text(
        "сегодня",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = n.onAccent,
        modifier = Modifier.background(n.accent, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Остаток на конец дня — под чертой, сумма в цвете зоны (макет C). */
@Composable
private fun DayTotal(day: FeedDay, budget: Budget) {
    TotalRow(
        "остаток на конец дня",
        labelStyle = MaterialTheme.typography.bodySmall,
        labelColor = LocalNotebook.current.pencil,
    ) {
        Amount(day.totals.balance, MoneyText.list.copy(fontWeight = FontWeight.Bold), color = balanceColor(budget, day.totals.balance))
    }
}

/**
 * День в ленте — плитка: число слева, день недели и «сегодня», операции, «ещё N · сумма», внизу — остаток
 * на конец дня. Прошедшие дни — бледнее; выбранный на Fold — с салатовой рамкой.
 */
@Composable
private fun FeedDayRow(
    day: FeedDay,
    budget: Budget,
    today: LocalDate,
    expanded: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    actions: OpActions,
    nav: FeedNav,
) {
    val n = LocalNotebook.current
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp)
            .clip(shape)
            .background(n.sheet)
            .then(if (selected) Modifier.border(1.5.dp, n.ink, shape) else Modifier)
            .clickable(onClick = onClick)
            .alpha(if (day.date < today) 0.62f else 1f),
    ) {
        // «Графит»: число дня — в строке заголовка, операции — во всю ширину плитки.
        MarginRow(modifier = Modifier.padding(top = 6.dp, bottom = 8.dp)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!largeFont()) DayNumber(day.date)
                    Box(Modifier.weight(1f)) { DayHeader(day.date, today, day.totals) }
                }
                day.holiday?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = n.pencil, maxLines = 1)
                }
                val c = day.collapsed
                val shown = if (expanded || !c.isCollapsed) day.operations else c.visible
                val selecting = nav.selection.isNotEmpty()
                shown.forEach { op ->
                    val ref = OpRef.of(op)
                    key(ref) {
                        SwipeOperation(op, budget, actions, selecting, selected = ref in nav.selection)
                    }
                }
                if (c.isCollapsed) {
                    MoreLink(
                        if (expanded) "свернуть" else "ещё ${c.hidden.size} · ${moneyText(c.hiddenEffect, showPlus = true)}",
                        onClick = onToggle,
                    )
                }
                DayTotal(day, budget)
            }
        }
    }
}

/** Карточка дня (правая страница разворота на Fold): день как в ленте. */
@Composable
fun DayPanel(day: FeedDay?, budget: Budget, today: LocalDate, modifier: Modifier = Modifier, actions: OpActions? = null) {
    PaperColumn(modifier) {
        if (day == null) {
            Text("Выберите день", style = HandText.note.hand(), color = LocalNotebook.current.pencil, modifier = Modifier.sheetText().padding(top = 24.dp))
        } else {
            DayDetails(day, budget, today, actions, Modifier.padding(top = 16.dp, bottom = 24.dp))
        }
    }
}

/**
 * Карточка дня — как день в ленте, только целиком: число на полях, день недели, праздник, пришло / ушло,
 * все операции, черта и остаток на конец дня. Своей прокрутки нет (в «Месяце» стоит под сеткой).
 */
@Composable
fun DayDetails(day: FeedDay, budget: Budget, today: LocalDate, actions: OpActions? = null, modifier: Modifier = Modifier) {
    val n = LocalNotebook.current
    MarginRow(modifier = modifier) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!largeFont()) DayNumber(day.date)
                Box(Modifier.weight(1f)) { DayHeader(day.date, today, day.totals) }
            }
            Text(Words.dayMonth(day.date, withYear = day.date.year != today.year), style = MaterialTheme.typography.bodySmall, color = n.pencil)
            day.holiday?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = n.pencil) }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Figure("пришло", day.totals.income, figureColor(day.totals.income, LocalSemanticColors.current.good), Modifier.weight(1f), showPlus = true)
                Figure("ушло", -day.totals.expense, figureColor(day.totals.expense, n.text), Modifier.weight(1f))
                if (day.totals.adjustments != com.akenory.planovo.core.Money.ZERO) {
                    Figure("сверка", day.totals.adjustments, n.pencil, Modifier.weight(1f), showPlus = true)
                }
            }
            Text(
                if (day.operations.isEmpty()) "Операций нет" else Words.operations(day.operations.size).replaceFirstChar { it.uppercaseChar() },
                style = MaterialTheme.typography.labelLarge,
                color = n.pencil,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            )
            day.operations.forEach { op ->
                OperationRow(
                    op, budget,
                    onClick = actions?.let { a -> { a.open(op) } },
                    onMark = actions?.let { a -> { a.toggleDone(op) } },
                )
            }
            DayTotal(day, budget)
        }
    }
}
