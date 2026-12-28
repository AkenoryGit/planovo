package com.akenory.planovo

import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.edit.takeFromCushion
import com.akenory.planovo.core.edit.reachRank
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.sync.snapshot
import kotlinx.datetime.toInstant
import com.akenory.planovo.ui.DevicePrefs
import com.akenory.planovo.ui.more.SettingsActions
import com.akenory.planovo.ui.more.SettingsContent
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.addPurchase
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.calc.advices
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.buyPurchase
import com.akenory.planovo.core.edit.planPurchase
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.ui.home.BalanceChartCard
import com.akenory.planovo.ui.home.ChartRange
import com.akenory.planovo.ui.more.AdjustmentContent
import com.akenory.planovo.ui.more.AdjustmentDraft
import com.akenory.planovo.ui.more.MonthReportContent
import com.akenory.planovo.ui.plan.PurchaseDraft
import com.akenory.planovo.ui.plan.PurchaseEditorContent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.unchecked
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.calc.home
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.calc.months
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.ui.AppState
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.edit.CardDraft
import com.akenory.planovo.ui.edit.EditStore
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.edit.OperationCardContent
import com.akenory.planovo.ui.edit.QuickAddContent
import com.akenory.planovo.ui.edit.QuickAddDraft
import com.akenory.planovo.ui.edit.CategoryDraft
import com.akenory.planovo.ui.more.CategoriesContent
import com.akenory.planovo.ui.more.CategoryEditorContent
import com.akenory.planovo.ui.plan.PlanScreen
import com.akenory.planovo.ui.plan.RuleDraft
import com.akenory.planovo.ui.feed.FeedScreen
import com.akenory.planovo.ui.feed.buildFeed
import com.akenory.planovo.ui.feed.rememberFeedNav
import com.akenory.planovo.ui.home.HomeScreen
import com.akenory.planovo.ui.theme.PlanovoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.SheetPaper
import androidx.compose.foundation.layout.fillMaxSize
import com.akenory.planovo.ui.edit.CategoryPickerContent
import com.akenory.planovo.core.model.SectionKind
import androidx.compose.foundation.layout.Box
import com.akenory.planovo.ui.components.Spread
import com.akenory.planovo.ui.more.ReportsContent
import com.akenory.planovo.ui.ScrollPage
import com.akenory.planovo.ui.more.CategoryMonthContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import com.akenory.planovo.core.model.stats
import com.akenory.planovo.core.calc.monthResults
import com.akenory.planovo.ui.feed.FeedSearch
import com.akenory.planovo.ui.home.MonthResultsContent
import com.akenory.planovo.ui.home.ReviewActions
import com.akenory.planovo.ui.home.ReviewContent
import com.akenory.planovo.ui.more.CardInput
import com.akenory.planovo.core.calc.CardSum
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.frequentCategories
import com.akenory.planovo.core.edit.checkNow
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberStillPaper
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.ui.components.NotebookTabRail
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight

/** Подпись версии внизу «Ещё» — как в приложении. */
private val APP_VERSION = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

