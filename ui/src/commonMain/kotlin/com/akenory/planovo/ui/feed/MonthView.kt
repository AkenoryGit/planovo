@file:OptIn(ExperimentalFoundationApi::class)

package com.akenory.planovo.ui.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.akenory.planovo.core.Money
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.balanceColor
import com.akenory.planovo.ui.theme.Fonts
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.Sheet
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.handCircled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset

private val CELL_HEIGHT = 54.dp
private val WEEKDAY_ROW = 24.dp
private const val GRID_FONT_MAX = 1.3f

/**
 * Вид «Месяц» (ТЗ 5.2): сетка календаря, под каждым числом — остаток дня в цвете зоны
 * («785 ₽», «−23 тыс», «1,3 млн» — всегда с единицей); касание дня — его операции снизу (на развёрнутом Fold — справа).
 */
@Composable
fun MonthView(feed: Feed, budget: Budget, today: LocalDate, nav: FeedNav, showDetails: Boolean, actions: OpActions? = null) {
    val scope = rememberCoroutineScope()

    LaunchedEffect(nav) {
        // Открыли «Месяц» — показать месяц выбранного дня (если не идёт переход с другого экрана).
        val target = feed.monthIndex(nav.selected)
        if (nav.jumpTarget == null && nav.pager.currentPage != target) nav.pager.scrollToPage(target)
        // Листнули на другой месяц — выбрать в нём сегодня или первое число.
        snapshotFlow { nav.pager.settledPage }.collect { page ->
            if (nav.jumpTarget != null) return@collect // идёт переход — дату уже выбрали
            val month = feed.months.getOrNull(page) ?: return@collect
            if (nav.selected.yearMonth != month) {
                nav.selected = feed.clamp(if (today.yearMonth == month) today else month.firstDay)
            }
        }
    }

    PaperColumn {
        Column(Modifier.padding(bottom = 24.dp)) {
            val page = nav.pager.currentPage.coerceIn(0, (feed.months.size - 1).coerceAtLeast(0))
            val month = feed.months.getOrNull(page)
            // Стрелка «назад» стоит на полях листа.
            Row(Modifier.fillMaxWidth().padding(end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { scope.launch { nav.pager.animateScrollToPage(page - 1) } },
                    enabled = page > 0,
                ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Предыдущий месяц", tint = arrowTint(page > 0)) }
                Text(
                    month?.let { Words.month(it) } ?: "",
                    style = HandText.section.hand(),
                    color = LocalNotebook.current.text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                IconButton(
                    onClick = { scope.launch { nav.pager.animateScrollToPage(page + 1) } },
                    enabled = page < feed.months.size - 1,
                ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Следующий месяц", tint = arrowTint(page < feed.months.size - 1)) }
            }
            month?.let { m -> feed.summary(m)?.let { Box(Modifier.sheetText()) { MonthFigures(it, budget) } } }
            Row(Modifier.fillMaxWidth().sheetText().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "остаток на конец дня",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (nav.selected != today || month != today.yearMonth) {
                    PenButton(onClick = { nav.jumpTo(today) }) { Text("К сегодня") }
                }
            }

            HorizontalPager(
                state = nav.pager,
                modifier = Modifier.fillMaxWidth().height(WEEKDAY_ROW + CELL_HEIGHT * 6 + 8.dp),
                key = { feed.months[it].toString() },
            ) { p ->
                MonthGrid(feed.months[p], feed, budget, today, nav.selected, onSelect = { nav.selected = it })
            }

            if (showDetails) {
                feed.day(feed.clamp(nav.selected))?.let { day ->
                    DayDetails(day, budget, today, actions, Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}

/** Стрелки месяцев — чернилами, недоступная — карандашом. */
@Composable
private fun arrowTint(enabled: Boolean): Color = if (enabled) LocalNotebook.current.ink else LocalNotebook.current.pencil.copy(alpha = 0.5f)

@Composable
private fun MonthGrid(
    month: YearMonth,
    feed: Feed,
    budget: Budget,
    today: LocalDate,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val lead = month.firstDay.dayOfWeek.isoDayNumber - 1
    // Клетка — седьмая часть ширины: при крупном шрифте в телефоне числа растут не больше чем до 130 %, иначе обрезаются.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, GRID_FONT_MAX))) {
    // Сетка — правее красной линии полей.
    Column(Modifier.fillMaxWidth().padding(start = Sheet.Margin + 6.dp, end = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(WEEKDAY_ROW), verticalAlignment = Alignment.CenterVertically) {
            Words.WEEKDAYS_SHORT.forEachIndexed { i, name ->
                Text(
                    name,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (i >= 5) colors.onSurfaceVariant.copy(alpha = 0.7f) else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        // Сетка 7 × 6 — линиями чуть темнее клетки листа (ТЗ дизайна 7).
        val line = LocalNotebook.current.pencil.copy(alpha = 0.3f)
        Column(
            Modifier.fillMaxWidth().drawBehind {
                val w = 1.dp.toPx()
                val cellH = CELL_HEIGHT.toPx()
                for (k in 0..7) {
                    val x = (size.width * k / 7f).coerceIn(w / 2f, size.width - w / 2f)
                    drawLine(line, Offset(x, 0f), Offset(x, cellH * 6), w)
                }
                for (k in 0..6) {
                    val y = (cellH * k).coerceIn(w / 2f, cellH * 6 - w / 2f)
                    drawLine(line, Offset(0f, y), Offset(size.width, y), w)
                }
            },
        ) {
        for (row in 0 until 6) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val n = row * 7 + col - lead + 1
                    if (n in 1..month.length) {
                        DayCell(LocalDate(month.year, month.month, n), feed, budget, today, selected, onSelect, Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f).height(CELL_HEIGHT))
                    }
                }
            }
        }
        }
    }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    feed: Feed,
    budget: Budget,
    today: LocalDate,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val day = feed.day(date)
    val isToday = date == today
    val isSelected = date == selected
    val dayOff = !budget.workCalendar.isWorkday(date)
    val balance = day?.totals?.balance
    val label = buildString {
        append(Words.weekdayDate(date))
        if (balance != null) append(", остаток ").append(if (LocalHideAmounts.current) "скрыт" else Spoken.money(balance))
    }
    Box(
        modifier
            .height(CELL_HEIGHT)
            .padding(1.dp)
            // Выбранный день — цветом выделения (маркером), сегодня — число обведено овалом.
            .background(if (isSelected) LocalNotebook.current.highlight else Color.Transparent)
            .clickable(enabled = day != null) { onSelect(date) }
            .alpha(if (date < today) 0.62f else 1f)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(
                date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    isToday -> colors.primary
                    dayOff -> colors.onSurfaceVariant
                    else -> colors.onSurface
                },
                modifier = Modifier.handCircled(isToday, LocalNotebook.current.ink, seed = date.dayOfMonth).padding(horizontal = 6.dp),
            )
            if (balance != null) {
                CellAmount(
                    if (LocalHideAmounts.current) AnnotatedString("•••") else shortWithUnit(balance.formatShort()),
                    color = balanceColor(budget, balance),
                )
            }
        }
    }
}

/** «−23 тыс»: число как есть, единица («₽», «тыс», «млн») — помельче и тоньше, чтобы влезала в клетку. */
private fun shortWithUnit(text: String): AnnotatedString {
    val at = text.lastIndexOf(Money.NBSP)
    if (at < 0) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text.substring(0, at))
        withStyle(SpanStyle(fontSize = 0.78.em, fontWeight = FontWeight.Normal)) { append(text.substring(at)) }
    }
}

/**
 * Остаток в клетке: одной строкой; не влезает по ширине (крупный шрифт в настройках телефона, «−203 тыс» в узкой
 * клетке) — шрифт уменьшается, но не меньше 60 %.
 */
@Composable
private fun CellAmount(text: AnnotatedString, color: Color) {
    var shrink by remember(text) { mutableFloatStateOf(1f) }
    var ready by remember(text) { mutableStateOf(false) }
    Text(
        text,
        fontFamily = Fonts.money,
        fontSize = 12.sp * shrink,
        lineHeight = 14.sp,
        letterSpacing = (-0.04).em,
        fontWeight = FontWeight.SemiBold,
        color = color,
        maxLines = 1,
        softWrap = false,
        onTextLayout = { r -> if (r.didOverflowWidth && shrink > 0.6f) shrink *= 0.9f else ready = true },
        // Пока подбирается размер — не рисуем, чтобы сумма не мигала обрезанной.
        modifier = Modifier.drawWithContent { if (ready) drawContent() },
    )
}
