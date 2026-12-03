package com.akenory.planovo.ui.more

import com.akenory.planovo.client.ApiError
import com.akenory.planovo.core.wire.AccountInfo
import com.akenory.planovo.core.wire.CodeSent
import com.akenory.planovo.core.wire.FamilyInfo
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.core.wire.FriendCardRequest
import com.akenory.planovo.core.wire.FriendsInfo
import com.akenory.planovo.core.sync.FamilyLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Кто есть кто в «Истории изменений» и в карточке («Внесено: Марина»): имена участников по номерам
 * (и тех, кто уже вышел из семьи — их помним) и свои номера ([me]: человек и этот телефон до входа в семью).
 */
data class People(val names: Map<Long, String> = emptyMap(), val me: Set<Long> = emptySet()) {
    fun isMe(author: Long): Boolean = author in me

    /** «Вы», «Марина», «удалённый участник» или «участник семьи» (имени не знаем). */
    fun name(author: Long): String = when {
        author in me -> "Вы"
        author == 0L -> "удалённый участник"
        else -> names[author]?.trim()?.takeIf { it.isNotEmpty() } ?: "участник семьи"
    }
}

/** Как идёт обмен с сервером — для строки состояния в «Семье». */
data class SyncStatus(
    val syncing: Boolean = false,
    /** Когда последний раз обменялись без ошибок (миллисекунды); null — ещё ни разу. */
    val lastOk: Long? = null,
    /** Что мешает — по-русски; null — всё в порядке. */
    val problem: String? = null,
    /** Нет связи — правки подождут (не ошибка). */
    val offline: Boolean = false,
)

/**
 * «Семья» глазами экрана (шаг 11.1): вход, семья, обмен. На телефоне — [com.akenory.planovo.sync.FamilySync],
 * в снимках экранов и тестах — подстановка. Ошибки сервера — [ApiError] с текстом для человека.
 */
interface FamilyBackend {
    /** Вход на этом телефоне; null — не вошли. */
    val account: StateFlow<AccountInfo?>

    /** Семья, в которой этот телефон (по базе); null — без семьи. */
    val link: Flow<FamilyLink?>

    /** Участники семьи — как их последний раз вернул сервер. */
    val family: StateFlow<FamilyInfo?>
    val status: StateFlow<SyncStatus>

    /** Сколько своих правок ждут отправки. */
    val pending: Flow<Int>

    suspend fun requestCode(email: String): CodeSent
    suspend fun signIn(email: String, code: String, name: String?)

    /** «Войти с Apple» (iPhone): [identityToken] — из окна Apple, [name] — имя, если Apple его дал. */
    suspend fun signInWithApple(identityToken: String, name: String?) {
        error("Вход с Apple — только на iPhone")
    }

    /** Имя, которое видят в семье («Внесла Марина»). */
    suspend fun rename(name: String) {}

    suspend fun createFamily()
    suspend fun joinByInvite(code: String)
    suspend fun loadFamilyData()
    suspend fun invite(): InviteInfo

    /** Освежить аккаунт и участников (экран открыли). */
    suspend fun refresh()
    suspend fun syncNow()

    /** Приложение на экране или нет: пока на экране — «есть новое» по WebSocket (шаг 11.2). */
    fun setVisible(visible: Boolean) {}

    // ——— Друзья (этап 21): через сервер семьи; по умолчанию — «нет» (тесты, платформы без сервера) ———

    suspend fun friends(month: String): FriendsInfo = error("Друзья — только с сервером семьи")
    suspend fun publishFriendCard(card: FriendCardRequest) {}
    suspend fun hideFriendCard() {}
    suspend fun friendInvite(): InviteInfo = error("Друзья — только с сервером семьи")
    suspend fun acceptFriend(code: String): FriendsInfo = error("Друзья — только с сервером семьи")
    suspend fun removeFriend(familyId: Long) {}
    suspend fun createChallenge(title: String, month: String) {}
    suspend fun joinChallenge(id: Long) {}
    suspend fun challengeState(id: Long, failed: Boolean) {}

    /** Имена участников и свои номера — для «Истории изменений» и карточки операции (шаг 11.3). */
    val people: StateFlow<People> get() = MutableStateFlow(People())

    /** Выйти из семьи: данные остаются на телефоне, обмен выключается. */
    suspend fun leaveFamily() {}

    /** Убрать участника (может создатель семьи). */
    suspend fun removeMember(userId: Long) {}

    /** Удалить семью у всех (может создатель); данные остаются в телефонах. */
    suspend fun deleteFamily() {}

    /** Удалить аккаунт: телефон выходит из семьи и из аккаунта, данные остаются; 30 дней можно вернуть. */
    suspend fun deleteAccount() {}

