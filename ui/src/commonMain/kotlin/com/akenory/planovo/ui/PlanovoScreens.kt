package com.akenory.planovo.ui

import com.akenory.planovo.core.calc.leaks
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalUriHandler
import com.akenory.planovo.core.io.Release
import com.akenory.planovo.core.io.Updates
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.io.CsvExport
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.BackHandler
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.NoteSnackbar
import com.akenory.planovo.ui.components.NotebookTabBar
import com.akenory.planovo.ui.components.NotebookTabRail
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.PlusButton
import com.akenory.planovo.ui.components.ScreenTitle
import com.akenory.planovo.ui.components.Spread
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.edit.OperationSheet
import com.akenory.planovo.ui.edit.QuickAddSheet
import com.akenory.planovo.ui.edit.UncheckedSheet
import com.akenory.planovo.ui.edit.find
import com.akenory.planovo.ui.feed.FeedScreen
import com.akenory.planovo.ui.feed.rememberFeedNav
import com.akenory.planovo.ui.home.HomeScreen
import com.akenory.planovo.ui.home.MonthResultsContent
import com.akenory.planovo.ui.home.WeekContent
import com.akenory.planovo.ui.statement.ImportContent
import com.akenory.planovo.ui.more.AdjustmentContent
import com.akenory.planovo.ui.more.CategoriesContent
import com.akenory.planovo.ui.more.CategorySheet
import com.akenory.planovo.ui.more.ExportDialog
import com.akenory.planovo.ui.more.FamilyActions
import com.akenory.planovo.ui.more.FamilyContent
import com.akenory.planovo.ui.more.DebtSheet
import com.akenory.planovo.ui.more.GoalsContent
import com.akenory.planovo.ui.more.goalLine
import com.akenory.planovo.ui.more.HistoryContent
import com.akenory.planovo.ui.more.MonthReportContent
import com.akenory.planovo.ui.more.People
import com.akenory.planovo.ui.more.ReportsContent
import com.akenory.planovo.ui.more.SettingsActions
import com.akenory.planovo.ui.more.SettingsContent
import com.akenory.planovo.ui.more.whenText
import com.akenory.planovo.ui.plan.PlanScreen
import com.akenory.planovo.ui.plan.PurchaseSheet
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * Вкладки (этап 15б): Главная · Лента · План · Путь. «Ещё» — меню ☰ в заголовке главной и «Пути»; на развёрнутом
 * Fold — пятая закладка.
 */
enum class Tab(val title: String, val icon: ImageVector) {
    TODAY("Главная", Icons.Filled.Home),
    FEED("Лента", Icons.Filled.DateRange),
    PLAN("План", Icons.Filled.Edit),
    PATH("Путь", Icons.Filled.Star),
    MORE("Ещё", Icons.Filled.Menu),
}

/** Порог широкой раскладки: развёрнутый Fold 8 — шире, внешний экран — уже. */
private const val WIDE_SCREEN_DP = 600

/**
 * «Марина, сегодня в 14:05» — кто внёс и когда последний раз меняли; внёс один, менял другой —
 * «Дима · изменено: Марина, вчера в 09:10». Свои — «вы».
 */
internal fun whoText(w: WhoEdited, people: People, now: Long): String {
    fun name(id: Long) = if (people.isMe(id)) "вы" else people.name(id)
    val time = whenText(w.millis, now)
    return if (w.createdBy == w.author || w.createdBy == 0L) "${name(w.author)}, $time".replaceFirstChar { it.uppercaseChar() }
    else "${name(w.createdBy)} · изменено: ${name(w.author)}, $time".replaceFirstChar { it.uppercaseChar() }
}

/**
 * Все экраны приложения (шаг 12.2): первый запуск, вкладки, шторки, сообщения и «Отменить» — одни на Android
 * и iPhone. [model] — данные и действия (на Android — `MainViewModel`), [platform] — системные окна и «Поделиться».
 */
