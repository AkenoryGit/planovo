package com.akenory.planovo.sync

import com.akenory.planovo.client.ApiError
import com.akenory.planovo.client.PlanovoApi
import com.akenory.planovo.client.Syncer
import com.akenory.planovo.core.wire.AccountInfo
import com.akenory.planovo.core.wire.CodeSent
import com.akenory.planovo.core.wire.FamilyInfo
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.core.wire.LoginResponse
import com.akenory.planovo.data.BudgetRepository
import com.akenory.planovo.core.sync.FamilyLink
import com.akenory.planovo.data.Received
import com.akenory.planovo.core.io.CopyReason
import com.akenory.planovo.ui.more.FamilyBackend
import com.akenory.planovo.ui.more.People
import com.akenory.planovo.ui.more.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock

/** Токен тихих пушей этого телефона (на Android — Firebase, на iPhone — APNs). */
fun interface PushTokens {
    /** Включить пуши и получить токен; не вышло (нет Google Play или разрешения, нет связи) — null. */
    suspend fun token(): String?

    /** Аккаунт удалён — пуши выключить, токен забыть. */
    suspend fun forget() {}
}

/**
 * Семья на этом телефоне (этап 11 ТЗ «Planovo для двоих»; общая для Android и iPhone с шага 12.4): вход по коду,
 * создание семьи из своих данных, вход по приглашению, обмен с сервером. Без входа и без семьи ничего не делает —
 * Planovo работает как раньше.
 *
 * Когда обмен:
 * - при открытии приложения ([syncSoon]) и через пару секунд после своих правок;
 * - пока приложение на экране ([setVisible]) — по сигналу «есть новое» (WebSocket): чужая правка — за секунды;
 * - закрыто — по тихому пушу ([syncForPush], шаг 11.2): сервер будит телефон не чаще раза в 30 секунд.
 * Связи нет — правки ждут в базе, ничего не теряется.
 *
 * Приняли чужие правки — [onReceived] (виджеты, «Угроза», уведомление о крупной трате партнёра); имена
 * участников — для текста уведомления.
 *
 * Выход из семьи, удаление семьи и аккаунта (шаг 11.3): данные остаются на телефоне, обмен выключается.
 * Если телефон убрали из семьи или семью удалили на другом телефоне — узнаём при обмене и выходим так же.
 * Что происходило с обменом — в [log] (без сумм), для «Сообщить о проблеме».
 */
