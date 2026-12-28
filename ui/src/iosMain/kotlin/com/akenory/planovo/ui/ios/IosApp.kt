@file:OptIn(ExperimentalForeignApi::class)

package com.akenory.planovo.ui.ios

import com.akenory.planovo.client.PlanovoApi
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.calc.planReminders
import com.akenory.planovo.core.calc.threatReminder
import com.akenory.planovo.core.calc.threatWithin
import com.akenory.planovo.core.io.CopyReason
import com.akenory.planovo.core.io.PlanovoDocument
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.sync.partnerNotice
import com.akenory.planovo.core.wire.FamilyInfo
import com.akenory.planovo.data.BudgetRepository
import com.akenory.planovo.data.IosData
import com.akenory.planovo.data.Received
import com.akenory.planovo.data.applicationSupport
import com.akenory.planovo.ui.AppEffects
import com.akenory.planovo.ui.CopyItem
import com.akenory.planovo.ui.CopyStore
import com.akenory.planovo.ui.CrashDevice
import com.akenory.planovo.ui.FileCrashStore
import com.akenory.planovo.ui.DevicePrefs
import com.akenory.planovo.ui.FileActions
import com.akenory.planovo.ui.OpenRequest
import com.akenory.planovo.ui.PlanovoModel
import com.akenory.planovo.ui.PrefsStore
import com.akenory.planovo.ui.ThemeMode
import com.akenory.planovo.sync.AccountStore
import com.akenory.planovo.sync.FamilySync
import com.akenory.planovo.sync.PeopleStore
import com.akenory.planovo.sync.SyncLog
import com.akenory.planovo.widget.markPassed
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIDevice
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIUserInterfaceStyle
import platform.posix.uname
import platform.posix.utsname
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.setUnhandledExceptionHook
import kotlin.native.terminateWithUnhandledException

/**
 * Planovo на iPhone: база (та же Room, что на Android), настройки телефона, копии перед заменой данных
 * и общая модель экрана ([PlanovoModel]) — одни на весь запуск приложения (шаг 12.2); уведомления, файлы,
 * автокопии, «Поделиться» и чистый лист в переключателе приложений — шаг 12.3.
 */
internal object IosApp {
    // Main.immediate, как viewModelScope на Android: правка из поля ввода сразу доходит до экрана в том же кадре.
    // С обычным Main экран на кадр получал старый текст — курсор в полях прыгал назад (код приглашения, 16.10).
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val data = IosData()
    val prefs = IosPrefs()
    private val effects = IosEffects(data.repository, prefs, scope)
    private val copies = IosCopies(data.repository)

    /**
     * Семья на iPhone (шаг 12.4) — тот же `FamilySync`, что на Android: вход по коду, семья, обмен, «есть новое»,
     * тихие пуши APNs. Вход и имена — в папке приложения без копии в iCloud, токен — в связке ключей.
     */
    val family: FamilySync by lazy {
        val dir = "${applicationSupport()}/sync"
        val accounts = AccountStore(IosTextFile("$dir/planovo-account.json"), KeychainVault)
        val http = HttpClient(Darwin) {
            engine {
                configureRequest { setTimeoutInterval(60.0) }
            }
        }
        val device = UIDevice.currentDevice
        FamilySync(
            repository = data.repository,
            safetyCopy = { copies.safetyCopy(it) },
            accounts = accounts,
            api = PlanovoApi(http, SERVER_URL, "ios/${Bundle.version}") { accounts.load()?.token },
            node = { data.repository.deviceId() },
            scope = scope,
            pushes = IosPushTokens,
            onReceived = ::afterForeignChanges,
            peopleStore = PeopleStore(IosTextFile("$dir/planovo-people.json")),
            log = SyncLog(IosTextFile("$dir/planovo-sync.log")),
            appInfo = "Planovo ${Bundle.version} (${Bundle.build}), ${device.systemName} ${device.systemVersion}, ${device.model}",
        )
    }

    /**
     * Отчёты о сбоях (этап 14.5) — в папке приложения без копии в iCloud, как вход в семью. Сбой Kotlin — отчёт
     * в файл, при следующем запуске Planovo спрашивает, отправить ли его. Падения в Swift видит TestFlight.
     */
    private val crashes: FileCrashStore by lazy {
        val dir = "${applicationSupport()}/sync"
        val device = UIDevice.currentDevice
        FileCrashStore(
            pendingFile = IosTextFile("$dir/planovo-crash.json"),
            queuedFile = IosTextFile("$dir/planovo-crash-queued.json"),
            device = CrashDevice("ios", Bundle.version, Bundle.build, machine(), "${device.systemName} ${device.systemVersion}"),
        ) { crashApi }
    }
    private val crashApi: PlanovoApi by lazy { PlanovoApi(HttpClient(Darwin), SERVER_URL, "ios/${Bundle.version}") }