@Composable
fun PlanovoScreens(model: AppModel, platform: PlatformUi) {
    val state by model.state.collectAsStateWithLifecycle()
    val pending by model.pending.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val copies by model.copies.collectAsStateWithLifecycle()
    val hideAmounts by model.hideAmounts.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        model.messages.collect { snackbar.showSnackbar(it) }
    }
    // После правки — «было → стало» и «Отменить» на 5 секунд (ТЗ 6). Новая правка сменяет подсказку.
    LaunchedEffect(Unit) {
        model.editor.undoEvents.collectLatest { event ->
            coroutineScope {
                val timer = launch {
                    snapshotFlow { snackbar.currentSnackbarData }.first { it?.visuals?.message == event.text }
                    delay(5_000)
                    snackbar.currentSnackbarData?.takeIf { it.visuals.message == event.text }?.dismiss()
                }
                val result = snackbar.showSnackbar(event.text, actionLabel = "Отменить", duration = SnackbarDuration.Indefinite)
                timer.cancel()
                if (result == SnackbarResult.ActionPerformed) model.editor.undo(event)
            }
        }
    }
    val files = platform.files

    val widthDp = platform.widthDp
    val wide = widthDp >= WIDE_SCREEN_DP

    CompositionLocalProvider(LocalHideAmounts provides hideAmounts) {
        when (val s = state) {
            AppState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            AppState.Empty -> Scaffold(snackbarHost = { SnackbarHost(snackbar) { NoteSnackbar(it) } }) { padding ->
                // Первый запуск: титульный лист или — «Войти в семью» — вход и данные семьи (этап 11).
                var familyOpen by rememberSaveable { mutableStateOf(false) }
                val familyModel = model.family
                BackHandler(enabled = familyOpen) { familyOpen = false }
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (familyOpen && familyModel != null) {
                        val familyUi by familyModel.ui.collectAsStateWithLifecycle()
                        ScrollPage(widthDp >= WIDE_SCREEN_DP, "Семья", onBack = { familyOpen = false }) {
                            FamilyContent(familyUi, FamilyActions.of(familyModel, shareReport = platform.shareReport, share = platform.shareInvite), canCreate = false)
                        }
                    } else {
                        FirstRunScreen(files = files, onStart = model::startFromScratch, onDemo = model::startDemo, onFamily = familyModel?.let { { familyOpen = true } })
                    }
                }
            }
            is AppState.Ready -> MainScaffold(s, wide, widthDp, busy, hideAmounts, snackbar, files, copies, model, platform)
        }
    }

    pending?.let { LoadDialog(it, onConfirm = model::confirmLoad, onDismiss = model::cancelLoad) }
    // «В прошлый раз Planovo закрылся с ошибкой» (этап 14.5) — на любом экране, и на титульном листе.
    val crash by model.crash.collectAsStateWithLifecycle()
    if (pending == null) crash?.let { CrashAsk(it, onSend = model::sendCrash, onDismiss = model::dismissCrash) }
}

