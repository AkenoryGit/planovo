package com.akenory.planovo

import android.app.Application
import android.os.Build
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.data.PlanovoData
import com.akenory.planovo.notify.AutoBackup
import com.akenory.planovo.notify.Notifier
import com.akenory.planovo.notify.Scheduler
import com.akenory.planovo.notify.Threats
import com.akenory.planovo.notify.today
import com.akenory.planovo.client.PlanovoApi
import com.akenory.planovo.core.sync.partnerNotice
import com.akenory.planovo.core.wire.FamilyInfo
import com.akenory.planovo.data.Received
import com.akenory.planovo.sync.AccountStore
import com.akenory.planovo.sync.FamilySync
import com.akenory.planovo.sync.FirebasePush
import com.akenory.planovo.sync.KeystoreVault
import com.akenory.planovo.sync.PeopleStore
import com.akenory.planovo.sync.SyncLog
import android.net.ConnectivityManager
import android.net.Network
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.File
import java.util.concurrent.TimeUnit
import com.akenory.planovo.sync.FileText
import com.akenory.planovo.ui.AppEffects
import com.akenory.planovo.ui.CrashDevice
import com.akenory.planovo.ui.FileCrashStore
import com.akenory.planovo.ui.UiPrefs
import com.akenory.planovo.widget.Widgets
import com.akenory.planovo.widget.markPassed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.system.exitProcess

/**
 * Приложение: одно хранилище данных на всё приложение. При запуске — каналы уведомлений и расписание;
 * после каждой правки — виджеты и проверка «Угрозы» ([AppEffects]); после правок с других телефонов
 * семьи — то же и уведомление о крупной трате партнёра (если включено).
 */
