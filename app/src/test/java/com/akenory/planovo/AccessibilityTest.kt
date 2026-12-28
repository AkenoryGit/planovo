package com.akenory.planovo

import androidx.activity.ComponentActivity
import com.akenory.planovo.core.calc.looksLikeLoan
import androidx.compose.ui.test.performTextInput
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.calc.norms
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.UncheckedBudget
import com.akenory.planovo.core.calc.dailyAllowance
import com.akenory.planovo.core.calc.unchecked
import com.akenory.planovo.core.calc.waiting
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.ui.home.ReviewActions
import com.akenory.planovo.ui.home.ReviewContent
import com.akenory.planovo.core.calc.home
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.calc.months
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.monthResults
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.ui.ScrollPage
import com.akenory.planovo.ui.more.GoalsContent
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.ui.AppState
import com.akenory.planovo.ui.edit.EditStore
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.QuickAddContent
import com.akenory.planovo.ui.edit.QuickAddDraft
import com.akenory.planovo.ui.feed.FeedScreen
import com.akenory.planovo.ui.feed.buildFeed
import com.akenory.planovo.ui.feed.rememberFeedNav
import com.akenory.planovo.ui.home.ChartRange
import com.akenory.planovo.ui.home.HomeScreen
import com.akenory.planovo.ui.more.CategoriesContent
import com.akenory.planovo.ui.more.ReportsContent
import com.akenory.planovo.ui.plan.PlanScreen
import com.akenory.planovo.ui.theme.PlanovoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * TalkBack после редизайна (ТЗ дизайна 9, шаг 11): украшения тетради не озвучиваются, суммы читаются словами,
 * отметки и выбор — с ролью и состоянием, заголовки — заголовками. Проверка — по дереву доступности Compose.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w400dp-h2000dp-xxhdpi")
class AccessibilityTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")) { "нет эталонного файла" }.readText(),
    ).withBuiltInCalendar()
    private val forecast = Forecast(budget, today = LocalDate(2026, 10, 8))
    private val months = forecast.months().map { forecast.monthSummary(it) }
    private val state = AppState.Ready(forecast, forecast.home(), months, buildFeed(forecast, months))
    private val editor = Editor(
        scope = CoroutineScope(Dispatchers.Unconfined),
        repository = object : EditStore {
            override suspend fun load(): Budget = budget
            override suspend fun apply(change: Change): Change = change
        },
        today = { forecast.today },
        onError = {},
    )

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            PlanovoTheme(dark = false) {
                Surface(color = MaterialTheme.colorScheme.background) { content() }
            }
        }
        compose.waitForIdle()
    }

    private fun roleIs(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun actionsOf(node: SemanticsNode) = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    private fun hasCustomAction(label: String) = SemanticsMatcher("действие «$label»") { label in actionsOf(it) }

    @Test
    fun homeReadsMoneyInWordsAndHasHeading() {
        show {
            HomeScreen(
                budget = budget, home = state.home, wide = false, hideAmounts = false, onToggleHide = {},
                onOpenDate = {}, onAdjust = {}, forecast = forecast, chartRange = ChartRange.M6,
            )
        }
        // На картах −171 561 ₽ — словами, а не цифрами; сегодняшний автобус ещё не отмечен, его 32 ₽ пока на карте.
        assertTrue(
            compose.onAllNodes(hasContentDescription("минус сто семьдесят одна тысяча пятьсот шестьдесят один", substring = true))
                .fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(compose.onAllNodes(isHeading()).fetchSemanticsNodes().isNotEmpty())
        // «Сегодня по плану»: квадратик — флажок с понятным действием.
        val marks = compose.onAllNodes(roleIs(Role.Checkbox), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("квадратиков нет", marks.isNotEmpty())
        assertTrue(marks.any { it.config.getOrNull(SemanticsActions.OnClick)?.label in setOf("отметить: прошло", "вернуть в план") })
    }

    @Test
    fun updateNoteIsHeadingWithButtons() {
        show {
            com.akenory.planovo.ui.home.UpdateNote(
                com.akenory.planovo.core.io.Release("0.13.0", 1300, null, "- Что-то новое"),
                onDownload = {},
                onLater = {},
            )
        }
        assertTrue(
            compose.onAllNodes(hasText("Есть новая версия — Planovo 0.13.0") and isHeading(), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(compose.onAllNodes(hasText("Скачать")).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasText("Позже")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun crashAskShowsReportOnDemand() {
        val report = com.akenory.planovo.core.io.Crashes.report(
            IllegalStateException("Нет статьи «Еда домой» на 1200 ₽"), "android", "0.13.0", 1300, "Pixel 9", "Android 15",
            kotlinx.datetime.Instant.parse("2026-12-03T10:00:00Z"),
        )
        show { com.akenory.planovo.ui.CrashAsk(report, onSend = {}, onDismiss = {}) }
        compose.onNodeWithText("Отправить").assertExists()
        compose.onNodeWithText("Не надо").assertExists()
        assertEquals(0, compose.onAllNodes(hasText("Planovo 0.13.0", substring = true)).fetchSemanticsNodes().size)
        compose.onNodeWithText("Что в отчёте").performClick()
        compose.onNodeWithText("Planovo 0.13.0 (1300), android", substring = true).assertExists()
        assertEquals(0, compose.onAllNodes(hasText("Еда", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun feedDayNumberIsDecorationAndDayIsSpokenInFull() {
        show {
            val nav = rememberFeedNav(state.feed, state.today)
            FeedScreen(state = state, nav = nav, wide = false, monthView = false, onMonthView = {}, editor = editor)
        }
        // Число дня на полях — украшение: само по себе не читается…
        assertEquals(0, compose.onAllNodes(hasText("8"), useUnmergedTree = true).fetchSemanticsNodes().size)
        // …зато день читается полностью.
        assertTrue(
            compose.onAllNodes(hasContentDescription("четверг, 8 октября 2026, сегодня", substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        // Свайпы — те же действия в меню TalkBack.
        val rows = compose.onAllNodes(hasCustomAction("Перенести")).fetchSemanticsNodes()
        assertTrue("строк с действиями нет", rows.isNotEmpty())
        assertTrue(rows.all { actionsOf(it).any { a -> a == "Прошло" || a == "Вернуть в план" } })
        // «Лента / Месяц» — выбор словами с состоянием.
        compose.onNodeWithText("Лента").assertIsSelected()
        compose.onNodeWithText("Месяц").assertIsNotSelected()
    }

    @Test
    fun quickAddChoiceIsSelectedByWord() {
        show {
            val food = budget.categories.single { it.name == "Еда домой" }.id
            QuickAddContent(QuickAddDraft(amount = "350", categoryId = food), forecast, onChange = {}, onSave = {})
        }
        compose.onNodeWithText("Расход").assertIsSelected()
        compose.onNodeWithText("Доход").assertIsNotSelected()
        assertTrue(compose.onAllNodes(roleIs(Role.RadioButton)).fetchSemanticsNodes().size >= 2)
    }

    /** «Это по плану?» (этап 25): ответ — выбор с состоянием, по умолчанию — «да». */
    @Test
    fun quickAddAsksIfPaymentIsPlanned() {
        var draft = QuickAddDraft(amount = "6480", categoryId = budget.categories.single { it.name == "Квартплата" }.id)
        show { QuickAddContent(draft, forecast, onChange = { draft = it(draft) }, onSave = {}) }
        compose.onNodeWithText("Да, по плану").assertIsSelected()
        compose.onNodeWithText("Нет, отдельно").assertIsNotSelected()
        compose.onNodeWithText("Нет, отдельно").performClick()
        assertEquals(false, draft.planned)
    }

    @Test
    fun categoryDragHandleHasUpAndDownActions() {
        show { CategoriesContent(budget, editor) }
        // Первая статья раздела — только «Ниже», в середине — оба действия.
        val handles = compose.onAllNodes(hasContentDescription("Переместить «", substring = true)).fetchSemanticsNodes()
        assertTrue("ручек нет", handles.size > 2)
        assertEquals(listOf("Ниже"), actionsOf(handles.first()))
        assertTrue("действия ручек: ${handles.map(::actionsOf)}", handles.any { actionsOf(it).containsAll(listOf("Выше", "Ниже")) })
    }

    @Test
    fun reportLedgerSpeaksColumnNames() {
        show { ReportsContent(budget, months, wide = false) }
        assertTrue(compose.onAllNodes(hasContentDescription("пришло плюс", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasContentDescription("на конец минус", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun planSectionsAreHeadings() {
        show { PlanScreen(forecast, wide = false, draft = null, editor = editor) }
        assertTrue(compose.onAllNodes(hasText("Доходы") and isHeading(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasText("Регулярные") and roleIs(Role.RadioButton)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun familyInviteCodeIsReadDigitByDigitAndSectionsAreHeadings() {
        show {
            com.akenory.planovo.ui.more.FamilyContent(
                com.akenory.planovo.ui.more.FamilyUi(
                    account = com.akenory.planovo.core.wire.AccountInfo(1, "d@e.ru", "Дима", apple = false, family = 7),
                    link = com.akenory.planovo.core.sync.FamilyLink(7, 1),
                    family = com.akenory.planovo.core.wire.FamilyInfo(7, 3, listOf(com.akenory.planovo.core.wire.Member(1, "Дима", owner = true))),
                    invite = com.akenory.planovo.core.wire.InviteInfo("482193", "https://planovo-app.ru/join/482193", "2026-10-13T12:42:00Z"),
                ),
                com.akenory.planovo.ui.more.FamilyActions(),
            )
        }
        // Код «482 193» TalkBack читает по цифре, а не «четыреста восемьдесят две тысячи».
        assertTrue(
            compose.onAllNodes(hasContentDescription("Код приглашения: 4 8 2 1 9 3"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue("«Участники» и «Пригласить» — заголовки", compose.onAllNodes(isHeading()).fetchSemanticsNodes().size >= 2)
        compose.onNodeWithText("Обменяться сейчас").assertExists()
    }

    @Test
    fun goalsLadderAndProgressAreSpoken() {
        val day = LocalDate(2026, 10, 8)
        var b = budget
        val cash = b.categories.single { it.name == "Кредит наличными 27,9% (Паша)" }.id
        b = b.apply(b.saveDebt(cash, Money.rub(252_000), day, 2790, DebtKind.LOAN))
        // Подушка — по норме ранга 1 (этап 20: полмесяца трат), чтобы «Без минуса» был взят.
        b = b.apply(b.setCushion(b.norms(day).one, day))
        val f = Forecast(b, today = day)
        val goals = b.goals(day)
        show {
            ScrollPage(wide = false, title = "Цели", onBack = {}, fullWidth = true) {
                GoalsContent(f, goals, cushionDraft = null, editor = editor)
            }
        }
        // Ступень лестницы — одной фразой: номер, название, что нужно и где мы.
        assertTrue(
            compose.onAllNodes(hasContentDescription("Уровень 1. Без минуса", substring = true)).fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()?.contains("взят") == true },
        )
        assertTrue(compose.onAllNodes(hasContentDescription("Уровень 2. Без дорогих долгов", substring = true)).fetchSemanticsNodes().isNotEmpty())
        // Полоса «погашено» — с долей, а не немая картинка.
        val bars = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes()
        assertTrue("полос нет", bars.isNotEmpty())
        assertTrue(bars.all { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.isNotBlank() == true })
        // Заголовки разделов и кредит, у которого остаток не вписан, — кнопка «вписать остаток».
        assertTrue(compose.onAllNodes(isHeading()).fetchSemanticsNodes().size >= 4)
        assertTrue(compose.onAllNodes(SemanticsMatcher("вписать остаток") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "вписать остаток" }).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun homeGoalLineIsOneButtonWithMoneyInWords() {
        val day = LocalDate(2026, 10, 8)
        var b = budget
        val cash = b.categories.single { it.name == "Кредит наличными 27,9% (Паша)" }.id
        b = b.apply(b.saveDebt(cash, Money.rub(252_000), day, 2790, DebtKind.LOAN))
        val f = Forecast(b, today = day)
        show {
            HomeScreen(
                budget = b, home = f.home(), wide = false, hideAmounts = false, onToggleHide = {},
                onOpenDate = {}, onAdjust = {}, forecast = f, chartRange = ChartRange.M6, goals = b.goals(day),
            )
        }
        val line = compose.onAllNodes(hasContentDescription("Цели. Уровень", substring = true)).fetchSemanticsNodes()
        assertEquals(1, line.size)
        val text = line.single().config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()
        assertTrue(text, text.contains("тысяч"))
        assertEquals(Role.Button, line.single().config.getOrNull(SemanticsProperties.Role))
    }

    // ——— Этап 15а ———

    @Test
    fun newHomeHardDayIsHeadingWithActionAndMoneyInWords() {
        show {
            HomeScreen(
                budget = budget, home = state.home, wide = false, hideAmounts = false, onToggleHide = {},
                onOpenDate = {}, onAdjust = {}, forecast = forecast,
            )
        }
        // Трудный день — заголовок, вся плитка — действие «открыть день».
        assertTrue(compose.onAllNodes(hasText("Трудный день", substring = true) and isHeading(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(SemanticsMatcher("открыть день") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "открыть день" }).fetchSemanticsNodes().isNotEmpty())
        // «На картах сейчас» — словами; сверка — действие касания.
        assertTrue(
            compose.onAllNodes(hasContentDescription("минус сто семьдесят одна тысяча", substring = true)).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(compose.onAllNodes(SemanticsMatcher("сверить с банком") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "сверить с банком" }).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun dailyAllowanceIsReadInWords() {
        val f = Forecast(budget, today = LocalDate(2026, 11, 14))
        show {
            HomeScreen(budget = budget, home = f.home(), wide = false, hideAmounts = false, onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = f)
        }
        // Сумма на сегодня — словами, одним узлом с подписью «Можно тратить сегодня».
        val left = f.dailyAllowance()!!.let { if (it.overPlan || it.overToday || it.perDay == com.akenory.planovo.core.Money.ZERO) com.akenory.planovo.core.Money.ZERO else it.todayLeft }
        val expected = com.akenory.planovo.core.text.Spoken.money(left)
        val nodes = compose.onAllNodes(hasText("Можно тратить сегодня", substring = true)).fetchSemanticsNodes()
        assertEquals(1, nodes.size)
        val said = (nodes.single().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            nodes.single().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ")
        assertTrue("$said / $expected", said.contains(expected))
    }

    /** «Разбор» (этап 25): галочки у платежей, кнопка отмечает только видимые и не снятые, повседневное — по статьям. */
    @Test
    fun reviewMarksOnlyTickedAndVisiblePayments() {
        val f = Forecast(budget, today = LocalDate(2026, 10, 12))
        val waiting = f.waiting()
        assertTrue("в примере должно быть что разбирать", waiting.payments.isNotEmpty() && waiting.budgets.isNotEmpty())
        var passed: List<Operation>? = null
        var missed: List<Operation>? = null
        var planned: UncheckedBudget? = null
        show {
            ScrollPage(wide = false, title = "Разбор", onBack = {}) {
                ReviewContent(f, ReviewActions(passed = { passed = it }, missed = { missed = it }, asPlanned = { planned = it }))
            }
        }
        assertTrue(compose.onAllNodes(hasText("Платежи") and isHeading(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        val boxes = compose.onAllNodes(isToggleable(), useUnmergedTree = true)
        val count = boxes.fetchSemanticsNodes().size
        assertTrue("галочек нет", count > 0)
        // Чип, который сразу что-то делает, — кнопка: «флажок, не выбрано» про «Не тратили» сбивает с толку.
        assertTrue(compose.onAllNodes(hasText("Не тратили") and roleIs(Role.Button)).fetchSemanticsNodes().isNotEmpty())
        // Снимаем первую: «прошло» — остальные видимые, «не было» — она.
        boxes[0].performClick()
        compose.onNode(hasText("Прош", substring = true) and hasClickAction()).performScrollTo().performClick()
        assertEquals(count - 1, passed?.size)
        compose.onNode(hasText("Не было: 1") and hasClickAction()).performScrollTo().performClick()
        assertEquals(listOf(waiting.payments.first()), missed)
        assertTrue(waiting.payments.first() !in passed!!)
        compose.onAllNodes(hasText("Как в плане") and hasClickAction())[0].performScrollTo().performClick()
        assertEquals(waiting.budgets.first(), planned)
    }

    /** После перерыва «Начать с сегодня» — первым заголовком страницы, рядом — выписка. */
    @Test
    fun reviewAfterBreakStartsWithToday() {
        val f = Forecast(budget, today = LocalDate(2026, 11, 14))
        var started = false
        var loaded = false
        show { ScrollPage(wide = false, title = "Разбор", onBack = {}) { ReviewContent(f, ReviewActions(adjust = { started = true }, statement = { loaded = true })) } }
        assertTrue(compose.onAllNodes(hasText("Перерыв", substring = true) and isHeading(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        compose.onNode(hasText("Начать с сегодня") and hasClickAction()).performClick()
        compose.onNode(hasText("Загрузить выписку") and hasClickAction()).performClick()
        assertTrue(started && loaded)
    }

    @Test
    fun monthResultsTopIsSpokenAndIdeaIsHeading() {
        val now = LocalDate(2026, 11, 2)
        val b = budget.apply(budget.editAll(Forecast(budget, now).unchecked()) { setStatus(it, OpStatus.FACT) })
        val r = Forecast(b, now).monthResults(com.akenory.planovo.core.YearMonth(2026, 10), b.goals(now))
        show { Column { com.akenory.planovo.ui.home.MonthResultsContent(b, r, onDone = {}, onOpenReport = {}) } }
        assertTrue(compose.onAllNodes(hasText("Одна идея", substring = true) and isHeading(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // Полосы «Куда ушло больше всего» — статья и сумма словами.
        val bars = compose.onAllNodes(SemanticsMatcher("полоса") { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) }).fetchSemanticsNodes()
        assertTrue("полос нет", bars.isNotEmpty())
        assertTrue(bars.all { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.contains("рубл") == true })
        assertTrue(compose.onAllNodes(hasText("Отлично, дальше") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }

    /** Месяц без отметок не хвалим: говорим, сколько не подтверждено, и ведём в «Разбор». */
    @Test
    fun unconfirmedMonthIsNotPraised() {
        val f = Forecast(budget, today = LocalDate(2026, 11, 2))
        val r = f.monthResults(com.akenory.planovo.core.YearMonth(2026, 10), budget.goals(f.today))
        assertTrue("в примере октябрь не отмечен", r.unconfirmed)
        var review = false
        show { Column { com.akenory.planovo.ui.home.MonthResultsContent(budget, r, onDone = {}, onOpenReport = {}, onReview = { review = true }) } }
        assertEquals(0, compose.onAllNodes(hasText("Отлично", substring = true)).fetchSemanticsNodes().size)
        compose.onNode(hasText("Разобрать") and hasClickAction()).performClick()
        assertTrue(review)
    }

    @Test
    fun feedSearchButtonIsLabelled() {
        show {
            val nav = rememberFeedNav(state.feed, state.today)
            FeedScreen(state = state, nav = nav, wide = false, monthView = false, onMonthView = {}, editor = editor)
        }
        compose.onNode(hasContentDescription("Поиск по ленте") and hasClickAction()).performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasContentDescription("Закрыть поиск")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun statementImportIsSpokenAndAnswersAreButtons() {
        var own: List<Int>? = null
        val ui = ImportSamples.ui(budget)
        show {
            Column {
                com.akenory.planovo.ui.statement.ImportContent(
                    ui, budget, onPickFile = {}, onAnswer = { _, _ -> }, onOwn = { own = it }, onCommit = {}, onDrop = {},
                )
            }
        }
        assertTrue(compose.onAllNodes(hasText("Нужен ваш ответ", substring = true) and isHeading(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // Строка новой траты — описание, сумма словами и статья; касание — выбор статьи.
        val rows = compose.onAllNodes(hasContentDescription("статья", substring = true) and hasClickAction()).fetchSemanticsNodes()
        assertTrue("строк новых трат нет", rows.isNotEmpty())
        assertTrue(rows.all { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.contains("рубл") == true })
        compose.onNode(hasText("Мой счёт") and hasClickAction()).performClick()
        assertTrue("«Мой счёт» не дошёл", own != null)
        assertTrue(compose.onAllNodes(hasText("Внести", substring = true) and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun bankWaitingNoteOpensImport() {
        var opened = false
        val f = Forecast(budget, today = ImportSamples.day)
        show {
            com.akenory.planovo.ui.home.HomeScreen(
                budget = budget, home = f.home(), wide = false, hideAmounts = false,
                onToggleHide = {}, onOpenDate = {}, onAdjust = {}, forecast = f, bankWaiting = 7, onOpenImport = { opened = true },
            )
        }
        compose.onNode(hasText("7 трат из банка ждут вас", substring = true), useUnmergedTree = true).performClick()
        assertTrue(opened)
    }

    // ——— «Путь» (этап 15б) и «Кредиты» (этап 17) ———

    @Test
    fun rankCardSpeaksBadgeStepsAndOpensPath() {
        var opened = false
        var ranks = false
        val b = budget.apply(budget.setCushion(Money.rub(60_000), forecast.today))
        val path = b.path(forecast.today)
        show { com.akenory.planovo.ui.path.RankCard(path, onOpenPath = { opened = true }, onOpenRanks = { ranks = true }) }
        // Значок словами, шаги — «пройдено N шагов из M».
        compose.onNode(hasContentDescription("Значок ранга 0: Новичок"), useUnmergedTree = true).assertExists()
        compose.onNode(hasContentDescription("Пройдено", substring = true), useUnmergedTree = true).assertExists()
        compose.onNode(SemanticsMatcher("мой путь") { n -> n.config.getOrNull(SemanticsActions.OnClick)?.label == "мой путь" }).performClick()
        assertTrue(opened)
        compose.onNode(SemanticsMatcher("все ранги") { n -> n.config.getOrNull(SemanticsActions.OnClick)?.label == "все ранги" }).performClick()
        assertTrue(ranks)
    }

    @Test
    fun cushionReasonsAreChoicesAndTakeWorks() {
        var taken: com.akenory.planovo.core.model.CushionReason? = null
        val b = budget.apply(budget.setCushion(Money.rub(100_000), forecast.today))
        val f = Forecast(b, today = forecast.today)
        show {
            Column {
                com.akenory.planovo.ui.path.CushionTakeContent(
                    f, b.path(f.today),
                    com.akenory.planovo.ui.path.TakeActions(onTake = { _, r, _ -> taken = r }),
                )
            }
        }
        val health = compose.onNode(hasText("Здоровье, лечение") , useUnmergedTree = true)
        health.assertExists()
        // Причина — выбор (радиокнопка): «выбрано» читается.
        val radios = compose.onAllNodes(SemanticsMatcher("радиокнопка") { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }).fetchSemanticsNodes()
        assertTrue("причин не 5: ${radios.size}", radios.size == 5)
        compose.onNode(hasText("Здоровье, лечение")).performClick()
        compose.onNode(SemanticsMatcher("радиокнопка") { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton } and hasText("Здоровье, лечение")).assertIsSelected()
        compose.onNode(hasText("Сколько", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performTextInput("5000")
        compose.onNode(hasText("Взять из подушки") and hasClickAction()).performClick()
        assertTrue(taken == com.akenory.planovo.core.model.CushionReason.HEALTH)
    }

    @Test
    fun loansAreHeadingsAndOpenTheBankCheck() {
        var opened: Long? = null
        val g = budget.apply(budget.saveDebt(budget.rules.first { budget.looksLikeLoanRule(it) }.categoryId, Money.rub(100_000), forecast.today, 1990, com.akenory.planovo.core.model.DebtKind.LOAN))
        val f = Forecast(g, today = forecast.today)
        show {
            Column { com.akenory.planovo.ui.path.LoansContent(f, g.goals(f.today), com.akenory.planovo.ui.path.LoansActions(onOpen = { opened = it })) }
        }
        assertTrue(compose.onAllNodes(isHeading(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        compose.onAllNodes(SemanticsMatcher("сверить") { n -> n.config.getOrNull(SemanticsActions.OnClick)?.label == "сверить с банком" })[0].performClick()
        assertTrue(opened != null)
    }

    @Test
    fun adviceHasHeadingActionAndHide() {
        // Перерасход «по данным»: одна выдуманная статья, три месяца больше плана — строим совет напрямую.
        val cat = budget.categories.first { c -> budget.sections.first { it.id == c.sectionId }.kind == com.akenory.planovo.core.model.SectionKind.EXPENSE }
        val m = forecast.today.let { com.akenory.planovo.core.YearMonth(it.year, it.monthNumber) }
        val advice = com.akenory.planovo.core.calc.Advice.Overspend(
            id = "over:test", categoryId = cat.id, name = cat.name,
            months = (3 downTo 1).map { m.plusMonths(-it) to Money.rub(9_000) },
            plan = Money.rub(6_000), keep = Money.rub(7_500), realistic = Money.rub(9_000), rule = null,
        )
        val advices = com.akenory.planovo.core.calc.Advices(listOf(advice), com.akenory.planovo.core.calc.PathFocus.DEBTS, null)
        var hidden: Pair<String, Boolean>? = null
        show {
            Column {
                com.akenory.planovo.ui.path.AdviceContent(
                    advices,
                    com.akenory.planovo.ui.path.AdviceActions(onHide = { a, later -> hidden = a.id to later }),
                )
            }
        }
        compose.onNode(hasText(cat.name) and isHeading(), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Позже") and hasClickAction()).performClick()
        assertEquals("over:test" to true, hidden)
        compose.onNode(hasText("Не актуально") and hasClickAction()).performClick()
        assertEquals("over:test" to false, hidden)
    }

    @Test
    fun firstRunAsksAndLoansAreAChoice() {
        var answers: com.akenory.planovo.core.model.StartAnswers? = null
        show {
            com.akenory.planovo.ui.FirstRunScreen(
                com.akenory.planovo.ui.FileActions(pickFile = {}, saveCopy = {}),
                onStart = { answers = it },
                onDemo = {},
            )
        }
        compose.onNode(hasText("Попробовать на примере") and hasClickAction()).assertExists()
        compose.onNode(hasText("Начать с нуля") and hasClickAction()).performClick()
        compose.onNode(hasText("Сколько денег сейчас", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performTextInput("30000")
        compose.onNode(hasText("приходит в месяц", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performTextInput("90000")
        val yes = compose.onNode(hasText("Да") and SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton), useUnmergedTree = false)
        yes.assertIsNotSelected()
        yes.performClick()
        yes.assertIsSelected()
        compose.onNode(hasText("Платежи по кредитам", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).performTextInput("8000")
        compose.onNode(hasText("Готово") and hasClickAction()).performClick()
        assertEquals(Money.rub(30_000), answers?.balance)
        assertEquals(Money.rub(90_000), answers?.income)
        assertEquals(Money.rub(8_000), answers?.loanPayment)
        assertEquals(null, answers?.spend)
    }
    @Test
    fun friendsSortIsAChoiceAndChallengeAccepts() {
        val info = com.akenory.planovo.core.wire.FriendsInfo(
            sharing = true,
            cards = listOf(
                com.akenory.planovo.core.wire.FriendCard(1, "Паша и Аня", 3, 4, 17, "2026-10", 2, me = true),
                com.akenory.planovo.core.wire.FriendCard(2, "Коля и Оля", 5, 1, 9, "2026-10", 0),
            ),
            challenges = listOf(
                com.akenory.planovo.core.wire.ChallengeInfo(
                    7, "Без доставки еды", "2026-10",
                    listOf(com.akenory.planovo.core.wire.ChallengeMember(2, "Коля и Оля", failed = false)),
                ),
            ),
        )
        var sort: com.akenory.planovo.ui.path.FriendsSort? = null
        var joined: Long? = null
        show {
            Column {
                com.akenory.planovo.ui.path.FriendsContent(
                    com.akenory.planovo.ui.path.FriendsUi(inFamily = true, info = info),
                    com.akenory.planovo.ui.path.FriendsActions(onSort = { sort = it }, onJoin = { joined = it }),
                )
            }
        }
        val month = compose.onNode(hasText("Шаги за месяц") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        month.assertIsNotSelected()
        month.performClick()
        assertEquals(com.akenory.planovo.ui.path.FriendsSort.MONTH, sort)
        compose.onNode(hasText("Вызов: Без доставки еды") and isHeading(), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Принять") and hasClickAction() and androidx.compose.ui.test.isEnabled()).performClick()
        assertEquals(7L, joined)
    }
}

private fun com.akenory.planovo.core.model.Budget.looksLikeLoanRule(r: com.akenory.planovo.core.model.Rule): Boolean = looksLikeLoan(r)