    /** Модель iPhone: «iPhone15,2» (в симуляторе — «arm64»). */
    private fun machine(): String = memScoped {
        val info = alloc<utsname>()
        if (uname(info.ptr) == 0) info.machine.toKString() else "iPhone"
    }

    /** При запуске приложения (из Swift — до первого экрана): уведомления должны знать, куда вести касание. */
    @OptIn(ExperimentalNativeApi::class)
    fun start() {
        val store = crashes
        // Необработанная ошибка Kotlin: отчёт — в файл, дальше приложение закрывается (как и без обработчика).
        setUnhandledExceptionHook { error ->
            store.record(error)
            terminateWithUnhandledException(error)
        }
        IosNotifications.onOpen = { model.open(it) }
        IosNotifications.onPassed = ::markPassed
        IosNotifications.start()
    }

    val model: PlanovoModel by lazy {
        val model = PlanovoModel(scope, data.repository, prefs, copies, effects, family, IosAppleSignIn, crashes = crashes)
        val center = NSNotificationCenter.defaultCenter
        // Вернулись в приложение — пересчёт «от сегодня» (мог наступить новый день), разрешение на уведомления
        // (могли поменять в настройках iPhone), напоминания заново, автокопия, если пора, обмен с семьёй.
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) {
            applyWidgetMarks()
            model.refreshToday()
            IosNotifications.refreshAllowed()
            effects.reschedule()
            autoBackupIfDue()
            model.syncFamily()
        }
        // Пока Planovo на экране — «есть новое» от сервера семьи: правка с другого телефона появляется за секунды.
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
            model.familyVisible(true)
        }
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) {
            model.familyVisible(false)
        }
        // «Скрывать экран в переключателе»: пока Planovo не активен — чистый лист поверх сумм.
        center.addObserverForName(UIApplicationWillResignActiveNotification, null, NSOperationQueue.mainQueue) {
            val device = prefs.device()
            if (device.secure) SwitcherCover.show(dark(device.theme))
        }
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
            SwitcherCover.hide()
        }
        moveOldFile(data.repository)
        applyWidgetMarks()
        // Разрешение на уведомления — спрашиваем сами один раз (как на Android 13+), дальше — из настроек.
        if (!prefs.askedNotifications) {
            prefs.askedNotifications = true
            IosNotifications.ask(openSettingsIfDenied = false) { effects.reschedule() }
        }
        effects.reschedule()
        autoBackupIfDue()
        model.familyVisible(true)
        model.syncFamily()
        model
    }

    /**
     * Тихий пуш «в семье есть новое» (Planovo мог быть закрыт): забрать изменения. [done] — iPhone ждёт ответа
     * (не дольше 30 секунд): получили ли данные.
     */
    fun onRemotePush(head: Long?, done: (Boolean) -> Unit) {
        scope.launch {
            val ok = try {
                family.syncForPush(head)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            done(ok)
        }
    }

    /**
     * Приняли правки с других телефонов (как `PlanovoApplication.afterForeignChanges` на Android): «Угроза»
     * и напоминания — по новому прогнозу, крупные траты партнёра — уведомлением (если включено).
     */
    private suspend fun afterForeignChanges(got: Received, info: FamilyInfo?) {
        val budget = data.repository.load() ?: return
        val forecast = withContext(Dispatchers.Default) { Forecast(budget, today()) }
        effects.onForecast(forecast)
        if (got.spends.isEmpty() || !prefs.device().partnerSpends) return
        val names = info?.members?.associate { it.id to it.name.trim() }.orEmpty()
        val notice = partnerNotice(got.spends, forecast.today) { names[it]?.takeIf(String::isNotEmpty) ?: "Участник семьи" } ?: return
        IosNotifications.post(notice, got.spends.first().oneOffId)
    }

    /**
     * «Прошло» из уведомления (этап 25): Planovo мог быть закрыт, поэтому после правки сами обновляем напоминания,
     * «Угрозу» и виджеты и отдаём правку семье. [done] — iPhone ждёт ответа и потом снова усыпит приложение.
     */
    private fun markPassed(refs: List<String>, done: () -> Unit) {
        scope.launch {
            runCatching {
                val before = data.repository.load() ?: return@runCatching
                val change = Forecast(before, today()).markPassed(refs)
                if (!change.isEmpty) data.repository.apply(change)
                data.repository.load()?.let { effects.onForecast(Forecast(it, today())) }
                effects.awaitReschedule()
                withTimeoutOrNull(SEND_MS) { family.syncNow() }
            }
            done()
        }
    }

    /** «Прошло», отмеченное в виджете, пока Planovo был закрыт, — в базу. */
    private fun applyWidgetMarks() {
        scope.launch { runCatching { IosWidgets.applyMarks(data.repository, today()) } }
    }

    /** Ссылка из виджета (`planovo://open?to=feed:2026-10-16`) — открыть нужный экран. */
    fun openUrl(url: String) {
        // «Открыть в» / «Поделиться» → Planovo: файл выписки банка (этап 16).
        if (url.startsWith("file:")) {
            val file = NSURL.URLWithString(url) ?: return
            val name = file.lastPathComponent ?: "выписка"
            val bytes = IosFiles.readBytes(file)
            if (bytes == null) model.statements.failed(name, "не удалось прочитать файл") else model.statements.add(name, bytes)
            return
        }
        val to = url.substringAfter("to=", "").substringBefore('&')
        OpenRequest.parse(to.ifEmpty { null })?.let { model.open(it) }
    }

    /** Сервер Planovo (как на Android). */
    private const val SERVER_URL = "https://planovo-app.ru"

    /** Действия с файлами и системой для общих экранов. */
    fun files(notificationsAllowed: Boolean): FileActions = FileActions(
        pickFile = {
            IosFiles.pickFile(
                onPicked = { name, text -> model.work { model.offerLoad(name, PlanovoFile.read(text), CopyReason.LOAD_FILE) } },
                onError = model::notice,
            )
        },
        pickStatement = {
            IosFiles.pickStatement(
                onPicked = { name, bytes -> model.statements.add(name, bytes) },
                onError = model::notice,
            )
        },
        saveCopy = {
            model.work {
                val budget = data.repository.load() ?: throw IllegalStateException("Сохранять пока нечего — данных нет")
                val name = "Planovo-${today()}$EXT"
                IosFiles.export(name, encode(budget), onSaved = { model.notice("Копия сохранена") }, onError = model::notice)
            }
        },
        pickFolder = {
            IosFiles.pickFolder(
                onPicked = { bookmark, name ->
                    prefs.setBackupFolder(bookmark, name)
                    model.refreshDevice()
                    model.backupNow()
                },
                onError = model::notice,
            )
        },
        askNotifications = { IosNotifications.ask(openSettingsIfDenied = true) { effects.reschedule() } },
        notificationsAllowed = notificationsAllowed,
        exportCsv = { name, text -> IosFiles.export(name, text, onSaved = { model.notice("Файл сохранён") }, onError = model::notice) },
        iPhone = true,
    )

    /** Имя папки автокопий для показа. */
    fun folderName(): String? = prefs.backupFolderName

    /** Автокопия раз в неделю (ТЗ 9) — на iPhone при открытии Planovo, если папка выбрана и пора. */
    private fun autoBackupIfDue() {
        val device = prefs.device()
        if (device.backupFolder == null) return
        if (nowMillis() - device.lastAutoBackup < WEEK_MS - SLACK_MS) return
        scope.launch {
            effects.backupNow()
            model.refreshDevice()
        }
    }

    private fun dark(theme: ThemeMode): Boolean = when (theme) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> keyWindow()?.traitCollection?.userInterfaceStyle == UIUserInterfaceStyle.UIUserInterfaceStyleDark
    }

    /**
     * Первые сборки для iPhone (до базы) держали бюджет файлом planovo.json в «Документах»: данные из него —
     * в базу один раз, если база ещё пустая; файл после этого переименовывается (остаётся копией).
     */
    private fun moveOldFile(repository: BudgetRepository) {
        val file = Bundle.documents("planovo.json")
        val text = Bundle.readText(file) ?: return
        scope.launch {
            runCatching {
                if (repository.load() == null) repository.replaceAll(PlanovoFile.decode(text))
                NSFileManager.defaultManager.moveItemAtPath(file, toPath = Bundle.documents("planovo-old.json"), error = null)
            }
        }
    }

    /** Сколько ждать сервер семьи после «Прошло» в уведомлении; не успели — отдадим при следующем открытии. */
    private const val SEND_MS = 10_000L
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
    private const val SLACK_MS = 2L * 60 * 60 * 1000
}