class PlanovoApplication : Application(), AppEffects {
    val data: PlanovoData by lazy { PlanovoData(this, "Planovo ${BuildConfig.VERSION_NAME}") }
    val uiPrefs: UiPrefs by lazy { UiPrefs(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Семья и обмен с сервером (этап 11). Без входа в сеть не ходит. */
    val family: FamilySync by lazy {
        val accounts = AccountStore(accountFile, KeystoreVault())
        val http = HttpClient(OkHttp) {
            engine {
                config {
                    connectTimeout(15, TimeUnit.SECONDS)
                    readTimeout(60, TimeUnit.SECONDS)
                    writeTimeout(60, TimeUnit.SECONDS)
                    // «Есть новое» (WebSocket): пинг раз в 20 с — оборванное соединение видно сразу.
                    pingInterval(20, TimeUnit.SECONDS)
                }
            }
        }
        FamilySync(
            repository = data.repository,
            safetyCopy = { data.backups.safetyCopy(it) },
            accounts = accounts,
            api = PlanovoApi(http, BuildConfig.SERVER_URL, "android/${BuildConfig.VERSION_NAME}") { accounts.load()?.token },
            node = { data.repository.deviceId() },
            scope = scope,
            pushes = if (FirebasePush.configured) FirebasePush(this) else null,
            onReceived = ::afterForeignChanges,
            peopleStore = PeopleStore(File(noBackupFilesDir, "planovo-people.json")),
            log = SyncLog(File(noBackupFilesDir, "planovo-sync.log")),
            appInfo = "Planovo ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}",
        )
    }

    /**
     * Отчёты о сбоях (этап 14.5): обработчик сбоя кладёт отчёт в файл (noBackupFilesDir), при следующем запуске
     * Planovo спрашивает, отправить ли его. Отправка — без входа и только после «Отправить».
     */
    val crashes: FileCrashStore by lazy {
        FileCrashStore(
            pendingFile = FileText(File(noBackupFilesDir, "planovo-crash.json")),
            queuedFile = FileText(File(noBackupFilesDir, "planovo-crash-queued.json")),
            device = CrashDevice(
                platform = "android",
                version = BuildConfig.VERSION_NAME,
                build = BuildConfig.VERSION_CODE,
                device = "${Build.MANUFACTURER} ${Build.MODEL}",
                os = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            ),
        ) { crashApi }
    }
    private val crashApi: PlanovoApi by lazy {
        PlanovoApi(HttpClient(OkHttp), BuildConfig.SERVER_URL, "android/${BuildConfig.VERSION_NAME}")
    }

    /** Вход в семью на этом телефоне (файл — в noBackupFilesDir: на новый телефон не переносится). */
    private val accountFile: File get() = File(noBackupFilesDir, "planovo-account.json")
    private val threatLock = Mutex()

    /** «Глаз» для виджетов: меняется — виджеты перерисовываются сами, пока открыты. */
    val hideAmounts: MutableStateFlow<Boolean> by lazy { MutableStateFlow(uiPrefs.hideAmounts) }

    /** Проверка «Угрозы» — строго по одной: иначе старый прогноз мог бы записать свою дату последним. */
    suspend fun checkThreat(forecast: Forecast) {
        threatLock.withLock { runCatching { Threats.check(this, uiPrefs, forecast) } }
    }

    /** В тестах (Robolectric) расписание и виджеты не трогаем. */
    private val robolectric: Boolean get() = Build.FINGERPRINT == "robolectric"

    override fun onCreate() {
        super.onCreate()
        if (robolectric) return
        // Сбой — отчёт в файл, дальше Android закрывает приложение как обычно (окно «Приложение остановлено»).
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            crashes.record(error)
            if (system != null) {
                system.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
        }
        runCatching { Notifier.createChannels(this) }
        runCatching { Scheduler.ensureAll(this, uiPrefs.device()) }
        // Тихие пуши приходят и к закрытому приложению — Firebase нужен с запуска, но только вошедшим
        // (без входа Planovo в сеть не ходит).
        if (FirebasePush.configured && accountFile.exists()) FirebasePush.start(this)
        // Сеть вернулась — ждущие правки уходят сразу, «есть новое» переподключается (только у вошедших).
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (accountFile.exists()) family.onNetworkAvailable()
                }
            })
        }
    }

    /**
     * Приняли правки с других телефонов семьи (приложение могло быть закрыто — пуш): прогноз заново,
     * «Угроза», виджеты и — если включено — уведомление о крупной трате партнёра.
     */
    private suspend fun afterForeignChanges(got: Received, family: FamilyInfo?) {
        if (robolectric) return
        val budget = data.repository.load() ?: return
        val forecast = Forecast(budget, today())
        checkThreat(forecast)
        runCatching { Widgets.updateAll(this) }
        if (got.spends.isEmpty() || !uiPrefs.device().partnerSpends) return
        val names = family?.members?.associate { it.id to it.name.trim() }.orEmpty()
        val notice = partnerNotice(got.spends, forecast.today) { names[it]?.takeIf(String::isNotEmpty) ?: "Участник семьи" } ?: return
        Notifier.post(this, notice, (got.spends.first().oneOffId and 0xFFFFF).toInt())
    }

    /**
     * «Прошло» из уведомления: Planovo может быть закрыт, поэтому после правки сами делаем то, что обычно делает
     * открытое приложение, — «Угроза», виджеты и отдать правку семье. [done] — записалось ли.
     */
    fun markPassed(refs: List<String>, done: (Boolean) -> Unit) {
        scope.launch {
            val saved = runCatching {
                val budget = data.repository.load() ?: return@runCatching
                val change = Forecast(budget, today()).markPassed(refs)
                if (!change.isEmpty) data.repository.apply(change)
            }.isSuccess
            if (saved && !robolectric) {
                runCatching { data.repository.load()?.let { checkThreat(Forecast(it, today())) } }
                runCatching { Widgets.updateAll(this@PlanovoApplication) }
                // Без ответа сервера уведомление не держим: не вышло сейчас — уйдёт при следующем открытии.
                if (accountFile.exists()) runCatching { withTimeoutOrNull(SEND_MS) { family.syncNow() } }
            }
            done(saved)
        }
    }

    override fun onForecast(forecast: Forecast) {
        if (robolectric) return
        scope.launch {
            checkThreat(forecast)
            runCatching { Widgets.updateAll(this@PlanovoApplication) }
        }
    }

    override fun onWidgetsChanged() {
        hideAmounts.value = uiPrefs.hideAmounts
        if (robolectric) return
        scope.launch { runCatching { Widgets.updateAll(this@PlanovoApplication) } }
    }

    override fun onReminderChanged(kind: ReminderKind) {
        if (robolectric) return
        runCatching { Scheduler.reschedule(this, kind, uiPrefs.device()) }
    }

    override suspend fun backupNow(): String? = AutoBackup.run(this)

    private companion object {
        /** Сколько ждать сервер семьи, пока Android держит закрытое приложение ради кнопки в уведомлении (всего — 10 с). */
        const val SEND_MS = 6_000L
    }
}