    /** «Сообщить о проблеме»: журнал последних обменов без сумм — текстом, чтобы прислать в чат. */
    suspend fun problemReport(): String = ""
}

/**
 * «Войти с Apple» — только на iPhone (ТЗ: Марине письма с кодом не нужны). Платформа показывает системное окно
 * Apple и отдаёт [AppleCredential]; null — человек закрыл окно.
 */
fun interface AppleSignIn {
    suspend fun request(): AppleCredential?
}

/** Подтверждение от Apple для сервера и имя — Apple отдаёт его только при самом первом входе в приложение. */
data class AppleCredential(val identityToken: String, val name: String?)

/** Где человек в «Семье». */
enum class FamilyPhase {
    /** Не вошёл (или вход устарел). */
    SIGNED_OUT,

    /** Вошёл, семьи нет: создать или войти по приглашению. */
    NO_FAMILY,

    /** Человек в семье, а на этом телефоне её данных нет: загрузить. */
    FAMILY_ELSEWHERE,

    /** Телефон в семье: участники, приглашение, обмен. */
    IN_FAMILY,
}

/** Вход по коду: почта → код из письма (и имя для нового аккаунта). */
data class SignInDraft(
    val email: String = "",
    /** Код отправлен на [email] — теперь ждём его. */
    val codeSent: Boolean = false,
    val code: String = "",
    val name: String = "",
) {
    val emailLooksValid: Boolean get() = EMAIL.matches(email.trim())
    val codeComplete: Boolean get() = code.count(Char::isDigit) == 6

    private companion object {
        val EMAIL = Regex("""[^@\s]+@[^@\s]+\.[^@\s]+""")
    }
}

/** Всё, что показывает «Семья». */
data class FamilyUi(
    val account: AccountInfo? = null,
    val link: FamilyLink? = null,
    val family: FamilyInfo? = null,
    val status: SyncStatus = SyncStatus(),
    val pending: Int = 0,
    val draft: SignInDraft = SignInDraft(),
    /** Код приглашения, который вводят на этом телефоне. */
    val inviteCode: String = "",
    /** Приглашение, которое этот телефон получил для второго человека. */
    val invite: InviteInfo? = null,
    val busy: Boolean = false,
    /** Ошибка последнего действия — по-русски. */
    val error: String? = null,
) {
    val phase: FamilyPhase
        get() = when {
            account == null -> FamilyPhase.SIGNED_OUT
            link != null && link.familyId == account.family -> FamilyPhase.IN_FAMILY
            account.family != null -> FamilyPhase.FAMILY_ELSEWHERE
            else -> FamilyPhase.NO_FAMILY
        }

    /** Пояснение в оглавлении «Ещё». */
    val hint: String
        get() = when (phase) {
            FamilyPhase.SIGNED_OUT ->
                if (link != null) "Вход устарел — войдите снова, правки подождут" else "Общий бюджет на двоих: вход по почте и приглашение"
            FamilyPhase.NO_FAMILY -> "Создать семью из своих данных или войти по приглашению"
            FamilyPhase.FAMILY_ELSEWHERE -> "Загрузить данные семьи на этот телефон"
            FamilyPhase.IN_FAMILY -> {
                val who = family?.members?.joinToString(", ") { it.name.ifBlank { "без имени" } }?.let { "В семье: $it" }
                    ?: "Общий бюджет: участники, приглашение, обмен"
                // Состояние обмена видно прямо в оглавлении: нет связи, ошибка, сколько правок ждут отправки.
                val state = listOfNotNull(
                    status.problem?.let { if (status.offline) "нет связи" else "ошибка обмена" },
                    pending.takeIf { it > 0 }?.let { "ждут отправки: $it" },
                )
                if (state.isEmpty()) who else "$who · ${state.joinToString(", ")}"
            }
        }
}

/**
 * Состояние экрана «Семья» и его действия: черновик входа и кода приглашения живут здесь (переживают
 * складывание Fold), действия идут в [backend] по одному, ошибка — текстом на экране, успех — [message].
 */