/**
 * Снимки экранов на данных Дмитрия на 08.10.2026 — чтобы посмотреть на экраны без телефона.
 * Сборка кладёт PNG в ветку ci-screens. Узкий экран ≈ внешний экран Fold, широкий ≈ развёрнутый.
 * Высота с запасом, чтобы в снимок попала вся страница.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")) { "нет эталонного файла" }.readText(),
    ).withBuiltInCalendar()
    private val forecast = Forecast(budget, today = LocalDate(2026, 10, 8))
    private val months = forecast.months().map { forecast.monthSummary(it) }
    private val state = AppState.Ready(forecast, forecast.home(), months, buildFeed(forecast, months))

    /** Правки в снимках никуда не пишутся. */
    private val editor = Editor(
        scope = CoroutineScope(Dispatchers.Unconfined),
        repository = object : EditStore {
            override suspend fun load(): Budget = budget
            override suspend fun apply(change: Change): Change = change
        },
        today = { forecast.today },
        onError = {},
    )

    private fun op(category: String, date: String, f: Forecast = forecast): Operation {
        val id = budget.categories.single { it.name == category }.id
        return f.operations.first { it.categoryId == id && it.date == LocalDate.parse(date) }
    }

    /**
     * Снимок [name] в build/screens; заодно — ни одно слово на экране не разорвано посередине.
     * [fontScale] — размер шрифта в настройках телефона (2f — 200 %).
     */
    private fun shot(
        name: String,
        dark: Boolean = false,
        hide: Boolean = false,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val density = Density(LocalDensity.current.density, fontScale)
            // Шрифт телефона — снаружи темы: от него зависят рукописные стили (растут не больше 130 %).
            CompositionLocalProvider(LocalDensity provides density) {
                PlanovoTheme(dark = dark) {
                    CompositionLocalProvider(LocalHideAmounts provides hide) {
                        Surface(color = MaterialTheme.colorScheme.background) { content() }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        // Превью последствия считается в фоне — даём ему закончиться.
        Thread.sleep(300)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val root = compose.activity.window.decorView.rootView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val broken = compose.brokenWords()
        assertTrue("$name: слова рвутся посередине — $broken", broken.isEmpty())
    }

    @Composable
    private fun Home(wide: Boolean, hide: Boolean = false) = HomeScreen(
        budget = budget,
        home = state.home,
        wide = wide,
        hideAmounts = hide,
        onToggleHide = {},
        onOpenDate = {},
        onAdjust = {},
        forecast = forecast,
        chartRange = ChartRange.M6,
    )

    @Composable
    private fun Feed(wide: Boolean, month: Boolean, jumpTo: LocalDate? = null, select: List<Operation> = emptyList()) {
        val nav = rememberFeedNav(state.feed, state.today)
        if (jumpTo != null) LaunchedEffect(Unit) { nav.jumpTo(jumpTo) }
        if (select.isNotEmpty()) LaunchedEffect(Unit) { select.forEach { nav.toggleSelection(OpRef.of(it)) } }
        FeedScreen(state = state, nav = nav, wide = wide, monthView = month, onMonthView = {}, editor = editor)
    }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun homeNarrow() = shot("1-home-narrow") { Home(wide = false) }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun homeNarrowDark() = shot("2-home-narrow-dark", dark = true) { Home(wide = false) }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun homeHidden() = shot("3-home-hidden", hide = true) { Home(wide = false, hide = true) }

    @Test
    @Config(qualifiers = "w840dp-h1300dp-xhdpi")
    fun homeWide() = shot("4-home-wide") { Home(wide = true) }

    @Test
    @Config(qualifiers = "w400dp-h1400dp-xxhdpi")
    fun feedNarrow() = shot("5-feed-narrow") { Feed(wide = false, month = false) }

    @Test
    @Config(qualifiers = "w400dp-h1400dp-xxhdpi")
    fun feedNarrowDark() = shot("6-feed-narrow-dark", dark = true) { Feed(wide = false, month = false) }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun feedJumpToBottom() = shot("5b-feed-jump-bottom") { Feed(wide = false, month = false, jumpTo = LocalDate(2027, 2, 9)) }

    @Test
    @Config(qualifiers = "w840dp-h1000dp-xhdpi")
    fun feedWide() = shot("7-feed-wide") { Feed(wide = true, month = false) }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun monthNarrow() = shot("8-month-narrow") { Feed(wide = false, month = true) }

    @Test
    @Config(qualifiers = "w840dp-h1000dp-xhdpi")
    fun monthWide() = shot("9-month-wide") { Feed(wide = true, month = true) }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xxhdpi")
    fun quickAdd() = shot("10-quick-add") {
        Sheet {
            val food = budget.categories.single { it.name == "Еда домой" }.id
            QuickAddContent(
                draft = QuickAddDraft(amount = "350+120", categoryId = food, note = "кофе и булочка"),
                forecast = forecast,
                onChange = {},
                onSave = {},
            )
        }
    }

    /** Платёж есть в плане на завтра (этап 25): «+» спрашивает, он ли это, и берёт сумму по факту. */
    @Composable
    private fun PlannedPayment() = Sheet {
        QuickAddContent(
            draft = QuickAddDraft(amount = "6480", categoryId = cat("Квартплата")),
            forecast = forecast, onChange = {}, onSave = {}, onStatement = {},
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xxhdpi")
    fun quickAddPlanned() = shot("10b-quick-add-planned") { PlannedPayment() }

    @Test
    @Config(qualifiers = "w400dp-h1400dp-xxhdpi")
    fun quickAddPlannedFont200() = shot("10c-font200-quick-add-planned", fontScale = 2f) { PlannedPayment() }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun cardRule() = shot("11-card-rule") {
        Sheet {
            val credit = op("Кредит на мебель (Паша)", "2026-10-09")
            OperationCardContent(credit, CardDraft(OpRef.of(credit)), forecast, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun cardAmount() = shot("12-card-amount") {
        Sheet {
            val credit = op("Кредит на мебель (Паша)", "2026-10-09")
            OperationCardContent(credit, CardDraft(OpRef.of(credit), amount = "30000"), forecast, editor)
        }
    }

    /** «Разбор» (этап 25): три дня без отметок — платежи списком с галочками, повседневное — плитка на статью. */
    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun review() = shot("13-review") { Page { Review(LocalDate(2026, 10, 12)) } }

    @Composable
    private fun Review(day: LocalDate, b: Budget = budget) = ReviewContent(Forecast(b, today = day), ReviewActions(statement = {}))

    @Test
    @Config(qualifiers = "w400dp-h1000dp-xxhdpi")
    fun feedSelection() = shot("14-feed-selection") {
        Feed(wide = false, month = false, select = listOf(op("Квартплата", "2026-10-09"), op("Кредит на ремонт (Паша)", "2026-10-09")))
    }

    private fun creditRule() = budget.rules.single { budget.category(it.categoryId).name == "Кредит на мебель (Паша)" }

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun plan() = shot("15-plan") { PlanScreen(forecast, wide = false, draft = null, editor = editor) }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun ruleEditor() = shot("16-rule-editor") {
        PlanScreen(forecast, wide = false, draft = RuleDraft.of(creditRule(), budget), editor = editor)
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp-xxhdpi")
    fun ruleNew() = shot("17-rule-new") {
        PlanScreen(forecast, wide = false, draft = RuleDraft.new(forecast.today), editor = editor)
    }

    @Test
    @Config(qualifiers = "w840dp-h1300dp-xhdpi")
    fun planWide() = shot("18-plan-wide") {
        PlanScreen(forecast, wide = true, draft = RuleDraft.of(creditRule(), budget), editor = editor)
    }

    @Test
    @Config(qualifiers = "w400dp-h3600dp-xxhdpi")
    fun categories() = shot("19-categories") {
        Page {
            CategoriesContent(budget, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun categoryEditor() = shot("20-category-editor") {
        Sheet {
            val food = budget.categories.single { it.name == "Еда домой" }
            CategoryEditorContent(CategoryDraft(food.id, food.name, "local_cafe", null), budget, editor)
        }
    }

    // ——— Этап 6 ———

    private fun cat(name: String) = budget.categories.single { it.name == name }.id

    /** Бюджет с покупками: три «Хочу», одна в плане, одна куплена; корректировка 07.10. */
    private val stage6: Budget by lazy {
        var b = budget
        fun add(title: String, rub: Long, category: String, priority: Int, desired: LocalDate? = null): Long {
            b = b.apply(b.addPurchase(Purchase(0, title, Money.rub(rub), cat(category), priority, desiredDate = desired)))
            return b.purchases.last().id
        }
        add("Зимняя резина", 30_000, "Авто: ремонт и покупки", 2)
        add("Ноутбук Марине", 90_000, "Вещи (крупное)", 3)
        add("Отпуск на море", 300_000, "Отпуск и поездки", 4)
        val school = add("Школьная форма", 15_000, "Школа", 1, desired = LocalDate(2027, 8, 1))
        b = b.apply(b.planPurchase(school, LocalDate(2027, 8, 15)))
        val kettle = add("Чайник", 3_500, "Вещи (крупное)", 3)
        b = b.apply(b.buyPurchase(kettle, LocalDate(2026, 10, 8)))
        b = b.apply(Forecast(b, LocalDate(2026, 10, 8)).adjust(LocalDate(2026, 10, 7), Money.rub(-200_500), "сверка с банками"))
        b
    }
    private val stage6Forecast by lazy { Forecast(stage6, today = LocalDate(2026, 10, 8)) }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun purchases() = shot("21-purchases") {
        PlanScreen(stage6Forecast, wide = false, draft = null, editor = editor, purchases = true)
    }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun purchaseEditor() = shot("22-purchase-editor") {
        Sheet {
            val p = stage6.purchases.first()
            PurchaseEditorContent(PurchaseDraft.of(p), stage6Forecast, editor)
        }
    }

    /** Сверка «сейчас» (этап 25): две карты и кредитка, один сегодняшний платёж уже прошёл. */
    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun adjustment() = shot("23-adjustment") { WidePage { AdjustmentContent(stage6Forecast, cardsDraft, editor) } }

    private val cardsDraft = AdjustmentDraft(
        LocalDate(2026, 10, 8),
        cards = listOf(
            CardInput("Карта Паши", "12 340"),
            CardInput("Карта Ани", "4 810,50"),
            CardInput("Кредитка", "110 400", limit = "300 000"),
        ),
    )

    @Test
    @Config(qualifiers = "w400dp-h3200dp-xxhdpi")
    fun adjustmentCardsFont200() = shot("23b-font200-adjustment", fontScale = 2f) { WidePage { AdjustmentContent(stage6Forecast, cardsDraft, editor) } }

    /** Сверка на конец другого дня — одной суммой, как раньше. */
    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun adjustmentPast() = shot("23c-adjustment-past") {
        WidePage { AdjustmentContent(stage6Forecast, AdjustmentDraft(LocalDate(2026, 10, 7), negative = true, amount = "172 450"), editor) }
    }

    @Test
    @Config(qualifiers = "w400dp-h4200dp-xxhdpi")
    fun reportMonth() = shot("24-report-month") {
        Page {
            MonthReportContent(stage6Forecast, YearMonth(2026, 10), wide = false, onOpenRule = {})
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun cardAdjustment() = shot("25-card-adjustment") {
        Sheet {
            val adj = stage6Forecast.operations.first { it.source == OperationSource.ADJUSTMENT }
            OperationCardContent(adj, CardDraft(OpRef.of(adj)), stage6Forecast, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun chartYear() = shot("26-chart-year") {
        PaperColumn { Column(Modifier.sheetText().padding(vertical = 16.dp)) { BalanceChartCard(stage6Forecast, ChartRange.Y1, onRange = {}, onOpenDate = {}) } }
    }

    // ——— Этап 7 ———

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun settings() = shot("27-settings") {
        Page {
            SettingsContent(
                budget = budget,
                draft = null,
                device = DevicePrefs(
                    reminders = ReminderKind.entries.associateWith { it != ReminderKind.CHECK_BANK },
                    backupFolder = "content://папка",
                    lastAutoBackup = 1_791_400_000_000L,
                ),
                editor = editor,
                actions = SettingsActions(notificationsAllowed = false, folderName = "Planovo", version = "0.6.0"),
            )
        }
    }

    // ——— Этап 8: заработок, шрифт 200 %, тёмная тема, иконка ———

    /** Шторка как в приложении: лист бумаги в клетку (без полей — их добавят шаги 6–7). */
    @Composable
    private fun Sheet(content: @Composable () -> Unit) {
        SheetPaper(Modifier.fillMaxSize()) { content() }
    }

    /** Страница «Ещё» как в приложении: лист в клетку, текст правее полей. */
    @Composable
    private fun Page(content: @Composable () -> Unit) {
        PaperColumn {
            Column(Modifier.sheetText().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
        }
    }

    /** Страница во всю ширину листа: содержимое само отступает за поля (у него пометки на полях). */
    @Composable
    private fun WidePage(content: @Composable () -> Unit) {
        PaperColumn {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
        }
    }

    @Composable
    private fun More(selected: com.akenory.planovo.ui.MorePage? = null) = com.akenory.planovo.ui.MoreScreen(
        budget = budget,
        copies = emptyList(),
        files = com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}),
        onRestoreCopy = {},
        onOpenAdjustment = {},
        onOpenReports = {},
        onOpenCategories = {},
        widthDp = 400,
        version = APP_VERSION,
        selected = selected,
    )

    @Test
    @Config(qualifiers = "w400dp-h1600dp-xxhdpi")
    fun more() = shot("29-more") {
        Page {
            com.akenory.planovo.ui.MoreScreen(
                budget = budget,
                copies = emptyList(),
                files = com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}),
                onRestoreCopy = {},
                onOpenAdjustment = {},
                onOpenReports = {},
                onOpenCategories = {},
                widthDp = 400,
                version = APP_VERSION,
            )
        }
    }

    // Шрифт 200 %: суммы не обрезаются и не наезжают на текст.

    @Test
    @Config(qualifiers = "w400dp-h3200dp-xxhdpi")
    fun homeFont200() = shot("30-font200-home", fontScale = 2f) { Home(wide = false) }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun feedFont200() = shot("31-font200-feed", fontScale = 2f) { Feed(wide = false, month = false) }

    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun cardFont200() = shot("32-font200-card", fontScale = 2f) {
        Sheet {
            val credit = op("Кредит на мебель (Паша)", "2026-10-09")
            OperationCardContent(credit, CardDraft(OpRef.of(credit)), forecast, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h4400dp-xxhdpi")
    fun planFont200() = shot("33-font200-plan", fontScale = 2f) { PlanScreen(forecast, wide = false, draft = null, editor = editor) }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xxhdpi")
    fun quickAddFont200() = shot("34-font200-quick-add", fontScale = 2f) {
        Sheet {
            val food = budget.categories.single { it.name == "Еда домой" }.id
            QuickAddContent(
                draft = QuickAddDraft(amount = "350+120", categoryId = food, note = "кофе и булочка"),
                forecast = forecast,
                onChange = {},
                onSave = {},
            )
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h6000dp-xxhdpi")
    fun reportFont200() = shot("35-font200-report", fontScale = 2f) {
        Page { MonthReportContent(stage6Forecast, YearMonth(2026, 10), wide = false, onOpenRule = {}) }
    }

    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun purchasesFont200() = shot("36-font200-purchases", fontScale = 2f) {
        PlanScreen(stage6Forecast, wide = false, draft = null, editor = editor, purchases = true)
    }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun monthFont200() = shot("37-font200-month", fontScale = 2f) { Feed(wide = false, month = true) }

    // Тёмная тема на остальных экранах.

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun planDark() = shot("40-dark-plan", dark = true) { PlanScreen(forecast, wide = false, draft = null, editor = editor) }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun ruleEditorDark() = shot("41-dark-rule-editor", dark = true) {
        PlanScreen(forecast, wide = false, draft = RuleDraft.of(creditRule(), budget), editor = editor)
    }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun purchasesDark() = shot("42-dark-purchases", dark = true) {
        PlanScreen(stage6Forecast, wide = false, draft = null, editor = editor, purchases = true)
    }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun adjustmentDark() = shot("43-dark-adjustment", dark = true) {
        WidePage { AdjustmentContent(stage6Forecast, cardsDraft, editor) }
    }

    @Test
    @Config(qualifiers = "w400dp-h4200dp-xxhdpi")
    fun reportDark() = shot("44-dark-report", dark = true) {
        Page { MonthReportContent(stage6Forecast, YearMonth(2026, 10), wide = false, onOpenRule = {}) }
    }

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun settingsDark() = shot("45-dark-settings", dark = true) {
        Page {
            SettingsContent(
                budget = budget,
                draft = null,
                device = DevicePrefs(backupFolder = "content://папка", lastAutoBackup = 1_791_400_000_000L),
                editor = editor,
                actions = SettingsActions(folderName = "Planovo", version = "0.7.0"),
            )
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xxhdpi")
    fun quickAddDark() = shot("46-dark-quick-add", dark = true) {
        Sheet {
            val food = budget.categories.single { it.name == "Еда домой" }.id
            QuickAddContent(draft = QuickAddDraft(amount = "350", categoryId = food), forecast = forecast, onChange = {}, onSave = {})
        }
    }

    /**
     * Шторка «+» на экране телефона при шрифте 130 % (замечание Дмитрия к 0.8.0): сумма — прямо над клавиатурой,
     * что сохранится — прямо над «Сохранить», верх листа прокручивается.
     */
    @Test
    @Config(qualifiers = "w400dp-h880dp-xxhdpi")
    fun quickAddFont130() = shot("89-font130-quick-add", fontScale = 1.3f) {
        Sheet {
            val food = budget.categories.single { it.name == "Еда домой" }.id
            QuickAddContent(draft = QuickAddDraft(amount = "450", categoryId = food), forecast = forecast, onChange = {}, onSave = {})
        }
    }

    /** Новая трата без статьи — над «Сохранить» подсказка. */
    @Test
    @Config(qualifiers = "w400dp-h880dp-xxhdpi")
    fun quickAddEmpty() = shot("90-quick-add-empty", fontScale = 1.3f) {
        Sheet { QuickAddContent(draft = QuickAddDraft(), forecast = forecast, onChange = {}, onSave = {}) }
    }

    // ——— 0.8.2: замечания Дмитрия — поля правой страницы, закладки, зачёркивание маркером ———

    /** Пропущенные операции в ленте — зачёркнуты красным маркером от руки (название и сумма). */
    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun skipped() = shot("92-skipped") { SkippedFeed() }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun skippedDark() = shot("92b-skipped-dark", dark = true) { SkippedFeed() }

    @Composable
    private fun SkippedFeed() {
        var b = budget
        for (name in listOf("Кредит на ремонт (Паша)", "Кредит Ани 24,5%")) {
            val o = op(name, "2026-10-09", Forecast(b, today = forecast.today))
            b = b.apply(b.setStatus(o, OpStatus.SKIPPED))
        }
        val f = Forecast(b, today = forecast.today)
        val m = f.months().map { f.monthSummary(it) }
        val s = AppState.Ready(f, f.home(), m, buildFeed(f, m))
        val nav = rememberFeedNav(s.feed, s.today)
        FeedScreen(state = s, nav = nav, wide = false, monthView = false, onMonthView = {}, editor = editor)
    }

    /** Развёрнутый Fold как в приложении: закладки слева, разворот; у правой страницы поля справа. */
    @Composable
    private fun Fold(tab: String, content: @Composable () -> Unit) {
        Row(Modifier.fillMaxSize()) {
            NotebookTabRail(listOf("Сегодня", "Лента", "План", "Ещё"), tab, title = { it }, onSelect = {})
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h750dp-xhdpi")
    fun foldToday() = shot("93-fold-today") { Fold("Сегодня") { Home(wide = true) } }

    @Test
    @Config(qualifiers = "w840dp-h750dp-xhdpi")
    fun foldFeedDark() = shot("94-fold-feed-dark", dark = true) { Fold("Лента") { Feed(wide = true, month = false) } }

    @Test
    @Config(qualifiers = "w840dp-h750dp-xhdpi")
    fun foldPlan() = shot("95-fold-plan") {
        Fold("План") { PlanScreen(forecast, wide = true, draft = RuleDraft.of(creditRule(), budget), editor = editor) }
    }

    @Test
    @Config(qualifiers = "w840dp-h750dp-xhdpi")
    fun foldMore() = shot("96-fold-more") {
        Fold("Ещё") {
            Spread(
                left = { ScrollPage(wide = true, title = "Ещё") { More(selected = com.akenory.planovo.ui.MorePage.ADJUSTMENT) } },
                right = {
                    ScrollPage(wide = true, title = "Сверка с банком", onBack = {}, fullWidth = true) {
                        AdjustmentContent(stage6Forecast, cardsDraft, editor)
                    }
                },
            )
        }
    }

    /** Правка суммы в карточке при шрифте 130 %: клавиатура под суммой, последствие над «Сохранить». */
    @Test
    @Config(qualifiers = "w400dp-h880dp-xxhdpi")
    fun cardAmountFont130() = shot("91-font130-card-amount", fontScale = 1.3f) {
        Sheet {
            val credit = op("Кредит на мебель (Паша)", "2026-10-09")
            OperationCardContent(credit, CardDraft(OpRef.of(credit), amount = "30000"), forecast, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun cardDark() = shot("47-dark-card", dark = true) {
        Sheet {
            val credit = op("Кредит на мебель (Паша)", "2026-10-09")
            OperationCardContent(credit, CardDraft(OpRef.of(credit)), forecast, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h3600dp-xxhdpi")
    fun categoriesDark() = shot("48-dark-categories", dark = true) { Page { CategoriesContent(budget, editor) } }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun monthDark() = shot("49-dark-month", dark = true) { Feed(wide = false, month = true) }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun chartDark() = shot("49b-dark-chart", dark = true) {
        PaperColumn { Column(Modifier.sheetText().padding(vertical = 16.dp)) { BalanceChartCard(stage6Forecast, ChartRange.Y1, onRange = {}, onOpenDate = {}) } }
    }

    // ——— Редизайн «Тетрадь», шаг 2: бумага и «от руки» ———

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun samples() = shot("51-samples") { NotebookSamples() }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun samplesDark() = shot("52-samples-dark", dark = true) { NotebookSamples() }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun samplesFont200() = shot("53-samples-font200", fontScale = 2f) { NotebookSamples() }

    /** Лента прокручена: клетка уехала вместе со строками, под закреплённой шапкой месяца она продолжается. */
    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun feedScrolled() = shot("55-feed-scrolled") { Feed(wide = false, month = false, jumpTo = LocalDate(2026, 10, 20)) }

    // ——— Шаг 3: общие элементы ———

    @Test
    @Config(qualifiers = "w400dp-h2200dp-xxhdpi")
    fun controls() = shot("56-controls") { ControlsSamples() }

    @Test
    @Config(qualifiers = "w400dp-h2200dp-xxhdpi")
    fun controlsDark() = shot("57-controls-dark", dark = true) { ControlsSamples() }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun controlsFont200() = shot("58-controls-font200", fontScale = 2f) { ControlsSamples() }

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun frame() = shot("59-frame") { FrameSample() }

    @Test
    @Config(qualifiers = "w400dp-h800dp-xxhdpi")
    fun frameDark() = shot("59b-frame-dark", dark = true) { FrameSample() }

    @Test
    @Config(qualifiers = "w840dp-h700dp-xhdpi")
    fun frameWide() = shot("60-frame-wide") { FrameSample(wide = true) }

    // ——— Шаг 4: главная по макету C ———

    @Test
    @Config(qualifiers = "w840dp-h1300dp-xhdpi")
    fun homeWideDark() = shot("61-home-wide-dark", dark = true) { Home(wide = true) }

    // ——— Шаг 6: ввод и карточка ———

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun categoryPicker() = shot("62-category-picker") {
        Box(Modifier.fillMaxSize().padding(16.dp)) {
            CategoryPickerContent(budget, SectionKind.EXPENSE, onPick = { _, _ -> }, modifier = Modifier.fillMaxSize())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun categoryPickerDark() = shot("63-category-picker-dark", dark = true) {
        Box(Modifier.fillMaxSize().padding(16.dp)) {
            CategoryPickerContent(budget, SectionKind.EXPENSE, onPick = { _, _ -> }, modifier = Modifier.fillMaxSize())
        }
    }

    // ——— Тетрадь, шаг 10: настройки, первый запуск, «что в файле» ———

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun firstRun() = shot("85-first-run") {
        com.akenory.planovo.ui.FirstRunScreen(files = com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}), onStart = {}, onDemo = {})
    }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun firstRunDark() = shot("86-dark-first-run", dark = true) {
        com.akenory.planovo.ui.FirstRunScreen(files = com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}), onStart = {}, onDemo = {})
    }

    /** «Что в файле» перед загрузкой — содержимое окна-листочка. */
    @Test
    @Config(qualifiers = "w400dp-h1100dp-xxhdpi")
    fun loadSummary() = shot("87-load-summary") {
        val n = com.akenory.planovo.ui.theme.LocalNotebook.current
        Box(Modifier.fillMaxSize().padding(16.dp)) {
            Column(
                Modifier.fillMaxWidth().background(n.sheet, androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .border(1.5.dp, n.ink, androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                androidx.compose.material3.Text("Загрузить данные?", style = MaterialTheme.typography.headlineSmall, color = n.ink)
                com.akenory.planovo.ui.LoadSummary(
                    com.akenory.planovo.ui.PendingLoad(
                        title = "Финансы по дням.planovo.json",
                        createdAt = null,
                        source = "таблица «Финансы по дням»",
                        budget = budget,
                        reason = com.akenory.planovo.core.io.CopyReason.LOAD_FILE,
                        current = stage6.stats,
                    ),
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h5200dp-xxhdpi")
    fun settingsFont200() = shot("88-font200-settings", fontScale = 2f) {
        Page {
            SettingsContent(
                budget = budget,
                draft = null,
                device = DevicePrefs(backupFolder = "content://папка", lastAutoBackup = 1_791_400_000_000L),
                editor = editor,
                actions = SettingsActions(notificationsAllowed = false, folderName = "Planovo", version = "0.8.0"),
            )
        }
    }

    // ——— Тетрадь, шаг 9: категории и заработок ———

    @Test
    @Config(qualifiers = "w400dp-h7200dp-xxhdpi")
    fun categoriesFont200() = shot("75-font200-categories", fontScale = 2f) { Page { CategoriesContent(budget, editor) } }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun categoryEditorDark() = shot("76-dark-category-editor", dark = true) {
        Sheet {
            val food = budget.categories.single { it.name == "Еда домой" }
            CategoryEditorContent(CategoryDraft(food.id, food.name, "local_cafe", null), budget, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun categoryEditorFont200() = shot("77-font200-category-editor", fontScale = 2f) {
        Sheet {
            val food = budget.categories.single { it.name == "Еда домой" }
            CategoryEditorContent(CategoryDraft(food.id, food.name, "local_cafe", null), budget, editor)
        }
    }

    // ——— Тетрадь, шаг 8: «Ещё», корректировка, отчёты ———

    @Test
    @Config(qualifiers = "w400dp-h2200dp-xxhdpi")
    fun reports() = shot("67-reports") { Page { ReportsContent(budget, months, wide = false) } }

    @Test
    @Config(qualifiers = "w400dp-h2200dp-xxhdpi")
    fun reportsDark() = shot("68-dark-reports", dark = true) { Page { ReportsContent(budget, months, wide = false) } }

    @Test
    @Config(qualifiers = "w400dp-h4400dp-xxhdpi")
    fun reportsFont200() = shot("69-font200-reports", fontScale = 2f) { Page { ReportsContent(budget, months, wide = false) } }

    @Test
    @Config(qualifiers = "w400dp-h1600dp-xxhdpi")
    fun moreDark() = shot("70-dark-more", dark = true) { Page { More() } }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun moreFont200() = shot("71-font200-more", fontScale = 2f) { Page { More() } }

    @Test
    @Config(qualifiers = "w400dp-h3600dp-xxhdpi")
    fun adjustmentPastFont200() = shot("72-font200-adjustment-past", fontScale = 2f) {
        WidePage { AdjustmentContent(stage6Forecast, AdjustmentDraft(LocalDate(2026, 10, 7), negative = true, amount = "172 450"), editor) }
    }

    /** Развёрнутый Fold: оглавление «Ещё» слева, открытые «Отчёты» справа. */
    @Test
    @Config(qualifiers = "w840dp-h1300dp-xhdpi")
    fun moreWide() = shot("73-more-wide") {
        Spread(
            left = { ScrollPage(wide = true, title = "Ещё") { More(selected = com.akenory.planovo.ui.MorePage.REPORTS) } },
            right = { ScrollPage(wide = true, title = "Отчёты", onBack = {}) { ReportsContent(budget, months, wide = true) } },
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp-xxhdpi")
    fun categoryMonth() = shot("74-category-month") {
        Sheet {
            val food = cat("Еда домой")
            val month = YearMonth(2026, 10)
            CategoryMonthContent(
                stage6Forecast, month, food,
                ops = stage6Forecast.operations.filter { it.categoryId == food && it.date in month },
                rules = stage6.rules.filter { it.categoryId == food },
                onOpenRule = {},
            )
        }
    }

    // ——— Тетрадь, шаг 7: «План» ———

    @Test
    @Config(qualifiers = "w840dp-h1300dp-xhdpi")
    fun purchasesWide() = shot("64-plan-purchases-wide") {
        PlanScreen(
            stage6Forecast, wide = true, draft = null, editor = editor, purchases = true,
            purchaseDraft = PurchaseDraft.of(stage6.purchases.first()),
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h3200dp-xxhdpi")
    fun ruleEditorFont200() = shot("65-font200-rule-editor", fontScale = 2f) {
        PlanScreen(forecast, wide = false, draft = RuleDraft.of(creditRule(), budget), editor = editor)
    }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun purchaseEditorDark() = shot("66-dark-purchase-editor", dark = true) {
        Sheet { PurchaseEditorContent(PurchaseDraft.of(stage6.purchases.first()), stage6Forecast, editor) }
    }

    // ——— Этап 11: «Ещё» → «Семья» ———

    private val familyNow = 1_791_812_520_000L // 12.10.2026 12:42 UTC
    private val dimaAccount = com.akenory.planovo.core.wire.AccountInfo(1, "dima@example.ru", "Дима", apple = false, family = 7)
    private val inFamily = com.akenory.planovo.ui.more.FamilyUi(
        account = dimaAccount,
        link = com.akenory.planovo.core.sync.FamilyLink(7, 1),
        family = com.akenory.planovo.core.wire.FamilyInfo(
            7,
            head = 41,
            members = listOf(
                com.akenory.planovo.core.wire.Member(1, "Дима", owner = true),
                com.akenory.planovo.core.wire.Member(2, "Марина", owner = false),
            ),
        ),
        status = com.akenory.planovo.ui.more.SyncStatus(lastOk = familyNow - 5 * 60_000),
        pending = 2,
        invite = com.akenory.planovo.core.wire.InviteInfo("482193", "https://planovo-app.ru/join/482193", "2026-10-13T12:42:00Z"),
    )

    @Composable
    private fun FamilyPage(ui: com.akenory.planovo.ui.more.FamilyUi, canCreate: Boolean = true) =
        ScrollPage(wide = false, title = "Семья", onBack = {}) {
            com.akenory.planovo.ui.more.FamilyContent(ui, com.akenory.planovo.ui.more.FamilyActions(), now = familyNow, canCreate = canCreate)
        }

    @Test
    @Config(qualifiers = "w400dp-h1100dp-xxhdpi")
    fun familySignIn() = shot("97-family-sign-in") {
        FamilyPage(com.akenory.planovo.ui.more.FamilyUi(draft = com.akenory.planovo.ui.more.SignInDraft(email = "dima@example.ru")))
    }

    @Test
    @Config(qualifiers = "w400dp-h1100dp-xxhdpi")
    fun familyCode() = shot("98-family-code") {
        FamilyPage(
            com.akenory.planovo.ui.more.FamilyUi(
                draft = com.akenory.planovo.ui.more.SignInDraft(email = "dima@example.ru", codeSent = true, code = "4821", name = "Дима"),
            ),
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun familyNoFamily() = shot("99-family-no-family") {
        FamilyPage(com.akenory.planovo.ui.more.FamilyUi(account = dimaAccount.copy(family = null), inviteCode = "4821"))
    }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun familyInFamily() = shot("100-family-in-family") { FamilyPage(inFamily) }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun familyDark() = shot("101-dark-family", dark = true) {
        FamilyPage(inFamily.copy(status = com.akenory.planovo.ui.more.SyncStatus(problem = "Нет связи — правки подождут в телефоне", offline = true)))
    }

    @Test
    @Config(qualifiers = "w400dp-h3600dp-xxhdpi")
    fun familyFont200() = shot("102-font200-family", fontScale = 2f) { FamilyPage(inFamily) }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun familySignedOutInFamily() = shot("103-family-signed-out") {
        FamilyPage(
            com.akenory.planovo.ui.more.FamilyUi(
                link = com.akenory.planovo.core.sync.FamilyLink(7, 1),
                draft = com.akenory.planovo.ui.more.SignInDraft(email = "dima@example.ru"),
                error = "Слишком часто — попробуйте через 40 секунд",
            ),
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun familyElsewhere() = shot("104-family-load") {
        FamilyPage(inFamily.copy(link = null, invite = null), canCreate = false)
    }

    @Test
    @Config(qualifiers = "w400dp-h1100dp-xxhdpi")
    fun firstRunWithFamily() = shot("105-first-run-family") {
        com.akenory.planovo.ui.FirstRunScreen(com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}), onStart = {}, onDemo = {}, onFamily = {})
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp-xxhdpi")
    fun moreWithFamily() = shot("106-more-family") {
        Page {
            com.akenory.planovo.ui.MoreScreen(
                budget = budget,
                copies = emptyList(),
                files = com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}),
                onRestoreCopy = {},
                onOpenAdjustment = {},
                onOpenReports = {},
                onOpenCategories = {},
                widthDp = 400,
                version = APP_VERSION,
                onOpenFamily = {},
                familyHint = inFamily.hint,
            )
        }
    }

    /** Шаг 11.2: телефон в семье — в уведомлениях есть «Крупные траты партнёра» (по умолчанию выключено). */
    @Test
    @Config(qualifiers = "w400dp-h2800dp-xxhdpi")
    fun settingsInFamily() = shot("107-settings-family") {
        Page {
            SettingsContent(
                budget = budget,
                draft = null,
                device = DevicePrefs(backupFolder = "content://папка", lastAutoBackup = 1_791_400_000_000L),
                editor = editor,
                actions = SettingsActions(folderName = "Planovo", version = "0.10.0", inFamily = true),
            )
        }
    }

    // ——— Шаг 11.3: «История изменений», «Внесено» в карточке ———

    private val people = com.akenory.planovo.ui.more.People(names = mapOf(1L to "Дима", 2L to "Марина"), me = setOf(1L))

    private val historyPage: com.akenory.planovo.ui.HistoryPage by lazy {
        val cat = budget.categories.first { !it.archived && it.parentId == null && budget.kindOf(it.id) == com.akenory.planovo.core.model.SectionKind.EXPENSE }
        val rule = budget.rules.first()
        fun at(day: Int, h: Int, m: Int) = kotlinx.datetime.LocalDateTime(2026, 10, day, h, m).toInstant(kotlinx.datetime.TimeZone.UTC).toEpochMilliseconds()
        var id = 1L
        fun e(author: Long, millis: Long, change: com.akenory.planovo.core.edit.Change) =
            com.akenory.planovo.core.sync.JournalEntry(id++, com.akenory.planovo.core.sync.Hlc(millis, 0, author), author, emptyList(), change)
        val day = LocalDate(2026, 10, 8)
        val entries = listOf(
            e(2, at(8, 14, 5), com.akenory.planovo.core.edit.Change(oneOffs = mapOf(900L to com.akenory.planovo.core.model.OneOff(900, day, Money.rub(12_000), cat.id, com.akenory.planovo.core.model.OpStatus.FACT, note = "плитка")))),
            e(1, at(8, 9, 12), com.akenory.planovo.core.edit.Change(edits = mapOf(com.akenory.planovo.core.edit.EditKey(rule.id, day) to com.akenory.planovo.core.model.OccurrenceEdit(rule.id, day, status = com.akenory.planovo.core.model.OpStatus.FACT)))),
            e(1, at(7, 21, 40), com.akenory.planovo.core.edit.Change(purchases = mapOf(901L to Purchase(901, "Диван", Money.rub(45_000), cat.id, priority = 2)))),
            e(2, at(7, 19, 3), com.akenory.planovo.core.edit.Change(settings = budget.settings.copy(horizonMonths = 36))),
            e(1, at(6, 10, 0), budget.snapshot()),
        )
        com.akenory.planovo.ui.HistoryPage(entries, more = true, loading = false)
    }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun history() = shot("108-history") {
        WidePage { com.akenory.planovo.ui.more.HistoryContent(historyPage, budget, people, inFamily = true, onMore = {}, zone = kotlinx.datetime.TimeZone.UTC) }
    }

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xxhdpi")
    fun historyDark() = shot("109-dark-history", dark = true, hide = true) {
        WidePage { com.akenory.planovo.ui.more.HistoryContent(historyPage, budget, people, inFamily = true, onMore = {}, zone = kotlinx.datetime.TimeZone.UTC) }
    }

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun historyFont200() = shot("110-font200-history", fontScale = 2f) {
        WidePage { com.akenory.planovo.ui.more.HistoryContent(historyPage, budget, people, inFamily = true, onMore = {}, zone = kotlinx.datetime.TimeZone.UTC) }
    }

    @Test
    @Config(qualifiers = "w400dp-h1400dp-xxhdpi")
    fun cardWho() = shot("111-card-who") {
        Sheet {
            val credit = op("Кредит на мебель (Паша)", "2026-10-09")
            OperationCardContent(credit, CardDraft(OpRef.of(credit)), forecast, editor, who = "Дима · изменено: Марина, вчера в 14:05")
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun familyMemberView() = shot("112-family-member") {
        // Марина — не создатель: «Убрать» и «Удалить семью» не видит.
        FamilyPage(
            inFamily.copy(
                account = dimaAccount.copy(id = 2, name = "Марина", email = "marina@example.ru"),
                invite = null,
                pending = 0,
            ),
        )
    }


    // ——— «Цели» (0.12) ———

    /**
     * Бюджет с покупками и «Целями» на 21.10.2026: остатки кредитов после октябрьских платежей — выдуманные,
     * под платежи демо-семьи, подушка 100 тыс. «Рассрочка на технику» и «Ипотека новостройки» не вписаны — «впишите остаток».
     */
    private val goalsDay = LocalDate(2026, 10, 21)
    private val goalsBudget: Budget by lazy {
        var b = stage6
        val day = goalsDay
        fun debt(name: String, rub: Long, rate: Int?, kind: DebtKind = DebtKind.LOAN) {
            b = b.apply(b.saveDebt(cat(name), Money.rub(rub), day, rate, kind))
        }
        debt("Кредит наличными 27,9% (Паша)", 252_000, 2790)
        debt("Кредит Ани 24,5%", 352_000, 2450)
        debt("Рефинанс Ани", 184_000, 1990)
        debt("Потребкредит (Паша)", 114_000, 2150)
        debt("Кредит на отпуск (Паша)", 46_000, 1290)
        debt("Автокредит (Аня)", 149_000, 790)
        debt("Кредит на ремонт (Паша)", 20_000, 2290)
        debt("Кредит на мебель (Паша)", 44_000, 1590)
        debt("Ипотека квартиры", 2_453_000, 650, DebtKind.MORTGAGE)
        b = b.apply(b.setCushion(Money.rub(100_000), day))
        b
    }
    private val goalsForecast by lazy { Forecast(goalsBudget, today = goalsDay) }
    private val goals by lazy { goalsBudget.goals(goalsDay) }

    @Composable
    private fun Goals(f: Forecast = goalsForecast, g: com.akenory.planovo.core.calc.Goals = goals) =
        ScrollPage(wide = false, title = "Цели", onBack = {}, fullWidth = true) {
            com.akenory.planovo.ui.more.GoalsContent(f, g, cushionDraft = null, editor = editor)
        }

    @Test
    @Config(qualifiers = "w400dp-h4200dp-xxhdpi")
    fun goalsScreen() = shot("113-goals") { Goals() }

    @Test
    @Config(qualifiers = "w400dp-h4200dp-xxhdpi")
    fun goalsDark() = shot("114-dark-goals", dark = true) { Goals() }

    @Test
    @Config(qualifiers = "w400dp-h9000dp-xxhdpi")
    fun goalsFont200() = shot("115-font200-goals", fontScale = 2f) { Goals() }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun goalsDebt() = shot("116-goals-debt") {
        Sheet {
            val draft = com.akenory.planovo.ui.more.DebtDraft.of(goalsBudget, cat("Кредит наличными 27,9% (Паша)"), goalsDay)
            com.akenory.planovo.ui.more.DebtEditorContent(draft.copy(balance = "248 600"), goalsForecast, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun goalsNewDebt() = shot("117-goals-new-debt") {
        Sheet {
            val draft = com.akenory.planovo.ui.more.DebtDraft.of(goalsBudget, cat("Рассрочка на технику"), goalsDay)
            com.akenory.planovo.ui.more.DebtEditorContent(draft.copy(balance = "46 800"), goalsForecast, editor)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun homeGoals() = shot("118-home-goals") {
        HomeScreen(
            budget = goalsBudget,
            home = goalsForecast.home(),
            wide = false,
            hideAmounts = false,
            onToggleHide = {},
            onOpenDate = {},
            onAdjust = {},
            forecast = goalsForecast,
            chartRange = ChartRange.M6,
            goals = goals,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun goalsEmpty() = shot("119-goals-empty") { Goals(forecast, budget.goals(forecast.today)) }

    @Test
    @Config(qualifiers = "w400dp-h1600dp-xxhdpi")
    fun moreGoals() = shot("120-more-goals") {
        Page {
            com.akenory.planovo.ui.MoreScreen(
                budget = goalsBudget,
                copies = emptyList(),
                files = com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}),
                onRestoreCopy = {},
                onOpenAdjustment = {},
                onOpenReports = {},
                onOpenCategories = {},
                widthDp = 400,
                version = APP_VERSION,
                onOpenGoals = {},
                goalsHint = com.akenory.planovo.ui.more.goalLine(goals),
            )
        }
    }

    // «Есть новая версия» (этап 14.3, Android): карточка на главной и «О приложении» внизу «Ещё».
    private val newRelease = com.akenory.planovo.core.io.Release(
        version = "0.13.0",
        code = 1300,
        apkUrl = "https://github.com/AkenoryGit/planovo/releases/download/v0.13.0/Planovo-0.13.0.apk",
        notes = "# Planovo 0.13.0\n\n## Что нового\n- **Есть новая версия** — приложение само предлагает обновиться\n" +
            "- Отчёты о сбоях — с вопросом перед отправкой\n",
    )

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun homeUpdate() = shot("121-home-update") {
        HomeScreen(
            budget = budget,
            home = state.home,
            wide = false,
            hideAmounts = false,
            onToggleHide = {},
            onOpenDate = {},
            onAdjust = {},
            forecast = forecast,
            chartRange = ChartRange.M6,
            update = newRelease,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h2200dp-xxhdpi")
    fun moreUpdate() = shot("122-more-update") {
        Page {
            com.akenory.planovo.ui.MoreScreen(
                budget = budget,
                copies = emptyList(),
                files = com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}),
                onRestoreCopy = {},
                onOpenAdjustment = {},
                onOpenReports = {},
                onOpenCategories = {},
                widthDp = 400,
                version = APP_VERSION,
                update = com.akenory.planovo.ui.UpdateUi(
                    enabled = true,
                    result = com.akenory.planovo.core.io.UpdateCheck.Available(newRelease),
                ),
            )
        }
    }

    // ——— Этап 15а: новая главная, подробный вид, неделя, итоги месяца, поиск ———

    @Test
    @Config(qualifiers = "w400dp-h1700dp-xxhdpi")
    fun homeDetailed() = shot("110-home-detailed") {
        HomeScreen(
            budget = budget, home = state.home, wide = false, hideAmounts = false, onToggleHide = {},
            onOpenDate = {}, onAdjust = {}, forecast = forecast, chartRange = ChartRange.M6, detailed = true,
        )
    }

    /** 14 ноября: сумма на день (с зарплаты 10.11 до аванса 25.11). */
    private val november = Forecast(budget, today = LocalDate(2026, 11, 14))

    @Test
    @Config(qualifiers = "w400dp-h950dp-xxhdpi")
    fun homeDaily() = shot("111-home-daily") {
        HomeScreen(
            budget = budget, home = november.home(goals = budget.goals(november.today)), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = november, greetingName = "Паша",
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h950dp-xxhdpi")
    fun homeDailyDark() = shot("111b-dark-home-daily", dark = true) {
        HomeScreen(
            budget = budget, home = november.home(), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = november,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xxhdpi")
    fun homeDailyFont200() = shot("111c-font200-home-daily", fontScale = 2f) {
        HomeScreen(
            budget = budget, home = november.home(), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = november,
        )
    }

    // Внешний экран Fold и шрифт 130 %: тесно, а правило «от 150 % сумма под названием» ещё не действует.

    @Test
    @Config(qualifiers = "w344dp-h1500dp-xxhdpi")
    fun homeDailyTight() = shot("111d-tight-home-daily", fontScale = 1.3f) {
        HomeScreen(
            budget = budget, home = november.home(goals = budget.goals(november.today)), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = november, greetingName = "Паша",
        )
    }

    @Test
    @Config(qualifiers = "w344dp-h1500dp-xxhdpi")
    fun feedTight() = shot("31b-tight-feed", fontScale = 1.3f) { Feed(wide = false, month = false) }

    @Test
    @Config(qualifiers = "w344dp-h1800dp-xxhdpi")
    fun purchasesTight() = shot("36b-tight-purchases", fontScale = 1.3f) {
        PlanScreen(stage6Forecast, wide = false, draft = null, editor = editor, purchases = true)
    }

    @Test
    @Config(qualifiers = "w344dp-h4200dp-xxhdpi")
    fun reportTight() = shot("35b-tight-report", fontScale = 1.3f) {
        Page { MonthReportContent(stage6Forecast, YearMonth(2026, 10), wide = false, onOpenRule = {}) }
    }

    @Test
    @Config(qualifiers = "w344dp-h3600dp-xxhdpi")
    fun reviewBreakTight() = shot("114e-tight-review-break", fontScale = 1.3f) { Page { Review(afterBreak) } }

    @Test
    @Config(qualifiers = "w344dp-h3000dp-xxhdpi")
    fun statementImportTight() = shot("123f-tight-import", fontScale = 1.3f) { Page { Import() } }

    /** 2 ноября: карточка «Октябрь позади» на главной и экран итогов. */
    private val resultsDay = Forecast(budget, today = LocalDate(2026, 11, 2))

    @Test
    @Config(qualifiers = "w400dp-h1100dp-xxhdpi")
    fun homeResults() = shot("112-home-results") {
        HomeScreen(
            budget = budget, home = resultsDay.home(goals = budget.goals(resultsDay.today)), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = resultsDay,
        )
    }

    /**
     * Октябрь, где почти всё отмечено «прошло», а сверка 25.10 показала, что денег на 4 200 меньше записанного:
     * «не разобрано» — отдельной строкой.
     */
    private val confirmed: Budget by lazy {
        val b = budget.apply(budget.editAll(resultsDay.unchecked()) { setStatus(it, OpStatus.FACT) })
        val f = Forecast(b, resultsDay.today)
        val day = LocalDate(2026, 10, 25)
        b.apply(f.adjust(day, requireNotNull(f.balanceOn(day)) - Money.rub(4_200)))
    }

    @Composable
    private fun Results(b: Budget = confirmed) = MonthResultsContent(
        b,
        Forecast(b, resultsDay.today).monthResults(YearMonth(2026, 10), b.goals(resultsDay.today)),
        onDone = {},
        onOpenReport = {},
    )

    /** Месяц без отметок (этап 25): не похвала, а сколько не подтверждено и «Разобрать». */
    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun monthResultsUnconfirmed() = shot("113d-month-results-unconfirmed") { Page { Results(budget) } }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun monthResultsUnconfirmedFont200() = shot("113e-font200-month-results-unconfirmed", fontScale = 2f) { Page { Results(budget) } }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun monthResults() = shot("113-month-results") { Page { Results() } }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xxhdpi")
    fun monthResultsDark() = shot("113b-dark-month-results", dark = true) { Page { Results() } }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun monthResultsFont200() = shot("113c-font200-month-results", fontScale = 2f) { Page { Results() } }

    /** Больше месяца без записей (этап 25): сверху — «Начать с сегодня», повседневное — плитка на статью. */
    private val afterBreak = LocalDate(2026, 11, 14)

    @Test
    @Config(qualifiers = "w400dp-h2800dp-xxhdpi")
    fun reviewBreak() = shot("114-review-break") { Page { Review(afterBreak) } }

    @Test
    @Config(qualifiers = "w400dp-h2800dp-xxhdpi")
    fun reviewBreakDark() = shot("114b-dark-review-break", dark = true) { Page { Review(afterBreak) } }

    @Test
    @Config(qualifiers = "w400dp-h5600dp-xxhdpi")
    fun reviewBreakFont200() = shot("114c-font200-review-break", fontScale = 2f) { Page { Review(afterBreak) } }

    /** «Начали с сегодня»: сверка есть, прошлое — «не проверено» и ничего не требует. */
    private val restarted: Budget by lazy {
        val f = Forecast(budget, afterBreak)
        budget.apply(f.checkNow(CheckNote(afterBreak, Money.rub(18_400), listOf(CardSum("Карта Паши", Money.rub(18_400))))))
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp-xxhdpi")
    fun reviewAfterCheck() = shot("114d-review-after-check") { Page { Review(afterBreak, restarted) } }

    @Test
    @Config(qualifiers = "w400dp-h950dp-xxhdpi")
    fun homeAfterCheck() = shot("112b-home-after-check") {
        val f = Forecast(restarted, today = afterBreak)
        HomeScreen(
            budget = restarted, home = f.home(goals = restarted.goals(f.today)), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = f,
        )
    }

    /** Отчёт месяца с «не разобрано»: столбик сходится. */
    @Test
    @Config(qualifiers = "w400dp-h4200dp-xxhdpi")
    fun reportUnexplained() = shot("24b-report-unexplained") {
        Page { MonthReportContent(Forecast(confirmed, resultsDay.today), YearMonth(2026, 10), wide = false, onOpenRule = {}) }
    }

    @Test
    @Config(qualifiers = "w400dp-h1000dp-xxhdpi")
    fun feedSearch() = shot("115-feed-search") {
        Column(Modifier.fillMaxSize().paper(rememberStillPaper())) {
            FeedSearch(forecast, onOpen = {}, onClose = {}, initial = "кредит")
        }
    }

    @Composable
    private fun Import(ui: com.akenory.planovo.ui.statement.ImportUi = ImportSamples.ui(budget)) =
        com.akenory.planovo.ui.statement.ImportContent(
            ui, budget, onPickFile = {}, onAnswer = { _, _ -> }, onOwn = {}, onCommit = {}, onDrop = {},
            frequent = Forecast(budget, today = ImportSamples.day).frequentCategories(SectionKind.EXPENSE),
        )

    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun statementImport() = shot("123-import") { Page { Import() } }

    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun statementImportDark() = shot("123b-dark-import", dark = true) { Page { Import() } }

    @Test
    @Config(qualifiers = "w400dp-h3600dp-xxhdpi")
    fun statementImportFont200() = shot("123c-font200-import", fontScale = 2f) { Page { Import() } }

    /** Полторы дюжины незнакомых мест после перерыва: пять вопросов сразу, остальные — одним «не помню». */
    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun statementImportBreak() = shot("123e-import-break") { Page { Import(ImportSamples.afterBreak(budget)) } }

    @Test
    @Config(qualifiers = "w400dp-h700dp-xxhdpi")
    fun statementImportEmpty() = shot("123d-import-empty") { Page { Import(com.akenory.planovo.ui.statement.ImportUi()) } }

    @Test
    @Config(qualifiers = "w400dp-h1000dp-xxhdpi")
    fun homeBankWaiting() = shot("124-home-bank") {
        val f = Forecast(budget, today = ImportSamples.day)
        HomeScreen(
            budget = budget, home = f.home(), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = f, bankWaiting = 7,
        )
    }

    // ——— «Путь» и «Кредиты» (этапы 15б и 17) ———

    /** Бюджет «Целей», ранг 1 получен 14.09, 21.10 взяли 30 тыс. из подушки на ремонт машины. */
    private val pathBudget: Budget by lazy {
        val b = goalsBudget.apply(goalsBudget.reachRank(1, LocalDate(2026, 9, 14)))
        b.apply(b.takeFromCushion(Money.rub(30_000), goalsDay, com.akenory.planovo.core.model.CushionReason.BREAKDOWN, "ремонт машины"))
    }
    private val pathForecast by lazy { Forecast(pathBudget, today = goalsDay) }
    private val pathGoals by lazy { pathBudget.goals(goalsDay) }
    private val pathView by lazy { pathBudget.path(goalsDay, pathGoals) }

    /** Ранг 1, подушка на месте — шаги к «Без долгов». */
    private val rankOne by lazy {
        val g = goalsBudget.apply(goalsBudget.reachRank(1, LocalDate(2026, 9, 14)))
        g.path(goalsDay)
    }

    @Composable
    private fun PathPage(view: com.akenory.planovo.core.calc.PathView = rankOne, b: Budget = goalsBudget) =
        ScrollPage(wide = false, title = "Финансовый путь") {
            com.akenory.planovo.ui.path.PathContent(b, view, goals, com.akenory.planovo.ui.path.PathActions())
        }

    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun ranks() = shot("130-ranks") { ScrollPage(wide = false, title = "Ранги", onBack = {}) { com.akenory.planovo.ui.path.RanksContent(1) } }

    @Test
    @Config(qualifiers = "w400dp-h2400dp-xxhdpi")
    fun ranksDark() = shot("130b-dark-ranks", dark = true) { ScrollPage(wide = false, title = "Ранги", onBack = {}) { com.akenory.planovo.ui.path.RanksContent(10) } }

    /** Все 11 значков крупно, светлая и тёмная бумага рядом, и серые силуэты. */
    @Test
    @Config(qualifiers = "w800dp-h1400dp-xxhdpi")
    fun rankBadges() = shot("130c-badges") {
        Row {
            for (dark in listOf(false, true)) {
                com.akenory.planovo.ui.theme.PlanovoTheme(dark = dark) {
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.weight(1f)) {
                        Column(Modifier.padding(8.dp)) {
                            for (row in 0..3) Row {
                                for (k in 0..2) {
                                    val r = row * 3 + k
                                    if (r <= 10) com.akenory.planovo.ui.components.RankBadge(r, size = 120.dp)
                                    else com.akenory.planovo.ui.components.RankBadge(5, size = 120.dp, locked = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun path() = shot("131-path") { PathPage() }

    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun pathDark() = shot("131b-dark-path", dark = true) { PathPage() }

    @Test
    @Config(qualifiers = "w400dp-h5200dp-xxhdpi")
    fun pathFont200() = shot("131c-font200-path", fontScale = 2f) { PathPage() }

    /** Взяли из подушки — рост на паузе, «Сначала это». */
    @Test
    @Config(qualifiers = "w400dp-h2600dp-xxhdpi")
    fun pathPaused() = shot("131d-path-paused") { PathPage(pathView, pathBudget) }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun homeRank() = shot("132-home-rank") {
        val f = goalsForecast
        HomeScreen(
            budget = f.budget, home = f.home(goals = goals), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = f, goals = goals,
            greetingName = "Паша", path = rankOne, onOpenMore = {},
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun homeRankDark() = shot("132b-dark-home-rank", dark = true) {
        val f = goalsForecast
        HomeScreen(
            budget = f.budget, home = f.home(goals = goals), wide = false, hideAmounts = false,
            onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = f, goals = goals,
            greetingName = "Паша", path = rankOne, onOpenMore = {},
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun cushion() = shot("133-cushion") {
        ScrollPage(wide = false, title = "Подушка", onBack = {}) {
            com.akenory.planovo.ui.path.CushionContent(pathForecast, pathView, com.akenory.planovo.ui.path.CushionActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h4000dp-xxhdpi")
    fun cushionFont200() = shot("133b-font200-cushion", fontScale = 2f) {
        ScrollPage(wide = false, title = "Подушка", onBack = {}) {
            com.akenory.planovo.ui.path.CushionContent(pathForecast, pathView, com.akenory.planovo.ui.path.CushionActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun cushionTake() = shot("134-cushion-take") {
        ScrollPage(wide = false, title = "Взять из подушки", onBack = {}) {
            com.akenory.planovo.ui.path.CushionTakeContent(goalsForecast, rankOne, com.akenory.planovo.ui.path.TakeActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun levelUp() = shot("135-level-up") {
        ScrollPage(wide = false, title = "Новый ранг", onBack = {}) {
            com.akenory.planovo.ui.path.LevelUpContent(2, Money.rub(50_000), onForward = {}, onShare = {})
            com.akenory.planovo.ui.path.ShareCard(2, "Паша и Аня")
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1800dp-xxhdpi")
    fun levelUpDark() = shot("135b-dark-level-up", dark = true) {
        ScrollPage(wide = false, title = "Новый ранг", onBack = {}) {
            com.akenory.planovo.ui.path.LevelUpContent(9, null, onForward = {}, onShare = {})
        }
    }

    /** Траты из уведомлений банков (этап 19): выдуманные приложения — одно банк, одно «это банк?». */
    @Test
    @Config(qualifiers = "w400dp-h1200dp-xxhdpi")
    fun bankNotices() = shot("139-bank-notices") {
        ScrollPage(wide = false, title = "Настройки", onBack = {}) {
            com.akenory.planovo.ui.statement.BankNoticesSettings(
                com.akenory.planovo.ui.statement.BankNoticesUi(
                    state = kotlinx.coroutines.flow.MutableStateFlow(
                        com.akenory.planovo.ui.statement.BankNoticesState(
                            access = true,
                            apps = listOf(
                                com.akenory.planovo.ui.statement.BankApp("demo.bank", "Банк Паши", true),
                                com.akenory.planovo.ui.statement.BankApp("demo.wallet", "Кошелёк Ани", null),
                            ),
                        ),
                    ),
                    openAccess = {},
                    setBank = { _, _ -> },
                ),
            )
        }
    }

    /** «Друзья» (этап 21): выдуманные друзья, без сумм. */
    private val friendsUi = com.akenory.planovo.ui.path.FriendsUi(
        inFamily = true,
        info = com.akenory.planovo.core.wire.FriendsInfo(
            sharing = true,
            cards = listOf(
                com.akenory.planovo.core.wire.FriendCard(1, "Паша и Аня", 3, 4, 17, "2026-10", 2, me = true),
                com.akenory.planovo.core.wire.FriendCard(2, "Коля и Оля", 5, 1, 9, "2026-10", 0),
                com.akenory.planovo.core.wire.FriendCard(3, "Света", 1, 6, 8, "2026-10", 5),
            ),
            challenges = listOf(
                com.akenory.planovo.core.wire.ChallengeInfo(
                    7, "Без доставки еды", "2026-10",
                    listOf(
                        com.akenory.planovo.core.wire.ChallengeMember(1, "Паша и Аня", failed = false),
                        com.akenory.planovo.core.wire.ChallengeMember(2, "Коля и Оля", failed = true),
                    ),
                ),
                com.akenory.planovo.core.wire.ChallengeInfo(
                    8, "Неделя без такси", "2026-10",
                    listOf(com.akenory.planovo.core.wire.ChallengeMember(3, "Света", failed = false)),
                ),
            ),
        ),
        invite = com.akenory.planovo.core.wire.InviteInfo("123456", "https://example.org/friend/123456", "2026-10-15T00:00:00Z"),
    )

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun friends() = shot("140-friends") {
        ScrollPage(wide = false, title = "Друзья", onBack = {}) {
            com.akenory.planovo.ui.path.FriendsContent(friendsUi, com.akenory.planovo.ui.path.FriendsActions()) {
                com.akenory.planovo.ui.path.ShareCard(3, "Паша и Аня")
            }
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun friendsDark() = shot("140b-dark-friends", dark = true) {
        ScrollPage(wide = false, title = "Друзья", onBack = {}) {
            com.akenory.planovo.ui.path.FriendsContent(friendsUi, com.akenory.planovo.ui.path.FriendsActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1200dp-xxhdpi")
    fun friendsNoFamily() = shot("140c-friends-no-family") {
        ScrollPage(wide = false, title = "Друзья", onBack = {}) {
            com.akenory.planovo.ui.path.FriendsContent(com.akenory.planovo.ui.path.FriendsUi(), com.akenory.planovo.ui.path.FriendsActions())
        }
    }

    /** Советы (этап 18) на демо-бюджете «Пути»: освободившийся платёж, перерасход, доля платежей. */
    private val pathAdvices by lazy { pathForecast.advices(pathGoals, pathView) }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun advice() = shot("138-advice") {
        ScrollPage(wide = false, title = "Советы", onBack = {}) {
            com.akenory.planovo.ui.path.AdviceContent(pathAdvices, com.akenory.planovo.ui.path.AdviceActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun adviceDark() = shot("138b-dark-advice", dark = true) {
        ScrollPage(wide = false, title = "Советы", onBack = {}) {
            com.akenory.planovo.ui.path.AdviceContent(pathAdvices, com.akenory.planovo.ui.path.AdviceActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h6000dp-xxhdpi")
    fun adviceFont200() = shot("138c-font200-advice", fontScale = 2f) {
        ScrollPage(wide = false, title = "Советы", onBack = {}) {
            com.akenory.planovo.ui.path.AdviceContent(pathAdvices, com.akenory.planovo.ui.path.AdviceActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun loans() = shot("136-loans") {
        ScrollPage(wide = false, title = "Кредиты", onBack = {}) {
            com.akenory.planovo.ui.path.LoansContent(goalsForecast, goals, com.akenory.planovo.ui.path.LoansActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h3000dp-xxhdpi")
    fun loansDark() = shot("136b-dark-loans", dark = true) {
        ScrollPage(wide = false, title = "Кредиты", onBack = {}) {
            com.akenory.planovo.ui.path.LoansContent(goalsForecast, goals, com.akenory.planovo.ui.path.LoansActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h6000dp-xxhdpi")
    fun loansFont200() = shot("136c-font200-loans", fontScale = 2f) {
        ScrollPage(wide = false, title = "Кредиты", onBack = {}) {
            com.akenory.planovo.ui.path.LoansContent(goalsForecast, goals, com.akenory.planovo.ui.path.LoansActions())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h2000dp-xxhdpi")
    fun newLoan() = shot("137-new-loan") {
        ScrollPage(wide = false, title = "Новый кредит", onBack = {}) {
            com.akenory.planovo.ui.path.NewLoanContent(goalsForecast) {}
        }
    }

    /** Иконка приложения: цветная (как на рабочем столе) и одноцветная (тематические значки Android 13+). */
    @Test
    fun launcherIcon() {
        val context = compose.activity
        val size = 432
        val bitmap = Bitmap.createBitmap(size * 2 + 48, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.rgb(236, 238, 242))
        val icon = requireNotNull(context.getDrawable(R.mipmap.ic_launcher)) as android.graphics.drawable.AdaptiveIconDrawable
        icon.setBounds(0, 0, size, size)
        icon.draw(canvas)
        canvas.save()
        canvas.translate((size + 48).toFloat(), 0f)
        val clip = android.graphics.Path().apply { addCircle(size / 2f, size / 2f, size / 2f, android.graphics.Path.Direction.CW) }
        canvas.clipPath(clip)
        canvas.drawColor(android.graphics.Color.rgb(58, 63, 74))
        val mono = requireNotNull(icon.monochrome)
        // Как у адаптивной иконки: слой 108×108 dp, видна середина 72×72.
        val extra = size / 4
        mono.setBounds(-extra, -extra, size + extra, size + extra)
        mono.draw(canvas)
        canvas.restore()
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "50-icon.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