@OptIn(FlowPreview::class)
class FamilySync(
    private val repository: BudgetRepository,
    /** Копия своих данных перед семьёй (ТЗ: «ничего не теряется») — перед созданием семьи и перед загрузкой её данных. */
    private val safetyCopy: suspend (CopyReason) -> Unit,
    private val accounts: AccountStore,
    private val api: PlanovoApi,
    /** Номер этого телефона — сервер выдаёт токен телефону. */
    private val node: () -> Long,
    private val scope: CoroutineScope,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** Тихие пуши; null — в этой сборке не настроены (нет ключа Firebase), телефон узнаёт о новом при открытии. */
    private val pushes: PushTokens? = null,
    private val onReceived: suspend (Received, FamilyInfo?) -> Unit = { _, _ -> },
    /** Имена участников и свои номера — помним и после выхода (подписи в «Истории изменений»). */
    private val peopleStore: PeopleStore = PeopleStore(null),
    private val log: SyncLog = SyncLog(null),
    /** Версия приложения и телефон — первой строкой «Сообщить о проблеме». */
    private val appInfo: String = "",
) : FamilyBackend {
    private val _account = MutableStateFlow(accounts.load()?.account)
    override val account: StateFlow<AccountInfo?> = _account.asStateFlow()

    override val link: Flow<FamilyLink?> = repository.familyFlow

    private val _family = MutableStateFlow<FamilyInfo?>(null)
    override val family: StateFlow<FamilyInfo?> = _family.asStateFlow()

    private val _status = MutableStateFlow(SyncStatus())
    override val status: StateFlow<SyncStatus> = _status.asStateFlow()

    override val pending: Flow<Int> = repository.pendingFlow

    private val _people = MutableStateFlow(
        peopleStore.remember(
            names = accounts.load()?.account?.let { mapOf(it.id to it.name) }.orEmpty(),
            me = setOfNotNull(node(), accounts.load()?.account?.id),
        ),
    )
    override val people: StateFlow<People> = _people.asStateFlow()

    private val lock = Mutex()

    /** Сеть вернулась — переподключить «есть новое», не дожидаясь паузы. */
    private val liveKick = Channel<Unit>(Channel.CONFLATED)

    /** Номера «есть новое» с сервера: важен только последний. */
    private val heads = Channel<Long>(Channel.CONFLATED)
    private var liveJob: Job? = null
    private var stopJob: Job? = null

    init {
        // Свои правки в семье уходят на сервер через пару секунд после последней (без семьи — ждущих нет).
        scope.launch {
            repository.pendingFlow.filter { it > 0 }.debounce(EDIT_DELAY_MS).collect { syncNow() }
        }
        // «Есть новое»: номер больше нашего места в журнале семьи — забрать.
        scope.launch {
            for (head in heads) {
                try {
                    if (head > repository.cursor()) syncNow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // База не ответила — следующий сигнал или открытие приложения догонят.
                }
            }
        }
    }

    override suspend fun requestCode(email: String): CodeSent = api.requestCode(email.trim())

    override suspend fun signIn(email: String, code: String, name: String?) {
        signedIn(api.verify(email.trim(), code.filter(Char::isDigit), node(), name), "по коду")
    }

    override suspend fun signInWithApple(identityToken: String, name: String?) {
        signedIn(api.apple(identityToken, node(), name), "с Apple")
    }

    private suspend fun signedIn(login: LoginResponse, how: String) {
        accounts.save(SignedIn(login.token, login.account))
        _account.value = login.account
        rememberPeople(login.account)
        log.add("вход $how: человек ${login.account.id}, семья ${login.account.family ?: "—"}${if (login.restored) ", аккаунт возвращён" else ""}")
        _status.value = SyncStatus()
        runCatching { refreshFamily() }
        syncNow()
    }

    override suspend fun rename(name: String) {
        requireAccount()
        updateAccount(api.rename(name))
        runCatching { refreshFamily() }
    }

    /**
     * «Создать семью из своих данных»: семья на сервере, копия данных, весь бюджет — первой правкой журнала
     * семьи. Если семья уже создана, но данные не ушли (оборвалось посередине), — данные этого телефона
     * становятся её данными, пока журнал семьи пуст.
     */
    override suspend fun createFamily() {
        val me = requireAccount()
        val family = when (val existing = me.family) {
            null -> api.createFamily()
            else -> api.family(existing).also { check(it.head == 0L) { "Вы уже в семье — загрузите её данные" } }
        }
        updateAccount(me.copy(family = family.id))
        safetyCopy(CopyReason.CREATE_FAMILY)
        repository.startFamily(family.id, me.id)
        _family.value = family
        log.add("создана семья ${family.id} из данных телефона")
        syncNow()
    }

    override suspend fun joinByInvite(code: String) {
        val family = api.accept(code)
        updateAccount(requireAccount().copy(family = family.id))
        _family.value = family
        loadFamilyData()
    }

    /** Данные семьи на этот телефон: весь журнал семьи, копия своих данных, замена одной транзакцией. */
    override suspend fun loadFamilyData() {
        val me = requireAccount()
        val familyId = me.family ?: error("Вы пока не в семье")
        val journal = Syncer(api, repository).journal()
        if (journal.isEmpty()) error("В семье ещё нет данных — откройте Planovo на телефоне, где создавали семью, и дождитесь обмена")
        safetyCopy(CopyReason.JOIN_FAMILY)
        repository.joinFamily(familyId, me.id, journal)
        log.add("данные семьи $familyId загружены: правок в журнале ${journal.size}")
        _status.value = SyncStatus(lastOk = now())
        runCatching { refreshFamily() }
        // Теперь телефон в семье: будить его пушами.
        quietly { registerPush() }
    }

    override suspend fun invite(): InviteInfo {
        val familyId = repository.family()?.familyId ?: error("Этот телефон пока не в семье")
        return api.invite(familyId)
    }

    // ——— Друзья (этап 21) ———

    override suspend fun friends(month: String): com.akenory.planovo.core.wire.FriendsInfo = api.friends(month)

    override suspend fun publishFriendCard(card: com.akenory.planovo.core.wire.FriendCardRequest) {
        api.friendCard(card)
    }

    override suspend fun hideFriendCard() {
        api.hideFriendCard()
    }

    override suspend fun friendInvite(): InviteInfo = api.friendInvite()

    override suspend fun acceptFriend(code: String): com.akenory.planovo.core.wire.FriendsInfo = api.acceptFriend(code)

    override suspend fun removeFriend(familyId: Long) {
        api.removeFriend(familyId)
    }

    override suspend fun createChallenge(title: String, month: String) {
        api.challenge(title, month)
    }

    override suspend fun joinChallenge(id: Long) {
        api.joinChallenge(id)
    }

    override suspend fun challengeState(id: Long, failed: Boolean) {
        api.challengeState(id, failed)
    }

    override suspend fun refresh() {
        if (accounts.load() == null) return
        try {
            updateAccount(api.account())
            refreshFamily()
        } catch (e: ApiError) {
            onError(e)
        }
    }

    /** Обменяться в фоне (открыли приложение). */
    fun syncSoon() {
        scope.launch { syncNow() }
    }

    /** Отдать свои правки и забрать чужие — если телефон в семье и вход действует. По одному обмену за раз. */
    override suspend fun syncNow() {
        sync()
    }

    /**
     * Тихий пуш: в журнале семьи есть изменения до номера [head]. Уже всё забрано — ничего не делаем.
     * Ответ — обмен удался (или не нужен); нет — пусть попробует WorkManager, когда будет связь (на iPhone —
     * система узнаёт, что данных не получили).
     */
    suspend fun syncForPush(head: Long?): Boolean {
        if (repository.family() == null) return true
        if (head != null && head <= repository.cursor()) return true
        log.add(if (head != null) "пуш: в семье есть новое до $head" else "обмен в фоне (WorkManager)")
        return sync()
    }

    /** Сеть появилась: отдать ждущие правки и переподключить «есть новое». */
    fun onNetworkAvailable() {
        liveKick.trySend(Unit)
        scope.launch { if (repository.family() != null && repository.pending(1).isNotEmpty()) syncNow() }
    }

    /** Сменился токен пушей (Firebase выдал новый) — сообщить серверу при следующем обмене. */
    fun onNewPushToken() {
        accounts.setPushToken(null)
        syncSoon()
    }

    private suspend fun sync(): Boolean = lock.withLock {
        val link = repository.family() ?: return@withLock true
        val me = accounts.load()?.account ?: run {
            _status.update { it.copy(problem = "Вход устарел — войдите снова в «Ещё» → «Семья»") }
            return@withLock false
        }
        if (me.family != link.familyId) return@withLock true
        _status.update { it.copy(syncing = true) }
        try {
            val result = Syncer(api, repository).sync()
            _status.value = SyncStatus(lastOk = now())
            val got = repository.takeReceived()
            log.add("обмен: отдано ${result.sent}, получено ${result.received} (чужих ${got.changes}), журнал семьи до ${result.head}, место ${repository.cursor()}")
            if (got.changes > 0) afterReceived(got)
            quietly { registerPush() }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            log.add("обмен не удался: ${e.status} ${e.code}")
            if (e.familyGone) familyGone() else onError(e)
            false
        } catch (e: Exception) {
            log.add("обмен не удался: ${e::class.simpleName}")
            _status.update { it.copy(problem = "Ошибка обмена: ${e.message ?: e::class.simpleName}", offline = false) }
            false
        } finally {
            _status.update { it.copy(syncing = false) }
        }
    }

    /** Приняли чужие правки: виджеты, «Угроза», уведомление — с именами участников (нет — спросить сервер). */
    private suspend fun afterReceived(got: Received) {
        if (got.spends.isNotEmpty() && _family.value == null) runCatching { refreshFamily() }
        try {
            onReceived(got, _family.value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Виджет или уведомление не обновились — данные уже в базе, обновятся при следующем открытии.
        }
    }

    /** Необязательное (пуши): не вышло — не страшно, попробуем при следующем обмене. */
    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Без пушей телефон всё равно узнаёт о новом при открытии и по WebSocket.
        }
    }

    /** Токен пушей — серверу, если он его ещё не знает. Пуши не настроены — ничего. */
    private suspend fun registerPush() {
        val tokens = pushes ?: return
        val signed = accounts.load() ?: return
        // Google Play может долго молчать (нет связи) — обмен из-за этого не ждёт.
        val token = withTimeoutOrNull(PUSH_TOKEN_TIMEOUT_MS) { tokens.token() } ?: return
        if (token == signed.pushToken) return
        api.pushToken(token)
        accounts.setPushToken(token)
        log.add("токен пушей отправлен на сервер")
    }

    // ——— Выход из семьи, удаление семьи и аккаунта (шаг 11.3) ———

    /**
     * Выйти из семьи: сначала отдать свои правки (не вышло — не страшно), потом сервер, потом телефон —
     * данные и история остаются, обмен выключается. Сервер уже не считает нас в семье — тоже выход.
     */
    override suspend fun leaveFamily() = lock.withLock {
        val link = repository.family() ?: return@withLock
        val me = requireAccount()
        quietly { Syncer(api, repository).sync() }
        repository.takeReceived()
        try {
            api.removeMember(link.familyId, me.id)
        } catch (e: ApiError) {
            if (!e.familyGone && e.status != 404) throw e
        }
        leaveOnPhone(me.copy(family = null), "вышли из семьи ${link.familyId}")
    }

    /** Убрать участника [userId] (создатель семьи). Его телефон узнает об этом при следующем обмене. */
    override suspend fun removeMember(userId: Long) {
        val link = repository.family() ?: error("Этот телефон пока не в семье")
        api.removeMember(link.familyId, userId)
        log.add("из семьи убран участник $userId")
        refreshFamily()
    }

    /** Удалить семью у всех (создатель): журнал на сервере стирается, данные остаются в телефонах. */
    override suspend fun deleteFamily() = lock.withLock {
        val link = repository.family() ?: return@withLock
        val me = requireAccount()
        quietly { Syncer(api, repository).sync() }
        repository.takeReceived()
        api.deleteFamily(link.familyId)
        leaveOnPhone(me.copy(family = null), "семья ${link.familyId} удалена")
    }

    /**
     * Удалить аккаунт (требование Apple): напоследок отдать свои правки, сервер — удалить (телефоны выходят,
     * человек уходит из семьи), на телефоне — выйти из семьи и из аккаунта, пуши выключить. Данные остаются.
     */
    override suspend fun deleteAccount() = lock.withLock {
        requireAccount()
        if (repository.family() != null) {
            quietly { Syncer(api, repository).sync() }
            repository.takeReceived()
        }
        api.deleteAccount()
        repository.leaveFamily()
        accounts.clear()
        _account.value = null
        _family.value = null
        _status.value = SyncStatus()
        quietly { pushes?.forget() }
        log.add("аккаунт удалён; данные остались на телефоне")
    }

    /**
     * Сервер говорит «вы не в семье» (убрали, вышли на другом телефоне, семью удалили): уточнить у сервера
     * и, если так и есть, выйти из семьи на телефоне — данные остаются. Вызывать под [lock].
     */
    private suspend fun familyGone() {
        val link = repository.family() ?: return
        val account = try {
            api.account()
        } catch (e: ApiError) {
            onError(e)
            return
        }
        updateAccount(account)
        if (account.family == link.familyId) return
        leaveOnPhone(account, "сервер: телефон больше не в семье ${link.familyId}")
        _status.value = SyncStatus(problem = "Этот телефон больше не в семье — данные остались, обмен выключен")
    }

    private suspend fun leaveOnPhone(account: AccountInfo, why: String) {
        repository.leaveFamily()
        updateAccount(account)
        _family.value = null
        _status.value = SyncStatus()
        log.add(why)
    }

    /**
     * «Сообщить о проблеме»: версия, номера (не почта и не токены), место в журнале, ждущие правки и
     * последние строки журнала обменов. Сумм и записей бюджета здесь нет.
     */
    override suspend fun problemReport(): String {
        val link = repository.family()
        val me = accounts.load()?.account
        val head = listOf(
            "Planovo: сообщение о проблеме обмена",
            appInfo,
            "телефон ${node()}, человек ${me?.id ?: "не вошёл"}, семья на сервере ${me?.family ?: "—"}, на телефоне ${link?.familyId ?: "—"}",
            "место в журнале семьи ${repository.cursor()}, ждут отправки ${repository.pending(10_000).size}",
            "пуши: ${if (pushes != null) "настроены" else "не настроены"}; состояние: ${_status.value.problem ?: "без ошибок"}",
            "—",
        ).filter { it.isNotBlank() }
        return (head + log.lines().takeLast(REPORT_LINES)).joinToString("\n")
    }

    // ——— «Есть новое», пока приложение на экране ———

    /**
     * Приложение на экране — держать соединение «есть новое»; ушло с экрана — закрыть через несколько секунд
     * (поворот и складывание Fold не рвут соединение).
     */
    @JvmSynchronized
    override fun setVisible(visible: Boolean) {
        if (visible) {
            stopJob?.cancel()
            stopJob = null
            if (liveJob?.isActive != true) liveJob = scope.launch { liveLoop() }
        } else if (liveJob?.isActive == true && stopJob == null) {
            stopJob = scope.launch {
                delay(STOP_DELAY_MS)
                stopIfStill(coroutineContext[Job])
            }
        }
    }

    /** Закрыть «есть новое», если это закрытие ещё в силе: пока ждали замок, приложение могло вернуться на экран. */
    @JvmSynchronized
    private fun stopIfStill(self: Job?) {
        if (stopJob !== self) return
        liveJob?.cancel()
        liveJob = null
        stopJob = null
    }

    /** Соединение «есть новое»: в семье и вошли — держим; оборвалось — снова, с паузой (1 с … 30 с). */
    private suspend fun liveLoop() {
        var pause = MIN_PAUSE_MS
        while (true) {
            combine(repository.familyFlow, _account) { link, me -> link != null && me?.family == link.familyId }.first { it }
            var heard = false
            try {
                api.live { head ->
                    heard = true
                    heads.trySend(head)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                log.add("«есть новое» закрыто: ${e.status} ${e.code}")
                when {
                    e.offline -> Unit
                    e.signedOut -> onError(e)
                    // Старая версия приложения — сервер не пустит, пока не обновят.
                    e.status == 426 -> {
                        _status.update { it.copy(problem = e.message, offline = false) }
                        return
                    }
                    // Не в семье (убрали, семью удалили) — узнать у сервера и выйти на телефоне.
                    e.status == 403 -> {
                        lock.withLock { familyGone() }
                        pause = maxOf(pause, MAX_PAUSE_MS)
                    }
                    else -> Unit
                }
            }
            if (heard) pause = MIN_PAUSE_MS
            // Пауза перед новым подключением; сеть вернулась — сразу.
            withTimeoutOrNull(pause) { liveKick.receive() }
            pause = (pause * 2).coerceAtMost(MAX_PAUSE_MS)
        }
    }

    private suspend fun refreshFamily() {
        val id = _account.value?.family ?: run {
            _family.value = null
            return
        }
        val info = api.family(id)
        _family.value = info
        _people.value = peopleStore.remember(names = info.members.associate { it.id to it.name })
    }

    private fun rememberPeople(account: AccountInfo) {
        _people.value = peopleStore.remember(names = mapOf(account.id to account.name), me = setOf(account.id, node()))
    }

    private fun onError(e: ApiError) {
        when {
            e.offline -> _status.update { it.copy(problem = "Нет связи — правки подождут в телефоне", offline = true) }
            e.signedOut -> {
                // Токен больше не действует (вышли везде, аккаунт удалён): войти заново, данные на месте.
                accounts.clear()
                _account.value = null
                _status.update { it.copy(problem = "Вход устарел — войдите снова", offline = false) }
            }
            else -> _status.update { it.copy(problem = e.message, offline = false) }
        }
    }

    private fun requireAccount(): AccountInfo = _account.value ?: error("Сначала войдите")

    private fun updateAccount(account: AccountInfo) {
        accounts.update(account)
        _account.value = account
        rememberPeople(account)
    }

    private companion object {
        const val EDIT_DELAY_MS = 2_000L
        const val STOP_DELAY_MS = 5_000L
        const val MIN_PAUSE_MS = 1_000L
        const val MAX_PAUSE_MS = 30_000L
        const val PUSH_TOKEN_TIMEOUT_MS = 10_000L
        const val REPORT_LINES = 120
    }
}