private const val EXT = ".planovo.json"

/** Файл Planovo с текущими данными (копия, автокопия). */
private fun encode(budget: Budget): String =
    PlanovoFile.encode(budget, createdAt = nowLocal().toString(), source = "Planovo для iPhone ${Bundle.version}")

private fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** Сейчас по часам телефона, с точностью до секунды. */
private fun nowLocal(): LocalDateTime {
    val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    return LocalDateTime(t.year, t.monthNumber, t.dayOfMonth, t.hour, t.minute, t.second)
}

private fun today() = nowLocal().date

/**
 * Что делает приложение вокруг экранов (как `PlanovoApplication` на Android): напоминания на полтора месяца вперёд
 * после каждой правки и смены настроек, «Угроза» сразу, автокопия. Виджеты — шаг 12.6.
 */
private class IosEffects(
    private val repository: BudgetRepository,
    private val prefs: IosPrefs,
    private val scope: CoroutineScope,
) : AppEffects {
    private var planning: Job? = null

    override fun onForecast(forecast: Forecast) {
        checkThreat(forecast)
        reschedule()
        IosWidgets.write(forecast.budget, forecast.today, prefs.hideAmounts)
    }

    /** «Глаз» — виджеты тоже со скрытыми суммами (или снова с суммами). */
    override fun onWidgetsChanged() {
        scope.launch { IosWidgets.write(repository.load(), today(), prefs.hideAmounts) }
    }

    override fun onReminderChanged(kind: ReminderKind) = reschedule()

    /** Напоминания заново — не чаще, чем раз в полсекунды подряд идущих правок. */
    fun reschedule() {
        planning?.cancel()
        planning = scope.launch {
            delay(500)
            val budget = repository.load()
            if (budget == null) {
                IosNotifications.replace(emptyList())
                return@launch
            }
            val device = prefs.device()
            val last = repository.lastEditedAt()?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.currentSystemDefault()).date }
            val plan = withContext(Dispatchers.Default) {
                planReminders(
                    budget, nowLocal(), ReminderKind.entries.filter { device.isOn(it) }.toSet(), { device.timeOf(it) }, last,
                    weekDay = device.weekDay,
                )
            }
            IosNotifications.replace(plan)
        }
    }

    /** Дождаться [reschedule]: приложение, разбуженное кнопкой уведомления, сразу после ответа снова уснёт. */
    suspend fun awaitReschedule() {
        planning?.join()
    }

    /** «Угроза» (ТЗ 8): когда прогноз впервые уходит ниже «минус лимит» в ближайшие 30 дней — сразу. */
    private fun checkThreat(f: Forecast) {
        val previous = prefs.threatDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (prefs.device().isOn(ReminderKind.THREAT)) f.threatReminder(previous)?.let { IosNotifications.post(it) }
        prefs.threatDate = f.threatWithin()?.date?.toString()
    }

    /** Автокопия в выбранную папку: последние 8, ручные копии не трогаются. Ошибка — текстом. */
    override suspend fun backupNow(): String? {
        val bookmark = prefs.device().backupFolder ?: return "Папка для копий не выбрана"
        val error = try {
            val budget = repository.load() ?: throw IllegalStateException("Сохранять пока нечего — данных нет")
            val text = encode(budget)
            withContext(Dispatchers.IO) { IosFiles.writeToFolder(bookmark, "$AUTO_PREFIX${today()}$EXT", text, AUTO_PREFIX, keep = 8) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: e::class.simpleName ?: "Ошибка"
        }
        prefs.setAutoBackupResult(nowMillis(), error)
        return error
    }

    private companion object {
        const val AUTO_PREFIX = "Planovo-auto-"
    }
}

