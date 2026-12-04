package com.akenory.planovo.ui

import com.akenory.planovo.core.wire.CrashReport
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.home
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.calc.months
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.io.CopyReason
import com.akenory.planovo.core.io.PlanovoDocument
import com.akenory.planovo.core.io.PlanovoFileException
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.BudgetStats
import com.akenory.planovo.core.model.Defaults
import com.akenory.planovo.core.model.stats
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.data.BudgetRepository
import com.akenory.planovo.ui.edit.EditStore
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.statement.StatementImport
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.feed.buildFeed
import com.akenory.planovo.ui.home.ChartRange
import com.akenory.planovo.ui.more.AppleSignIn
import com.akenory.planovo.ui.more.FamilyBackend
import com.akenory.planovo.ui.more.FamilyModel
import com.akenory.planovo.ui.more.People
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/** Настройки и удобства телефона, которые помнятся между запусками (Android — SharedPreferences, iPhone — NSUserDefaults). */
interface PrefsStore {
    var hideAmounts: Boolean
    var monthView: Boolean

    /** Период графика на главной: имя из [ChartRange]. */
    var chartRange: String?

    fun device(): DevicePrefs
    fun setTheme(mode: ThemeMode)
    fun setSecure(on: Boolean)
    fun setGrid(on: Boolean)
    fun setPartnerSpends(on: Boolean)
    fun setReminder(kind: ReminderKind, on: Boolean)
    fun setReminderTime(kind: ReminderKind, minutes: Int)
    fun setDetailedHome(on: Boolean)

    /** День недельного разбора: 1 — понедельник … 7 — воскресенье. */
    fun setWeekDay(day: Int)
    fun setResultsSeen(month: String)
    fun setOwnAccounts(keys: Set<String>)
    fun setAdviceHidden(entries: Set<String>)

    /** Незаконченный разбор выписки (текст [com.akenory.planovo.core.statement.ImportDraft]); null — нет. */
    fun importDraft(): String? = null
    fun setImportDraft(text: String?) {}
}

/**
 * Замена всех данных (загрузка файла, восстановление копии, «Начать с нуля») и копии перед ней (ТЗ 9:
 * «текущие данные перед этим сохраняются в отдельную копию»). На Android — файлы во внутренней памяти,
 * на iPhone — в папке приложения.
 */
interface CopyStore {
    /** Копии, новые сверху. */
    suspend fun list(): List<CopyItem>

    /** Что в копии [item]; не прочиталась — [PlanovoFileException]. */
    suspend fun read(item: CopyItem): PlanovoDocument

    /** Заменить все данные на [budget]; прежние (если были) — сначала в копию, её и вернуть. */
    suspend fun replaceWith(budget: Budget, reason: CopyReason): CopyItem?
}

/**
 * Модель экрана Planovo — общая для Android и iPhone (шаг 12.2): что показывать (прогноз, лента, месяцы,
 * история, кто правил), правки ([Editor]), загрузка и копии, настройки телефона, семья. Платформа даёт
 * [scope] (на Android — viewModelScope), базу [repository], настройки [prefs], копии [copyStore],
 * побочные эффекты [effects] (виджеты, «Угроза», расписание, автокопия) и семью [familyBackend].
 * Системные окна (выбор файла, «Поделиться») — у платформы: они зовут [work], [offerLoad], [notice].
 */
