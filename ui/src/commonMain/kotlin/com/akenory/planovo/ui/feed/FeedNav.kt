@file:OptIn(ExperimentalFoundationApi::class)

package com.akenory.planovo.ui.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.ui.edit.OpRef
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate

/**
 * Где мы в ленте: прокрутка, страница месяца, выбранный день, развёрнутые дни.
 * Живёт выше вкладок и раскладок, поэтому смена вкладки, складывание и поворот Fold
 * место в ленте не теряют (ТЗ 6).
 */
@Stable
class FeedNav(
    val list: LazyListState,
    val pager: PagerState,
    private val selectedDay: MutableState<Int>,
) {
    /** Выбранный день: карточка дня справа на развёрнутом Fold и в виде «Месяц». */
    var selected: LocalDate
        get() = LocalDate.fromEpochDays(selectedDay.value)
        set(value) {
            selectedDay.value = value.epochDay
        }

    /** Куда перейти, когда лента покажется (переход с главной, «К сегодня», выбор даты). */
    var jumpTarget: LocalDate? by mutableStateOf(null)

    /** Номер запроса перехода — чтобы повторный переход на ту же дату тоже срабатывал. */
    var jumpToken by mutableIntStateOf(0)
        private set

    /** Высота закреплённого заголовка месяца — день при переходе встаёт сразу под ним. */
    var headerPx by mutableIntStateOf(0)

    /** Развёрнутые длинные дни («ещё 3 · −1 574» → все операции). */
    val expanded = mutableStateListOf<LocalDate>()

    /** Выбранные долгим нажатием операции (ТЗ 5.2: перенести или удалить вместе). */
    val selection = mutableStateListOf<OpRef>()

    /** Операция, которую переносим свайпом влево, и выбранная дата (ждём «только этот раз / все»). */
    var moving: OpRef? by mutableStateOf(null)
    var moveTarget: LocalDate? by mutableStateOf(null)

    fun toggleSelection(ref: OpRef) {
        if (!selection.remove(ref)) selection.add(ref)
    }

    fun jumpTo(date: LocalDate) {
        selected = date
        jumpTarget = date
        jumpToken++
    }

    fun toggle(date: LocalDate) {
        if (!expanded.remove(date)) expanded.add(date)
    }
}

@Composable
fun rememberFeedNav(feed: Feed, today: LocalDate): FeedNav {
    val start = feed.clamp(today)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (feed.indexOf(start) - 1).coerceAtLeast(0))
    val pager = rememberPagerState(initialPage = feed.monthIndex(start)) { feed.months.size }
    val selected = rememberSaveable { mutableStateOf(start.epochDay) }
    val initialized = rememberSaveable { mutableStateOf(false) }
    return remember(list, pager, selected) {
        FeedNav(list, pager, selected).also {
            // Первый показ — на сегодня; после складывания Fold — там, где были.
            if (!initialized.value) {
                it.jumpTo(start)
                initialized.value = true
            }
        }
    }
}

/**
 * Прокрутить к дню так, чтобы он встал под закреплённым заголовком месяца.
 * Высоту заголовка [headerPx] читаем после первой отрисовки списка — раньше она ещё не известна.
 */
suspend fun LazyListState.scrollToDay(index: Int, headerPx: () -> Int) {
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > 0 }
    scrollToItem(index)
    val header = headerPx()
    if (index > 0 && header > 0) scrollBy(-header.toFloat())
}