/** Настройки телефона — NSUserDefaults (помнятся между запусками, в копию бюджета не идут). */
internal class IosPrefs : PrefsStore {
    private val d = NSUserDefaults.standardUserDefaults

    override var hideAmounts: Boolean
        get() = d.boolForKey(HIDE_AMOUNTS)
        set(value) = d.setBool(value, HIDE_AMOUNTS)

    override var monthView: Boolean
        get() = d.boolForKey(MONTH_VIEW)
        set(value) = d.setBool(value, MONTH_VIEW)

    override var chartRange: String?
        get() = d.stringForKey(CHART_RANGE)
        set(value) = d.setObject(value, CHART_RANGE)

    override fun device(): DevicePrefs = DevicePrefs(
        theme = ThemeMode.entries.firstOrNull { it.name == d.stringForKey(THEME) } ?: ThemeMode.SYSTEM,
        reminders = ReminderKind.entries.associateWith { bool(REMINDER_ON + it.name, true) },
        reminderTimes = ReminderKind.entries.associateWith { k ->
            d.objectForKey(REMINDER_TIME + k.name)?.let { d.integerForKey(REMINDER_TIME + k.name).toInt() }
                ?: DevicePrefs.DEFAULT_TIMES[k] ?: (9 * 60)
        },
        backupFolder = d.stringForKey(BACKUP_FOLDER),
        lastAutoBackup = d.doubleForKey(LAST_AUTO_BACKUP).toLong(),
        autoBackupError = d.stringForKey(AUTO_BACKUP_ERROR),
        secure = d.boolForKey(SECURE),
        partnerSpends = d.boolForKey(PARTNER_SPENDS),
        detailedHome = d.boolForKey(DETAILED_HOME),
        weekDay = if (d.objectForKey(WEEK_DAY) == null) 7 else d.integerForKey(WEEK_DAY).toInt().coerceIn(1, 7),
        resultsSeen = d.stringForKey(RESULTS_SEEN) ?: "",
        ownAccounts = d.stringForKey(OWN_ACCOUNTS)?.split('\n')?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
        adviceHidden = d.stringForKey(ADVICE_HIDDEN)?.split('\n')?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
    )