class PlanovoModel(
    private val scope: CoroutineScope,
    private val repository: BudgetRepository,
    private val prefs: PrefsStore,
    private val copyStore: CopyStore,
    private val effects: AppEffects = AppEffects.None,
    private val familyBackend: FamilyBackend? = null,
    /** «Вход с Apple» (iPhone); null — нет. */
    private val appleSignIn: AppleSignIn? = null,
    /** «Есть новая версия» по релизам GitHub (Android, этап 14.3); null — нет (iPhone, тесты). */
    updates: UpdateSource? = null,
    /** Отчёты о сбоях (этап 14.5); null — нет (тесты). */
    crashes: CrashStore? = null,
) : AppModel {
    private val today = MutableStateFlow(currentDate())

    override val state: StateFlow<AppState> = repository.forecast(today)
        .map { f -> if (f == null) AppState.Empty else ready(f) }
        // Новый прогноз — виджеты и «Угроза» (ТЗ 8).
        .onEach { if (it is AppState.Ready) effects.onForecast(it.forecast) }
        // Сохранённый разбор выписки ждал данных бюджета — пересчитать.
        .onEach { if (it is AppState.Ready) statements.refresh() }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), AppState.Loading)

    private val _device = MutableStateFlow(prefs.device())

    /** Настройки этого телефона: тема, клетка, уведомления, автокопия (ТЗ 5.5). */
    override val device: StateFlow<DevicePrefs> = _device.asStateFlow()

    /** Платформа поменяла настройку сама (папка автокопий) — перечитать. */
    fun refreshDevice() {
        _device.value = prefs.device()
    }

    override fun setTheme(mode: ThemeMode) {
        prefs.setTheme(mode)
        refreshDevice()
    }

    override fun setGrid(on: Boolean) {
        prefs.setGrid(on)
        refreshDevice()
    }

    override fun setReminder(kind: ReminderKind, on: Boolean) {
        prefs.setReminder(kind, on)
        refreshDevice()
        effects.onReminderChanged(kind)
    }

    override fun setReminderTime(kind: ReminderKind, minutes: Int) {
        prefs.setReminderTime(kind, minutes)
        refreshDevice()
        effects.onReminderChanged(kind)
    }

    override fun backupNow() {
        scope.launch {
            _busy.value = true
            val error = try {
                effects.backupNow()
            } finally {
                _busy.value = false
            }
            refreshDevice()
            message(error?.let { "Автокопия не удалась: $it" } ?: "Копия сохранена в папку")
        }
    }

    override fun setSecure(on: Boolean) {
        prefs.setSecure(on)
        refreshDevice()
    }

    /** «Подробный вид» главной (этап 15а). */
    override fun setDetailedHome(on: Boolean) {
        prefs.setDetailedHome(on)
        refreshDevice()
    }

    /** День недельного разбора (этап 15а): напоминание переставляется. */
    override fun setWeekDay(day: Int) {
        prefs.setWeekDay(day)
        refreshDevice()
        effects.onReminderChanged(ReminderKind.WEEK_REVIEW)
    }

    /** Итоги месяца посмотрели («Отлично, дальше»): карточка на главной скрывается. */
    override fun setResultsSeen(month: String) {
        prefs.setResultsSeen(month)
        refreshDevice()
    }

    /** Совет [id] скрыть: «Позже» — до [until], «Не актуально» — насовсем (null). Старые «позже» чистятся. */
    override fun hideAdvice(id: String, until: kotlinx.datetime.LocalDate?, today: kotlinx.datetime.LocalDate) {
        val d = prefs.device()
        val keep = d.adviceHidden.filter { e ->
            val at = e.lastIndexOf('@')
            val key = if (at < 0) e else e.substring(0, at)
            key != id && (at < 0 || runCatching { kotlinx.datetime.LocalDate.parse(e.substring(at + 1)) > today }.getOrDefault(false))
        }.toSet()
        prefs.setAdviceHidden(keep + (if (until == null) id else "$id@$until"))
        refreshDevice()
    }

    /** «Крупные траты партнёра» — уведомление, когда другой участник семьи вносит крупную трату. */
    override fun setPartnerSpends(on: Boolean) {
        prefs.setPartnerSpends(on)
        refreshDevice()
    }

    private val _open = MutableStateFlow<OpenRequest?>(null)

    /** Экран, который просили открыть уведомление или виджет; null — ничего. */
    override val open: StateFlow<OpenRequest?> = _open.asStateFlow()

    fun open(request: OpenRequest?) {
        if (request != null) _open.value = request
    }

    override fun consumeOpen() {
        _open.value = null
    }

    /** Правки операций: быстрое добавление, карточка, отметки, «Отменить» (ТЗ 5.2, 5.3, 6). */
    override val editor = Editor(
        scope = scope,
        repository = object : EditStore {
            override suspend fun load(): Budget? = repository.load()
            override suspend fun apply(change: Change): Change = repository.apply(change)
        },
        today = { (state.value as? AppState.Ready)?.today },
        onError = { message(it) },
    )

    /** Разбор выписок банков (этап 16): «мой счёт» помнит этот телефон. */
    override val statements = StatementImport(
        scope = scope,
        load = { repository.load() },
        today = { (state.value as? AppState.Ready)?.today ?: today.value },
        ownAccounts = { prefs.device().ownAccounts },
        setOwnAccounts = { keys ->
            prefs.setOwnAccounts(keys)
            refreshDevice()
        },
        editor = editor,
        saved = prefs.importDraft(),
        save = prefs::setImportDraft,
    )

    private val _hideAmounts = MutableStateFlow(prefs.hideAmounts)

    /** «Глаз»: суммы скрыты точками (ТЗ 6). Помнится между запусками. */
    override val hideAmounts: StateFlow<Boolean> = _hideAmounts.asStateFlow()

    private val _monthView = MutableStateFlow(prefs.monthView)

    /** Лента или вид «Месяц» (ТЗ 5.2). */
    override val monthView: StateFlow<Boolean> = _monthView.asStateFlow()

    private val _chartRange = MutableStateFlow(
        ChartRange.entries.firstOrNull { it.name == prefs.chartRange } ?: ChartRange.M6,
    )

    /** Период графика на главной (ТЗ 5.1). Помнится между запусками. */
    override val chartRange: StateFlow<ChartRange> = _chartRange.asStateFlow()

    override fun setChartRange(range: ChartRange) {
        _chartRange.value = range
        prefs.chartRange = range.name
    }

    private val _pending = MutableStateFlow<PendingLoad?>(null)
    override val pending: StateFlow<PendingLoad?> = _pending.asStateFlow()

    private val _busy = MutableStateFlow(false)
    override val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _copies = MutableStateFlow<List<CopyItem>>(emptyList())

    /** Копии, сделанные перед заменой данных, — новые сверху. */
    override val copies: StateFlow<List<CopyItem>> = _copies.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    override val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        refreshCopies()
    }

    override fun toggleHideAmounts() {
        _hideAmounts.value = !_hideAmounts.value
        prefs.hideAmounts = _hideAmounts.value
        effects.onWidgetsChanged()
    }

    override fun setMonthView(month: Boolean) {
        _monthView.value = month
        prefs.monthView = month
    }

    /** Короткое сообщение внизу экрана. */
    fun notice(text: String) = message(text)

    /** Новый день — пересчёт «от сегодня» (вызывается при возврате в приложение); раз в сутки — нет ли новой версии. */
    fun refreshToday() {
        today.value = currentDate()
        updateChecker.auto()
    }

    private val updateChecker = UpdateChecker(scope, updates)
    override val update: StateFlow<UpdateUi> = updateChecker.state

    override fun checkUpdate() = updateChecker.manual()

    override fun updateLater() = updateChecker.later()

    private val crashReporter = CrashReporter(scope, crashes) { text -> message(text) }
    override val crash: StateFlow<CrashReport?> = crashReporter.asking

    init {
        // Прошлый раз закрылись с ошибкой — спросить; согласились, но не ушёл — отправить.
        crashReporter.start()
    }

    override fun sendCrash() = crashReporter.send()

    override fun dismissCrash() = crashReporter.dismiss()

    /** «Ещё» → «Семья» (этап 11): вход, семья, обмен; null — без сервера (тесты, iPhone до шага 12.4). */
    override val family: FamilyModel? = familyBackend?.let { FamilyModel(scope, it, appleSignIn) { text -> message(text) } }

    /** Вернулись в приложение — обменяться с семьёй (если телефон в семье). */
    fun syncFamily() {
        family?.syncNow()
    }

    /** Приложение на экране или нет — пока на экране, чужие правки приходят за секунды. */
    fun familyVisible(visible: Boolean) {
        familyBackend?.setVisible(visible)
    }

    /** Кто есть кто: имена участников и свои номера (без семьи — только этот телефон). */
    override val people: StateFlow<People> = familyBackend?.people ?: MutableStateFlow(People(me = setOf(repository.deviceId())))

    private val _history = MutableStateFlow(HistoryPage())
    override val history: StateFlow<HistoryPage> = _history.asStateFlow()

    /** Открыли «Историю изменений» — первая страница заново (могли прийти новые правки). */
    override fun openHistory() {
        _history.value = HistoryPage()
        scope.launch {
            val page = runCatching { repository.history(HISTORY_PAGE) }.getOrDefault(emptyList())
            _history.value = HistoryPage(page, more = page.size == HISTORY_PAGE, loading = false)
        }
    }

    /** «Показать ещё» — следующая страница, старше последней показанной. */
    override fun moreHistory() {
        val now = _history.value
        val last = now.entries.lastOrNull() ?: return
        if (now.loading || !now.more) return
        _history.value = now.copy(loading = true)
        scope.launch {
            val page = runCatching { repository.history(HISTORY_PAGE, before = last.hlc) }.getOrDefault(emptyList())
            _history.value = HistoryPage(now.entries + page, more = page.size == HISTORY_PAGE, loading = false)
        }
    }

    /**
     * Кто внёс и кто последним правил операцию открытой карточки — только когда телефон в семье
     * (без семьи всё внёс этот телефон). У регулярной — отметка этого раза, если она есть, иначе сама регулярная.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override val cardWho: StateFlow<WhoEdited?> = combine(editor.card, repository.familyFlow) { card, link -> card?.ref to link }
        .mapLatest { (ref, link) ->
            if (ref == null || link == null) return@mapLatest null
            val budget = repository.load() ?: return@mapLatest null
            val key = recordKey(ref, budget) ?: return@mapLatest null
            repository.version(key)?.let { WhoEdited(it.author, it.createdBy, it.hlc.millis) }
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    private fun recordKey(ref: OpRef, budget: Budget): String? = when (ref.source) {
        OperationSource.ONE_OFF -> RecordKey.oneOff(ref.sourceId)
        OperationSource.ADJUSTMENT -> RecordKey.adjustment(ref.sourceId)
        OperationSource.CUSHION -> RecordKey.cushionMove(ref.sourceId)
        OperationSource.RULE -> {
            val date = ref.nominalDate
            if (date != null && budget.edits.any { it.ruleId == ref.sourceId && it.originalDate == date }) {
                RecordKey.edit(EditKey(ref.sourceId, date))
            } else {
                RecordKey.rule(ref.sourceId)
            }
        }
    }

    /** Платформа прочитала файл [document] (системный выбор файла) — показать, что в нём, и спросить. */
    suspend fun offerLoad(title: String, document: PlanovoDocument, reason: CopyReason) {
        _pending.value = PendingLoad(
            title = title,
            createdAt = document.createdAt,
            source = document.source,
            budget = document.budget,
            reason = reason,
            current = currentStats(),
        )
    }

    /** Восстановить копию, сделанную перед заменой данных. */
    override fun onCopyChosen(item: CopyItem) = work {
        offerLoad("копия ${Fmt.dateTime(item.createdAt)}", copyStore.read(item), CopyReason.RESTORE_COPY)
    }

    override fun confirmLoad() {
        val p = _pending.value ?: return
        _pending.value = null
        work {
            val copy = copyStore.replaceWith(p.budget, p.reason)
            refreshCopies()
            val s = p.stats
            val saved = if (copy != null) " Прежние данные — в копии от ${Fmt.dateTime(copy.createdAt)}." else ""
            message("Загружено: регулярных ${s.rules}, разовых ${s.operations}.$saved")
        }
    }

    override fun cancelLoad() {
        _pending.value = null
    }

    /** Первый запуск, «Начать с нуля» (ТЗ 5.6, этап 20 — по ответам) или «Начать свой» после примера. */
    override fun startFromScratch(answers: com.akenory.planovo.core.model.StartAnswers) = work {
        val budget = Defaults.newBudget(currentDate(), answers)
        copyStore.replaceWith(budget, CopyReason.START_OVER)
        refreshCopies()
        message(if (budget.rules.isEmpty()) "Готово. Добавьте зарплаты и кредиты во вкладке «План»" else "Готово. План — примерный: уточните его во вкладке «План»")
    }

    /** «Попробовать на примере» (этап 20). */
    override fun startDemo() = work {
        copyStore.replaceWith(com.akenory.planovo.core.model.Demo.budget(currentDate()), CopyReason.START_OVER)
        refreshCopies()
        message("Это пример: Паша и Аня. Правьте смело — «Начать свой» вверху")
    }

    private fun ready(f: Forecast): AppState.Ready {
        val months = f.months().map { f.monthSummary(it) }
        val goals = f.budget.goals(f.today)
        return AppState.Ready(f, f.home(goals = goals), months, buildFeed(f, months), goals)
    }

    private suspend fun currentStats(): BudgetStats? = repository.load()?.stats

    private fun refreshCopies() {
        scope.launch {
            _copies.value = runCatching { copyStore.list() }.getOrDefault(emptyList())
        }
    }

    private fun message(text: String) {
        _messages.trySend(text)
    }

    /** Действие с данными или файлами: индикатор занятости и понятная ошибка вместо падения. */
    fun work(block: suspend () -> Unit) {
        scope.launch {
            _busy.value = true
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: PlanovoFileException) {
                message(e.message ?: "Не удалось прочитать файл")
            } catch (e: Exception) {
                message("Ошибка: ${e.message ?: e::class.simpleName}")
            } finally {
                _busy.value = false
            }
        }
    }

    private fun currentDate(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

    private companion object {
        const val HISTORY_PAGE = 100
    }
}
