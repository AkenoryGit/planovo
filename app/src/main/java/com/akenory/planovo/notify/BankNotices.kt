package com.akenory.planovo.notify

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.akenory.planovo.core.statement.BankNotice
import com.akenory.planovo.core.statement.StatementLine
import com.akenory.planovo.ui.statement.BankApp
import com.akenory.planovo.ui.statement.BankNoticesState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId

// Траты из уведомлений банков (этап 19). Читаем только приложения, названные банком; из уведомления берём
// разобранную трату (дата, сумма, описание) — текст не храним. Пока приложение не названо банком, о нём
// помним только имя («это банк?»), трату не сохраняем.

/** Очередь трат и ответы «это банк» — SharedPreferences этого телефона (в копии и обмен не идут). */
class BankNoticeStore private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("bank_notices", Context.MODE_PRIVATE)

    /** Можно ли читать уведомления (система). */
    fun access(): Boolean = NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName)

    fun state(): BankNoticesState = BankNoticesState(
        access = access(),
        apps = apps().map { (pkg, label) -> BankApp(pkg, label, isBank(pkg)) },
    )

    /** Приложения, приславшие уведомление с суммой: пакет → имя. */
    private fun apps(): Map<String, String> = prefs.getStringSet(APPS, null).orEmpty().mapNotNull { e ->
        e.split('\t', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
    }.toMap()

    /** true — банк, false — не банк, null — не спрашивали. */
    fun isBank(pkg: String): Boolean? = when {
        pkg in prefs.getStringSet(BANKS, null).orEmpty() -> true
        pkg in prefs.getStringSet(NOT_BANKS, null).orEmpty() -> false
        else -> null
    }

    @Synchronized
    fun setBank(pkg: String, bank: Boolean) {
        val banks = prefs.getStringSet(BANKS, null).orEmpty().toMutableSet()
        val not = prefs.getStringSet(NOT_BANKS, null).orEmpty().toMutableSet()
        if (bank) { banks += pkg; not -= pkg } else { not += pkg; banks -= pkg }
        prefs.edit().putStringSet(BANKS, banks).putStringSet(NOT_BANKS, not).apply()
        changed()
    }

    @Synchronized
    fun addApp(pkg: String, label: String) {
        val all = apps()
        if (pkg in all) return
        prefs.edit().putStringSet(APPS, (all + (pkg to label)).map { "${it.key}\t${it.value}" }.toSet()).apply()
        changed()
    }

    @Synchronized
    fun add(line: StatementLine) {
        val q = prefs.getStringSet(QUEUE, null).orEmpty()
        prefs.edit().putStringSet(QUEUE, q + BankNotice.encode(line)).apply()
    }

    /** Забрать накопленные траты в разбор (очередь очищается). */
    @Synchronized
    fun take(): List<StatementLine> {
        val q = prefs.getStringSet(QUEUE, null).orEmpty()
        if (q.isEmpty()) return emptyList()
        prefs.edit().remove(QUEUE).apply()
        return q.mapNotNull { BankNotice.decode(it) }
    }

    private fun changed() {
        flow.value = state()
    }

    /** Перечитать (вернулись из системных настроек доступа). */
    fun refresh() = changed()

    val states: StateFlow<BankNoticesState> get() = flow.asStateFlow()

    init {
        if (!loaded) {
            loaded = true
            flow.value = state()
        }
    }

    companion object {
        private const val APPS = "apps"
        private const val BANKS = "banks"
        private const val NOT_BANKS = "not_banks"
        private const val QUEUE = "queue"

        /** Общее состояние для экрана настроек (сервис и экран — в одном процессе). */
        private val flow = MutableStateFlow(BankNoticesState())
        @Volatile private var loaded = false
        @Volatile private var instance: BankNoticeStore? = null

        /** Один на процесс: сервис и экран пишут в одну очередь. */
        fun get(context: Context): BankNoticeStore =
            instance ?: synchronized(this) { instance ?: BankNoticeStore(context).also { instance = it } }

        /** Системное окно «Доступ к уведомлениям». */
        fun openAccess(context: Context) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        fun component(context: Context) = ComponentName(context, BankListener::class.java)
    }
}

/** Сервис чтения уведомлений: трата из уведомления банка — в очередь; на главной — «ждут вас». */
class BankListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_PROGRESS) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val date = Instant.ofEpochMilli(sbn.postTime).atZone(ZoneId.systemDefault()).toLocalDate()
        val day = kotlinx.datetime.LocalDate(date.year, date.monthValue, date.dayOfMonth)
        val line = runCatching { BankNotice.parse(title, text, day) }.getOrNull() ?: return
        val store = BankNoticeStore.get(this)
        when (store.isBank(sbn.packageName)) {
            true -> store.add(line)
            false -> Unit
            null -> store.addApp(sbn.packageName, label(sbn.packageName))
        }
    }

    private fun label(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}