@Composable
private fun MainScaffold(
    state: AppState.Ready,
    wide: Boolean,
    widthDp: Int,
    busy: Boolean,
    hideAmounts: Boolean,
    snackbar: SnackbarHostState,
    files: FileActions,
    copies: List<CopyItem>,
    model: AppModel,
    platform: PlatformUi,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    // Страница внутри «Ещё»: null — само меню, иначе «Корректировка», «Отчёты» или «Категории».
    var morePage by rememberSaveable { mutableStateOf<MorePage?>(null) }
    // Страница внутри «Пути»: null — сам путь.
    var pathPage by rememberSaveable { mutableStateOf<PathPage?>(null) }
    // Месяц, открытый в «Отчётах» («2026-10»); null — список месяцев.
    var reportMonth by rememberSaveable { mutableStateOf<String?>(null) }
    // «План»: открыты «Покупки» (от этого зависит кнопка «+»).
    var planPurchases by rememberSaveable { mutableStateOf(false) }
    // Корректировку или «Цели» открыли с главной — «Назад» ведёт обратно на главную.
    var adjustFromHome by rememberSaveable { mutableStateOf(false) }
    // Открыт выбор периода для «Операции в CSV».
    var exporting by rememberSaveable { mutableStateOf(false) }
    val monthView by model.monthView.collectAsStateWithLifecycle()
    // Место в ленте — выше вкладок и раскладок: не теряется при смене вкладки и складывании Fold.
    val feedNav = rememberFeedNav(state.feed, state.today)

    val moreBack: () -> Unit = {
        when {
            // Открыли с главной (сверка, цели, неделя, итоги месяца) — «Назад» ведёт обратно на главную.
            (morePage == MorePage.ADJUSTMENT || morePage == MorePage.GOALS || morePage == MorePage.WEEK ||
                morePage == MorePage.REPORTS || morePage == MorePage.RESULTS || morePage == MorePage.IMPORT) && adjustFromHome -> {
                morePage = null
                reportMonth = null
                adjustFromHome = false
                tab = Tab.TODAY
            }
            morePage == MorePage.REPORTS && reportMonth != null -> reportMonth = null
            else -> morePage = null
        }
    }
    val pathBack: () -> Unit = {
        pathPage = when (pathPage) {
            PathPage.TAKE -> PathPage.CUSHION
            PathPage.NEW_LOAN -> PathPage.LOANS
            else -> null
        }
    }
    BackHandler(enabled = tab == Tab.MORE && morePage != null) { moreBack() }
    BackHandler(enabled = tab == Tab.PATH && pathPage != null) { pathBack() }
    BackHandler(enabled = tab != Tab.TODAY && !(tab == Tab.MORE && morePage != null) && !(tab == Tab.PATH && pathPage != null)) { tab = Tab.TODAY }

    val budget = state.forecast.budget
    val editor = model.editor
    // «Привет, Паша!» — своё имя в семье (новая главная, этап 15а); вне семьи имени нет.
    val homePeople by model.people.collectAsStateWithLifecycle()
    val myName = homePeople.me.firstNotNullOfOrNull { homePeople.names[it]?.trim()?.takeIf(String::isNotEmpty) }
    val quickAdd by editor.quickAdd.collectAsStateWithLifecycle()
    val card by editor.card.collectAsStateWithLifecycle()
    val uncheckedOpen by editor.uncheckedOpen.collectAsStateWithLifecycle()
    val ruleDraft by editor.rule.collectAsStateWithLifecycle()
    val categoryDraft by editor.category.collectAsStateWithLifecycle()
    val purchaseDraft by editor.purchase.collectAsStateWithLifecycle()
    val adjustmentDraft by editor.adjustment.collectAsStateWithLifecycle()
    val settingsDraft by editor.settings.collectAsStateWithLifecycle()
    val debtDraft by editor.debt.collectAsStateWithLifecycle()
    val cushionDraft by editor.cushion.collectAsStateWithLifecycle()
    val chartRange by model.chartRange.collectAsStateWithLifecycle()
    val device by model.device.collectAsStateWithLifecycle()
    val openRequest by model.open.collectAsStateWithLifecycle()
    val update by model.update.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    // APK — в браузере: скачается и поставится поверх (этап 14.3); нет ссылки на файл — страница релиза.
    val downloadUpdate: (Release) -> Unit = { release -> uriHandler.openUri(release.apkUrl ?: Updates.RELEASE_PAGE) }
    // «Семья» (этап 11): без сервера (тесты) — пункта нет.
    val familyModel = model.family
    val familyUi = familyModel?.ui?.collectAsStateWithLifecycle()?.value
    val inFamily = familyUi?.phase == com.akenory.planovo.ui.more.FamilyPhase.IN_FAMILY
    // Имя папки автокопий — от платформы (на Android — запрос к системе).
    val folderName = platform.backupFolderName
    BackHandler(enabled = tab == Tab.PLAN && ruleDraft != null) { editor.closeRule() }
    // На развороте Fold покупка открыта на правой странице, а не в шторке (ТЗ дизайна 8).
    val purchaseOnPage = wide && tab == Tab.PLAN && planPurchases
    BackHandler(enabled = purchaseOnPage && purchaseDraft != null) { editor.closePurchase() }
    val markOp: (Operation) -> Unit = { op -> editor.markDone(op) }
    val openDate: (kotlinx.datetime.LocalDate) -> Unit = { date ->
        feedNav.jumpTo(state.feed.clamp(date))
        tab = Tab.FEED
    }
    val openRule: (com.akenory.planovo.core.model.Rule) -> Unit = { rule ->
        editor.openRule(rule, budget)
        planPurchases = false
        tab = Tab.PLAN
    }
    val openAdjustment: () -> Unit = {
        adjustFromHome = tab == Tab.TODAY
        morePage = MorePage.ADJUSTMENT
        tab = Tab.MORE
    }
    // «Цели» подробно — страница «Пути» (этап 15б: «Путь» вместо «Целей» в «Ещё»).
    val openGoals: () -> Unit = {
        pathPage = PathPage.GOALS
        tab = Tab.PATH
    }
    val openPath: () -> Unit = {
        pathPage = if (state.path.levelUp != null) PathPage.LEVEL_UP else null
        tab = Tab.PATH
    }
    val openRanks: () -> Unit = {
        pathPage = PathPage.RANKS
        tab = Tab.PATH
    }
    val openMore: () -> Unit = {
        morePage = null
        tab = Tab.MORE
    }
    // «Паша и Аня» — для картинки нового ранга; вне семьи — «Мы».
    val familyNames = homePeople.names.values.map { it.trim() }.filter { it.isNotEmpty() }.distinct().takeIf { it.size in 1..4 }
        ?.let { if (it.size == 1) it.single() else it.dropLast(1).joinToString(", ") + " и " + it.last() }
    // Недельный разбор и итоги месяца с главной (этап 15а) — «Назад» ведёт обратно на главную.
    val openWeek: () -> Unit = {
        adjustFromHome = tab == Tab.TODAY
        morePage = MorePage.WEEK
        tab = Tab.MORE
    }
    val openResults: () -> Unit = {
        adjustFromHome = tab == Tab.TODAY
        morePage = MorePage.RESULTS
        tab = Tab.MORE
    }
    // Разбор выписок (этап 16): «+» → «Выписка», «Ещё» → «Выписки банков», файл из «Поделиться» / «Открыть в».
    val importModel = model.statements
    val importUi = importModel?.state?.collectAsStateWithLifecycle()?.value
    val openImport: () -> Unit = {
        importModel?.start()
        adjustFromHome = tab == Tab.TODAY
        morePage = MorePage.IMPORT
        tab = Tab.MORE
    }
    val importOpens = importModel?.openRequests?.collectAsStateWithLifecycle()?.value ?: 0
    var importOpensSeen by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(importOpens) {
        if (importOpens > importOpensSeen) {
            importOpensSeen = importOpens
            if (morePage != MorePage.IMPORT || tab != Tab.MORE) openImport()
        }
    }
    // Копилка с «Целей» — покупка в «Плане» → «Покупки».
    val openPurchases: (com.akenory.planovo.core.model.Purchase?) -> Unit = { p ->
        planPurchases = true
        tab = Tab.PLAN
        p?.let { editor.openPurchase(it) }
    }
    // Касание уведомления или виджета — сразу нужный экран (ТЗ 8).
    LaunchedEffect(openRequest) {
        when (val r = openRequest) {
            null -> return@LaunchedEffect
            OpenRequest.Home -> tab = Tab.TODAY
            OpenRequest.QuickAdd -> {
                tab = Tab.TODAY
                editor.openQuickAdd()
            }
            is OpenRequest.Feed -> openDate(r.date)
            OpenRequest.Unchecked -> {
                tab = Tab.TODAY
                editor.openUnchecked()
            }
            OpenRequest.Adjustment -> {
                tab = Tab.TODAY
                openAdjustment()
            }
            OpenRequest.Week -> {
                tab = Tab.TODAY
                openWeek()
            }
            OpenRequest.MonthResults -> {
                tab = Tab.TODAY
                if (state.home.results != null) openResults()
            }
        }
        model.consumeOpen()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) { NoteSnackbar(it) } },
        floatingActionButton = {
            // «+» на главной и в ленте (ТЗ 5): быстрое добавление.
            val showPlus = (tab == Tab.TODAY || tab == Tab.FEED) && feedNav.selection.isEmpty()
            if (showPlus) PlusButton(onClick = { editor.openQuickAdd() }, contentDescription = "Добавить операцию")
            // На «Плане» «+» — новая регулярная или покупка (ТЗ 5.4).
            if (tab == Tab.PLAN && planPurchases) {
                PlusButton(onClick = { editor.openNewPurchase(budget) }, contentDescription = "Новая покупка")
            } else if (tab == Tab.PLAN && ruleDraft == null) {
                PlusButton(onClick = { editor.openNewRule(state.today) }, contentDescription = "Новая регулярная")
            }
        },
        bottomBar = {
            // Вкладки словами (ТЗ дизайна 6); на развёрнутом Fold — столбиком слева.
            if (!wide) NotebookTabBar(Tab.entries - Tab.MORE, tab, title = { it.title }, onSelect = { if (it == Tab.PATH && tab == Tab.PATH) pathPage = null; tab = it })
        },
    ) { padding ->
        val demo = com.akenory.planovo.core.model.Demo.isDemo(budget)
        var startOwn by rememberSaveable { mutableStateOf(false) }
        if (demo && startOwn) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                BackHandler { startOwn = false }
                FirstRunScreen(files = files, onStart = { startOwn = false; model.startFromScratch(it) }, onBack = { startOwn = false })
            }
        } else Column(Modifier.fillMaxSize().padding(padding)) {
        if (demo) DemoBanner(onStartOwn = { startOwn = true })
        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (wide) NotebookTabRail(Tab.entries, tab, title = { it.title }, onSelect = { if (it == Tab.PATH && tab == Tab.PATH) pathPage = null; tab = it })
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                when (tab) {
                    Tab.TODAY -> HomeScreen(
                        budget = budget,
                        home = state.home,
                        wide = wide,
                        hideAmounts = hideAmounts,
                        onToggleHide = model::toggleHideAmounts,
                        onOpenDate = openDate,
                        onAdjust = openAdjustment,
                        onOpenOp = { editor.openCard(it) },
                        onMarkOp = markOp,
                        onOpenUnchecked = { editor.openUnchecked() },
                        detailed = device.detailedHome,
                        onOpenWeek = openWeek,
                        onOpenResults = state.home.results?.takeIf { it.month.toString() != device.resultsSeen }?.let { openResults },
                        greetingName = myName,
                        bankWaiting = importUi?.waiting ?: 0,
                        onOpenImport = openImport,
                        forecast = state.forecast,
                        chartRange = chartRange,
                        onChartRange = model::setChartRange,
                        goals = state.goals,
                        onOpenGoals = openGoals,
                        update = update.card,
                        onDownloadUpdate = { update.card?.let(downloadUpdate) },
                        onUpdateLater = model::updateLater,
                        path = state.path,
                        onOpenPath = openPath,
                        onOpenRanks = openRanks,
                        leak = remember(state.forecast, state.goals, state.path, device) {
                            state.forecast.leaks(state.goals, state.path, device.hiddenAdvice(state.today)).firstOrNull()
                        },
                        onOpenAdvice = {
                            pathPage = PathPage.ADVICE
                            tab = Tab.PATH
                        },
                        onOpenFriends = if (familyModel != null && inFamily) ({
                            pathPage = PathPage.FRIENDS
                            tab = Tab.PATH
                        }) else null,
                        onOpenMore = if (wide) null else openMore,
                    )
                    Tab.FEED -> FeedScreen(
                        state = state,
                        nav = feedNav,
                        wide = wide,
                        monthView = monthView,
                        onMonthView = model::setMonthView,
                        editor = editor,
                    )
                    Tab.PATH -> PathTab(
                        state = state,
                        page = pathPage,
                        onPage = { pathPage = it },
                        onBack = pathBack,
                        wide = wide,
                        editor = editor,
                        cushionDraft = cushionDraft,
                        familyNames = familyNames,
                        platform = platform,
                        onOpenMore = if (wide) null else openMore,
                        onOpenPurchases = { openPurchases(it) },
                        hiddenAdvice = device.hiddenAdvice(state.today),
                        onHideAdvice = { id, later -> model.hideAdvice(id, if (later) state.today.plusDays(7) else null, state.today) },
                        friends = familyModel?.friends,
                        onOpenFamily = {
                            morePage = MorePage.FAMILY
                            tab = Tab.MORE
                        },
                    )
                    Tab.PLAN -> PlanScreen(state.forecast, wide, ruleDraft, editor, planPurchases, onPurchases = { planPurchases = it }, purchaseDraft = purchaseDraft)
                    Tab.MORE -> {
                        // Открытый раздел «Ещё»: на узком экране — вместо оглавления, на Fold — на правой странице.
                        val page: @Composable () -> Unit = {
                            when (morePage) {
                                MorePage.GOALS -> ScrollPage(wide, "Цели", onBack = moreBack, fullWidth = true) {
                                    GoalsContent(
                                        state.forecast,
                                        state.goals,
                                        cushionDraft,
                                        editor,
                                        onOpenPurchase = { openPurchases(it) },
                                        onOpenPurchases = { openPurchases(null) },
                                    )
                                }
                                MorePage.ADJUSTMENT -> ScrollPage(wide, "Сверка с банком", onBack = moreBack, fullWidth = true) {
                                    AdjustmentContent(state.forecast, adjustmentDraft, editor)
                                }
                                MorePage.WEEK -> ScrollPage(wide, "Неделя", onBack = moreBack, fullWidth = true) {
                                    WeekContent(
                                        state.forecast,
                                        onMark = markOp,
                                        onOpen = { editor.openCard(it) },
                                        onAllAsPlanned = { ops ->
                                            editor.apply("Отмечено как в плане: ${ops.size}", ops.minOfOrNull { it.date }) {
                                                editAll(ops) { setStatus(it, OpStatus.FACT) }
                                            }
                                        },
                                        onAdjust = { morePage = MorePage.ADJUSTMENT },
                                    )
                                }
                                MorePage.IMPORT -> {
                                    if (importModel == null || importUi == null) {
                                        LaunchedEffect(Unit) { moreBack() }
                                    } else {
                                        ScrollPage(wide, "Разбор выписки", onBack = moreBack) {
                                            ImportContent(
                                                importUi,
                                                budget,
                                                onPickFile = files.pickStatement,
                                                onAnswer = importModel::answer,
                                                onOwn = importModel::ownAccount,
                                                onCommit = importModel::commit,
                                                onDrop = importModel::close,
                                            )
                                        }
                                    }
                                }
                                MorePage.RESULTS -> {
                                    val results = state.home.results
                                    if (results == null) {
                                        LaunchedEffect(Unit) { moreBack() }
                                    } else {
                                        ScrollPage(wide, results.title, onBack = moreBack) {
                                            MonthResultsContent(
                                                budget,
                                                results,
                                                onDone = {
                                                    model.setResultsSeen(results.month.toString())
                                                    moreBack()
                                                },
                                                onOpenReport = {
                                                    morePage = MorePage.REPORTS
                                                    reportMonth = results.month.toString()
                                                },
                                            )
                                        }
                                    }
                                }
                                MorePage.REPORTS -> {
                                    val month = reportMonth?.let(::parseYearMonth)
                                    if (month == null) {
                                        ScrollPage(wide, "Отчёты", onBack = { morePage = null }) {
                                            ReportsContent(budget, state.months, wide, onOpenMonth = { reportMonth = it.toString() }, change = state.home.change)
                                        }
                                    } else {
                                        ScrollPage(wide, Words.month(month), onBack = moreBack) {
                                            MonthReportContent(state.forecast, month, wide, onOpenRule = openRule, onExport = { report ->
                                                files.exportCsv("Planovo-отчёт-$month.csv", CsvExport.monthReport(report, budget))
                                            })
                                        }
                                    }
                                }
                                MorePage.CATEGORIES -> ScrollPage(wide, "Категории", onBack = { morePage = null }) {
                                    CategoriesContent(budget, editor)
                                }
                                MorePage.FAMILY -> ScrollPage(wide, "Семья", onBack = { morePage = null }) {
                                    if (familyModel != null && familyUi != null) {
                                        LaunchedEffect(Unit) { familyModel.refresh() }
                                        FamilyContent(familyUi, FamilyActions.of(familyModel, shareReport = platform.shareReport, share = platform.shareInvite))
                                    }
                                }
                                MorePage.HISTORY -> ScrollPage(wide, "История изменений", onBack = { morePage = null }, fullWidth = true) {
                                    val page by model.history.collectAsStateWithLifecycle()
                                    val people by model.people.collectAsStateWithLifecycle()
                                    LaunchedEffect(Unit) { model.openHistory() }
                                    HistoryContent(page, budget, people, inFamily, onMore = model::moreHistory)
                                }
                                MorePage.SETTINGS -> ScrollPage(wide, "Настройки", onBack = { morePage = null }) {
                                    SettingsContent(
                                        budget = budget,
                                        draft = settingsDraft,
                                        device = device,
                                        editor = editor,
                                        actions = SettingsActions(
                                            setTheme = model::setTheme,
                                            setGrid = model::setGrid,
                                            setSecure = model::setSecure,
                                            setReminder = model::setReminder,
                                            setReminderTime = model::setReminderTime,
                                            notificationsAllowed = files.notificationsAllowed,
                                            askNotifications = files.askNotifications,
                                            pickFolder = files.pickFolder,
                                            backupNow = model::backupNow,
                                            folderName = folderName,
                                            version = platform.versionName,
                                            inFamily = inFamily,
                                            setPartnerSpends = model::setPartnerSpends,
                                            iPhone = files.iPhone,
                                            setDetailedHome = model::setDetailedHome,
                                            setWeekDay = model::setWeekDay,
                                            bankNotices = platform.bankNotices,
                                        ),
                                    )
                                }
                                null -> MoreHint()
                            }
                        }
                        val contents: @Composable () -> Unit = {
                            ScrollPage(wide, Tab.MORE.title) {
                                MoreScreen(
                                    budget = budget,
                                    copies = copies,
                                    files = files,
                                    onRestoreCopy = model::onCopyChosen,
                                    onOpenAdjustment = openAdjustment,
                                    onOpenReports = { adjustFromHome = false; morePage = MorePage.REPORTS; reportMonth = null },
                                    onOpenCategories = { morePage = MorePage.CATEGORIES },
                                    onOpenSettings = { morePage = MorePage.SETTINGS },
                                    onOpenFamily = if (familyUi != null) ({ morePage = MorePage.FAMILY }) else null,
                                    familyHint = familyUi?.hint,
                                    onOpenHistory = { morePage = MorePage.HISTORY },
                                    onOpenGoals = null,
                                    onExport = { exporting = true },
                                    widthDp = widthDp,
                                    version = "${platform.versionName} (${platform.versionCode})",
                                    selected = if (wide) morePage else null,
                                    update = update,
                                    onCheckUpdate = model::checkUpdate,
                                    onDownloadUpdate = downloadUpdate,
                                    onOpenImport = if (importModel != null) openImport else null,
                                )
                            }
                        }
                        when {
                            wide -> Spread(left = contents, right = page)
                            morePage == null -> contents()
                            else -> page()
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        }
    }

    // Шторки поверх всего: быстрое добавление, карточка операции, «Не отмечено».
    quickAdd?.let { draft ->
        QuickAddSheet(
            draft = draft,
            forecast = state.forecast,
            onChange = editor::updateQuickAdd,
            onSave = editor::saveQuickAdd,
            onDismiss = editor::closeQuickAdd,
            onStatement = if (importModel != null) ({
                editor.closeQuickAdd()
                openImport()
            }) else null,
        )
    }
    val early by editor.early.collectAsStateWithLifecycle()
    early?.let { op ->
        com.akenory.planovo.ui.edit.EarlyDoneDialog(
            op, budget, state.today,
            onDone = { label, at, build -> editor.closeEarly(); editor.apply(label, at, build = build) },
            onDismiss = { editor.closeEarly() },
        )
    }
    card?.let { draft ->
        val op = state.forecast.find(draft.ref)
        val whoEdited by model.cardWho.collectAsStateWithLifecycle()
        val people by model.people.collectAsStateWithLifecycle()
        if (op == null) {
            LaunchedEffect(draft.ref) { editor.closeCard(null) }
        } else {
            OperationSheet(
                op, draft, state.forecast, editor,
                who = whoEdited?.let { whoText(it, people, Clock.System.now().toEpochMilliseconds()) },
                onOpenRule = { rule ->
                    editor.closeCard(op)
                    openRule(rule)
                },
                onOpenAdjustment = { adjustment ->
                    editor.closeCard(op)
                    editor.openAdjustment(adjustment)
                    openAdjustment()
                },
            )
        }
    }
    if (exporting) {
        ExportDialog(state.forecast, onDismiss = { exporting = false }) { from, to ->
            exporting = false
            files.exportCsv("Planovo-операции-$from-$to.csv", CsvExport.operations(state.forecast, from, to))
        }
    }
    purchaseDraft?.let { draft ->
        if (draft.id != null && budget.purchases.none { it.id == draft.id }) {
            LaunchedEffect(draft.id) { editor.closePurchase() }
        } else if (!wide) {
            // На развороте покупка живёт на правой странице «Покупок»; на других вкладках черновик ждёт.
            PurchaseSheet(draft, state.forecast, editor)
        }
    }
    debtDraft?.let { draft ->
        if (budget.categories.none { it.id == draft.categoryId }) {
            LaunchedEffect(draft.categoryId) { editor.closeDebt() }
        } else {
            DebtSheet(draft, state.forecast, editor)
        }
    }
    categoryDraft?.let { draft ->
        if (budget.categories.none { it.id == draft.id }) {
            LaunchedEffect(draft.id) { editor.closeCategory() }
        } else {
            CategorySheet(draft, budget, editor)
        }
    }
    if (uncheckedOpen) {
        UncheckedSheet(
            ops = state.home.unchecked,
            budget = budget,
            today = state.today,
            onMark = markOp,
            onOpen = { editor.openCard(it) },
            onAllDone = {
                val ops = state.home.unchecked
                editor.closeUnchecked()
                editor.apply("Отмечено как в плане: ${ops.size}", ops.minOfOrNull { it.date }) {
                    editAll(ops) { setStatus(it, OpStatus.FACT) }
                }
            },
            onDismiss = editor::closeUnchecked,
        )
    }
}

/**
 * Страница тетради с заголовком и прокруткой (для «Ещё» и его разделов); «назад» — на полях.
 * [fullWidth] — содержимое во всю ширину листа и само отступает за поля (у него есть пометки на полях).
 */
@Composable
fun ScrollPage(
    wide: Boolean,
    title: String,
    onBack: (() -> Unit)? = null,
    fullWidth: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    PaperColumn(maxWidth = if (wide) 1000.dp else 720.dp) {
        ScreenTitle(title, onBack = onBack)
        Column(
            (if (fullWidth) Modifier else Modifier.sheetText()).padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/** Правая страница «Ещё» на Fold, пока раздел не выбран: подсказка от руки карандашом. */
@Composable
private fun MoreHint() {
    PaperColumn {
        Text(
            "Выберите раздел слева — он откроется здесь.",
            style = HandText.note.hand(),
            color = LocalNotebook.current.pencil,
            modifier = Modifier.sheetText().padding(top = 72.dp),
        )
    }
}

@Composable
fun Placeholder(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

/** «2026-10» → месяц; null — не похоже. */
private fun parseYearMonth(text: String): YearMonth? {
    val parts = text.split('-')
    val y = parts.getOrNull(0)?.toIntOrNull() ?: return null
    val m = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    return YearMonth(y, m)
}

/** «Это пример» (этап 20): над вкладками, пока открыта демо-семья; «Начать свой» — первый экран без примера. */
@Composable
private fun DemoBanner(onStartOwn: () -> Unit) {
    val n = com.akenory.planovo.ui.theme.LocalNotebook.current
    Row(
        Modifier.fillMaxWidth().background(n.highlight).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Это пример: Паша и Аня. Правьте смело.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        com.akenory.planovo.ui.components.PenButton(onClick = onStartOwn) { Text("Начать свой") }
    }
}