class FamilyModel(
    private val scope: CoroutineScope,
    private val backend: FamilyBackend,
    /** «Войти с Apple»; null — на этой платформе нет (Android). */
    private val apple: AppleSignIn? = null,
    private val message: (String) -> Unit,
) {
    /** Показывать ли кнопку «Вход с Apple». */
    val canUseApple: Boolean get() = apple != null

    /** «Друзья» (этап 21) — через тот же сервер. */
    val friends: com.akenory.planovo.ui.path.FriendsModel by lazy { com.akenory.planovo.ui.path.FriendsModel(scope, backend, message) }

    private data class Local(
        val draft: SignInDraft = SignInDraft(),
        val inviteCode: String = "",
        val invite: InviteInfo? = null,
        val busy: Boolean = false,
        val error: String? = null,
    )

    private val local = MutableStateFlow(Local())

    val ui: StateFlow<FamilyUi> = combine(
        combine(backend.account, backend.link, backend.family) { a, l, f -> Triple(a, l, f) },
        backend.status,
        backend.pending,
        local,
    ) { (account, link, family), status, pending, l ->
        FamilyUi(account, link, family, status, pending, l.draft, l.inviteCode, l.invite, l.busy, l.error)
    }.stateIn(scope, SharingStarted.Eagerly, FamilyUi())

    fun setEmail(email: String) = local.update { it.copy(draft = it.draft.copy(email = email.trim()), error = null) }

    fun setCode(code: String) = local.update { it.copy(draft = it.draft.copy(code = code.filter(Char::isDigit).take(6)), error = null) }

    fun setName(name: String) = local.update { it.copy(draft = it.draft.copy(name = name.take(40))) }

    fun setInviteCode(code: String) = local.update { it.copy(inviteCode = code.filter(Char::isDigit).take(6), error = null) }

    /** «Другая почта» — назад к вводу почты. */
    fun changeEmail() = local.update { it.copy(draft = it.draft.copy(codeSent = false, code = ""), error = null) }

    fun requestCode() = run {
        val email = local.value.draft.email
        backend.requestCode(email)
        local.update { it.copy(draft = it.draft.copy(codeSent = true, code = "")) }
        message("Код отправлен на $email")
    }

    fun signIn() = run {
        val d = local.value.draft
        backend.signIn(d.email, d.code, d.name.trim().takeIf { it.isNotEmpty() })
        local.update { it.copy(draft = SignInDraft()) }
        message("Вы вошли")
    }

    /**
     * «Вход с Apple»: окно Apple → сервер. Имя Apple даёт один раз — запоминаем его в черновике, чтобы не потерять,
     * если сервер с первого раза не ответил.
     */
    fun signInWithApple() = run {
        val credential = apple?.request() ?: return@run
        credential.name?.trim()?.takeIf { it.isNotEmpty() }?.let { name -> local.update { it.copy(draft = it.draft.copy(name = name)) } }
        backend.signInWithApple(credential.identityToken, local.value.draft.name.trim().takeIf { it.isNotEmpty() })
        local.update { it.copy(draft = SignInDraft()) }
        message("Вы вошли")
    }

    /** Имя для семьи (вошли, а имени нет — например, Apple его не дал). */
    fun saveName() = run {
        backend.rename(local.value.draft.name.trim())
        local.update { it.copy(draft = it.draft.copy(name = "")) }
        message("Имя сохранено")
    }

    fun createFamily() = run {
        backend.createFamily()
        message("Семья создана — пригласите второго человека")
    }

    fun joinFamily() = run {
        backend.joinByInvite(local.value.inviteCode)
        local.update { it.copy(inviteCode = "") }
        message("Вы в семье. Прежние данные этого телефона — в копии")
    }

    fun loadFamilyData() = run {
        backend.loadFamilyData()
        message("Данные семьи загружены. Прежние — в копии")
    }

    fun invite() = run {
        val invite = backend.invite()
        local.update { it.copy(invite = invite) }
    }

    fun refresh() {
        scope.launch { runCatching { backend.refresh() } }
    }

    fun syncNow() {
        scope.launch { backend.syncNow() }
    }

    fun leaveFamily() = run {
        backend.leaveFamily()
        local.update { it.copy(invite = null) }
        message("Вы вышли из семьи. Данные остались на телефоне")
    }

    fun removeMember(userId: Long) = run {
        backend.removeMember(userId)
        message("Участник убран из семьи")
    }

    fun deleteFamily() = run {
        backend.deleteFamily()
        local.update { it.copy(invite = null) }
        message("Семья удалена. Данные остались на телефоне")
    }

    fun deleteAccount() = run {
        backend.deleteAccount()
        local.update { Local() }
        message("Аккаунт удалён. Данные остались на телефоне")
    }

    /** Текст для «Сообщить о проблеме» — отдать [share] (мессенджер, почта). */
    fun report(share: (String) -> Unit) {
        scope.launch { share(backend.problemReport()) }
    }

    /** Действие по одному: пока идёт — кнопки недоступны; ошибка — текстом на экране. */
    private fun run(block: suspend () -> Unit) {
        if (local.value.busy) return
        scope.launch {
            local.update { it.copy(busy = true, error = null) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                local.update { it.copy(error = e.message) }
            } catch (e: IllegalStateException) {
                local.update { it.copy(error = e.message ?: "Не получилось") }
            } catch (e: Exception) {
                local.update { it.copy(error = "Не получилось: ${e.message ?: e::class.simpleName}") }
            } finally {
                local.update { it.copy(busy = false) }
            }
        }
    }
}
