package com.akenory.planovo.ui.path

import com.akenory.planovo.core.wire.FriendCardRequest
import com.akenory.planovo.core.wire.FriendsInfo
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.ui.more.FamilyBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Рейтинг: по рангу или по шагам за месяц (в нём новичок может обогнать того, кто выше). */
enum class FriendsSort { RANK, MONTH }

/**
 * Экран «Друзья» (этап 21): [inFamily] — друзья есть только у семьи (можно из одного человека); [info] — карточки
 * и вызовы с сервера; [invite] — своё приглашение; [error] — по-русски.
 */
data class FriendsUi(
    val inFamily: Boolean = false,
    val loading: Boolean = false,
    val info: FriendsInfo? = null,
    val invite: InviteInfo? = null,
    val sort: FriendsSort = FriendsSort.RANK,
    val code: String = "",
    val challenge: String = "",
    val error: String? = null,
)

/**
 * Модель «Друзей»: всё через сервер семьи. Своя карточка (ранг и шаги, без сумм) отправляется, только если
 * семья решила показываться; при каждом открытии — свежая. [card] — карточка из бюджета на сегодня.
 */
class FriendsModel(
    private val scope: CoroutineScope,
    private val backend: FamilyBackend,
    private val message: (String) -> Unit,
) {
    private val _ui = MutableStateFlow(FriendsUi())
    val ui: StateFlow<FriendsUi> = _ui.asStateFlow()

    private var month: String = ""
    private var card: FriendCardRequest? = null

    /** Как семью видят друзья по умолчанию: «Паша и Аня» — имена участников. */
    fun defaultName(): String =
        backend.family.value?.members?.map { it.name.trim() }?.filter { it.isNotEmpty() }?.joinToString(" и ")?.ifEmpty { null }
            ?: backend.account.value?.name?.trim()?.ifEmpty { null }
            ?: "Моя семья"

    /** Экран открыли: [card] — своя карточка на сегодня, [month] — «2026-12». */
    fun open(card: FriendCardRequest, month: String) {
        this.card = card
        this.month = month
        val inFamily = backend.family.value != null || backend.account.value?.family != null
        _ui.update { it.copy(inFamily = inFamily) }
        if (!inFamily) return
        run(load = true) {
            val info = backend.friends(month)
            // Показываемся — освежить карточку (ранг и шаги на сегодня).
            if (info.sharing) {
                backend.publishFriendCard(card)
                _ui.update { it.copy(info = backend.friends(month)) }
            } else {
                _ui.update { it.copy(info = info) }
            }
        }
    }

    fun setSort(sort: FriendsSort) = _ui.update { it.copy(sort = sort) }
    fun setCode(code: String) = _ui.update { it.copy(code = code.filter(Char::isDigit).take(6)) }
    fun setChallenge(text: String) = _ui.update { it.copy(challenge = text.take(60)) }

    /** Показываться друзьям или нет. */
    fun setSharing(on: Boolean) = run {
        val c = card ?: return@run
        if (on) backend.publishFriendCard(c) else backend.hideFriendCard()
        reload()
    }

    fun invite() = run {
        val invite = backend.friendInvite()
        _ui.update { it.copy(invite = invite) }
    }

    fun accept() = run {
        val code = _ui.value.code
        if (code.length != 6) {
            _ui.update { it.copy(error = "Код — 6 цифр") }
            return@run
        }
        val info = backend.acceptFriend(code)
        _ui.update { it.copy(info = info, code = "") }
        message("Теперь вы друзья")
    }

    fun remove(family: Long) = run {
        backend.removeFriend(family)
        reload()
    }

    fun createChallenge() = run {
        val title = _ui.value.challenge.trim()
        if (title.isEmpty()) return@run
        backend.createChallenge(title, month)
        _ui.update { it.copy(challenge = "") }
        reload()
    }

    fun join(id: Long) = run {
        backend.joinChallenge(id)
        reload()
    }

    fun setFailed(id: Long, failed: Boolean) = run {
        backend.challengeState(id, failed)
        reload()
    }

    private suspend fun reload() {
        _ui.update { it.copy(info = backend.friends(month)) }
    }

    private fun run(load: Boolean = false, block: suspend () -> Unit) {
        _ui.update { it.copy(loading = load || it.loading, error = null) }
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message ?: "Не получилось — попробуйте ещё раз") }
            } finally {
                _ui.update { it.copy(loading = false) }
            }
        }
    }
}