    /** Папка автокопий — закладка «Файлов» (base64) и её имя для показа. */
    fun setBackupFolder(bookmark: String, name: String) {
        d.setObject(bookmark, BACKUP_FOLDER)
        d.setObject(name, BACKUP_FOLDER_NAME)
    }

    val backupFolderName: String? get() = d.stringForKey(BACKUP_FOLDER_NAME)

    fun setAutoBackupResult(at: Long, error: String?) {
        if (error == null) d.setDouble(at.toDouble(), LAST_AUTO_BACKUP)
        d.setObject(error, AUTO_BACKUP_ERROR)
    }

    /** Последняя замеченная «угроза» — дата первого дня ниже «минус лимит» (чтобы напомнить один раз). */
    var threatDate: String?
        get() = d.stringForKey(THREAT_DATE)
        set(value) = d.setObject(value, THREAT_DATE)

    /** Спрашивали ли разрешение на уведомления — спрашиваем сами один раз. */
    var askedNotifications: Boolean
        get() = d.boolForKey(ASKED_NOTIFICATIONS)
        set(value) = d.setBool(value, ASKED_NOTIFICATIONS)

    override fun setTheme(mode: ThemeMode) = d.setObject(mode.name, THEME)
    override fun setSecure(on: Boolean) = d.setBool(on, SECURE)
    override fun setPartnerSpends(on: Boolean) = d.setBool(on, PARTNER_SPENDS)
    override fun setDetailedHome(on: Boolean) = d.setBool(on, DETAILED_HOME)
    override fun setWeekDay(day: Int) = d.setInteger(day.coerceIn(1, 7).toLong(), WEEK_DAY)
    override fun setResultsSeen(month: String) = d.setObject(month, RESULTS_SEEN)
    override fun setOwnAccounts(keys: Set<String>) = d.setObject(keys.joinToString("\n"), OWN_ACCOUNTS)
    override fun setAdviceHidden(entries: Set<String>) = d.setObject(entries.joinToString("\n"), ADVICE_HIDDEN)
    override fun importDraft(): String? = d.stringForKey(IMPORT_DRAFT)
    override fun setImportDraft(text: String?) = if (text == null) d.removeObjectForKey(IMPORT_DRAFT) else d.setObject(text, IMPORT_DRAFT)
    override fun setReminder(kind: ReminderKind, on: Boolean) = d.setBool(on, REMINDER_ON + kind.name)
    override fun setReminderTime(kind: ReminderKind, minutes: Int) = d.setInteger(minutes.toLong(), REMINDER_TIME + kind.name)

    private fun bool(key: String, default: Boolean): Boolean = if (d.objectForKey(key) == null) default else d.boolForKey(key)

    private companion object {
        const val HIDE_AMOUNTS = "hideAmounts"
        const val MONTH_VIEW = "monthView"
        const val CHART_RANGE = "chartRange"
        const val THEME = "theme"
        const val SECURE = "secure"
        const val PARTNER_SPENDS = "partnerSpends"
        const val DETAILED_HOME = "detailedHome"
        const val WEEK_DAY = "weekReviewDay"
        const val RESULTS_SEEN = "monthResultsSeen"
        const val OWN_ACCOUNTS = "statementOwnAccounts"
        const val ADVICE_HIDDEN = "adviceHidden"
        const val IMPORT_DRAFT = "statementDraft"
        const val REMINDER_ON = "reminderOn_"
        const val REMINDER_TIME = "reminderTime_"
        const val BACKUP_FOLDER = "backupFolder"
        const val BACKUP_FOLDER_NAME = "backupFolderName"
        const val LAST_AUTO_BACKUP = "lastAutoBackup"
        const val AUTO_BACKUP_ERROR = "autoBackupError"
        const val THREAT_DATE = "threatDate"
        const val ASKED_NOTIFICATIONS = "askedNotifications"
    }
}

/**
 * Копии перед заменой данных (ТЗ 9) — файлы Planovo в папке приложения (Application Support/backups),
 * как во внутренней памяти на Android: те же имена, последние [keep].
 */
private class IosCopies(private val repository: BudgetRepository, private val keep: Int = 10) : CopyStore {
    private val dir = "${applicationSupport()}/backups"
    private val files = NSFileManager.defaultManager

    override suspend fun list(): List<CopyItem> = withContext(Dispatchers.IO) { scan() }

    override suspend fun read(item: CopyItem): PlanovoDocument = withContext(Dispatchers.IO) {
        val text = Bundle.readText(item.key) ?: throw IllegalStateException("Копии уже нет")
        PlanovoFile.read(text)
    }

    override suspend fun replaceWith(budget: Budget, reason: CopyReason): CopyItem? = withContext(Dispatchers.IO) {
        val copy = repository.load()?.let { write(it, reason) }
        repository.replaceAll(budget.withBuiltInCalendar())
        copy
    }

    /** Копия текущих данных — перед семьёй (создание, загрузка её данных); данных нет — ничего. */
    suspend fun safetyCopy(reason: CopyReason) {
        withContext(Dispatchers.IO) { repository.load()?.let { write(it, reason) } }
    }

    private fun write(budget: Budget, reason: CopyReason): CopyItem {
        files.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        val at = now()
        val stamp = "${at.date}_${two(at.hour)}-${two(at.minute)}-${two(at.second)}"
        var path = "$dir/$stamp-${reason.code}$EXT"
        var n = 2
        while (files.fileExistsAtPath(path)) path = "$dir/$stamp-${reason.code}-${n++}$EXT"
        val text = PlanovoFile.encode(budget, createdAt = at.toString(), source = "Planovo для iPhone ${Bundle.version}")
        check(Bundle.writeText(path, text)) { "Не удалось сохранить копию" }
        scan().drop(keep).forEach { files.removeItemAtPath(it.key, error = null) }
        return CopyItem(path, at, reason)
    }

    /** Копии, новые сверху. */
    private fun scan(): List<CopyItem> =
        (files.contentsOfDirectoryAtPath(dir, error = null) ?: emptyList<Any>())
            .mapNotNull { it as? String }
            .sortedDescending()
            .mapNotNull { name ->
                val m = NAME.matchEntire(name) ?: return@mapNotNull null
                val at = runCatching { LocalDateTime.parse(m.groupValues[1].replace('_', 'T').let(::fixTime)) }.getOrNull()
                    ?: return@mapNotNull null
                CopyItem("$dir/$name", at, CopyReason.of(m.groupValues[2]))
            }

    private fun now(): LocalDateTime {
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        return LocalDateTime(t.year, t.monthNumber, t.dayOfMonth, t.hour, t.minute, t.second)
    }

    private fun two(v: Int) = v.toString().padStart(2, '0')

    private companion object {
        const val EXT = ".planovo.json"
        val NAME = Regex("""(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2})-([a-z]+)(?:-\d+)?\.planovo\.json""")

        /** «2026-10-15T04-30-12» → «2026-10-15T04:30:12». */
        fun fixTime(s: String): String = s.substring(0, 11) + s.substring(11).replace('-', ':')
    }
}
