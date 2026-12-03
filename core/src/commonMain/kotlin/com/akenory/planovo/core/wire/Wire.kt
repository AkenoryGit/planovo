package com.akenory.planovo.core.wire

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Что ходит между телефоном и сервером (JSON) — одно описание для сервера и приложений (Android, потом iPhone):
// разойтись они не могут. Описание адресов — server/README.md.

/** Изменение с телефона: номер (`id`, уникален в семье), метка гибридных часов, ключи записей и сама правка текстом. */
@Serializable
data class OutgoingChange(
    val id: Long,
    val hlc: String,
    val keys: List<String>,
    val payload: String,
)

@Serializable
data class PushRequest(val changes: List<OutgoingChange>)

/** Принятое изменение и его порядковый номер в семье. Повторная отправка — тот же номер. */
@Serializable
data class Accepted(val id: Long, val seq: Long)

@Serializable
data class PushResponse(val accepted: List<Accepted>, val head: Long)

/** Изменение из журнала семьи: с номером, автором (человек) и телефоном, временем приёма сервером. */
@Serializable
data class StoredChange(
    val seq: Long,
    val id: Long,
    val hlc: String,
    val keys: List<String>,
    val payload: String,
    val author: Long? = null,
    val device: Long? = null,
    val at: String,
)

/** Часть журнала после `since`. [more] — есть ещё: спросить снова с последнего номера. */
@Serializable
data class PullResponse(val changes: List<StoredChange>, val head: Long, val more: Boolean)

/** Событие по WebSocket: в журнале семьи есть изменения до номера [head]. */
@Serializable
data class LiveEvent(val head: Long)

@Serializable
data class Health(val status: String, val version: String, val schema: Int)

// Вход и семья.

@Serializable
data class CodeRequest(val email: String)

/** Код отправлен; следующий можно запросить через [retryAfter] секунд. */
@Serializable
data class CodeSent(val retryAfter: Int)

/** Вход по коду: [node] — номер телефона в приложении, [name] — имя при первом входе. */
@Serializable
data class VerifyRequest(val email: String, val code: String, val node: Long, val name: String? = null)

/** «Войти с Apple»: identity token из приложения iPhone. Имя Apple отдаёт приложению только при первом входе. */
@Serializable
data class AppleRequest(val identityToken: String, val node: Long, val name: String? = null)

/** Вошли: токен телефона (показывается один раз), аккаунт; [restored] — вернули удалённый аккаунт. */
@Serializable
data class LoginResponse(val token: String, val account: AccountInfo, val restored: Boolean = false)

@Serializable
data class AccountInfo(val id: Long, val email: String? = null, val name: String, val apple: Boolean, val family: Long? = null)

@Serializable
data class RenameRequest(val name: String)

@Serializable
data class PushTokenRequest(val pushToken: String? = null)

@Serializable
data class Member(val id: Long, val name: String, val owner: Boolean)

/** Семья: номер, последний номер журнала и участники по порядку вступления. */
@Serializable
data class FamilyInfo(val id: Long, val head: Long, val members: List<Member>)

/** Приглашение: код из 6 цифр и ссылка; действует до [expiresAt] (UTC), один раз. */
@Serializable
data class InviteInfo(val code: String, val link: String, val expiresAt: String)

@Serializable
data class Done(val ok: Boolean = true)

/** Ошибка: код для приложения и текст для человека; [retryAfter] — через сколько секунд можно снова (429). */
@Serializable
data class ErrorBody(val error: String, val message: String, val retryAfter: Int? = null)

// Отчёты о сбоях (этап 14.5): без сумм, названий и заметок — как их собирает `core/io/Crashes`.

/**
 * Отчёт о сбое с телефона (`POST /crash`, без входа). [platform] — `android` или `ios`, [version] — «0.13.0»,
 * [build] — versionCode или номер сборки iPhone, [device] и [os] — модель и система, [at] — когда (ISO, UTC),
 * [error] — класс ошибки, [stack] — стек вызовов (числа в сообщениях — «#», текст в кавычках убран),
 * [fingerprint] — отпечаток: одинаковые сбои складываются в один.
 */
@Serializable
data class CrashReport(
    val platform: String,
    val version: String,
    val build: Int,
    val device: String,
    val os: String,
    val at: String,
    val error: String,
    val stack: String,
    val fingerprint: String,
)

/** Сколько раз сбой был на версии [version] платформы [platform]; [last] — когда последний раз (ISO). */
@Serializable
data class CrashSeen(val platform: String, val version: String, val count: Int, val last: String)

/**
 * Один сбой (по отпечатку) за 90 дней — для workflow «Сбои» в закрытом архиве (`GET /admin/crashes`):
 * сколько раз, когда первый и последний, на каких версиях и телефонах, стек последнего.
 */
@Serializable
data class CrashGroup(
    val fingerprint: String,
    val error: String,
    val count: Int,
    val first: String,
    val last: String,
    val seen: List<CrashSeen>,
    val devices: List<String>,
    val stack: String,
)

@Serializable
data class CrashGroups(val groups: List<CrashGroup>)

// ——— Друзья (этап 21): дружат семьи; друзья видят только карточку — ранг и шаги, без сумм ———

/**
 * Карточка семьи для друзей: [name] — как семью видят друзья («Паша и Аня»), [rank] — ранг 0–10,
 * [stepsDone] из [stepsTotal] — шаги к следующему рангу, [monthSteps] — шагов за месяц [month] («2026-12»).
 */
@Serializable
data class FriendCardRequest(
    val name: String,
    val rank: Int,
    val stepsDone: Int,
    val stepsTotal: Int,
    val month: String,
    val monthSteps: Int,
)

/** Карточка в списке: [family] — номер семьи, [me] — своя. */
@Serializable
data class FriendCard(
    val family: Long,
    val name: String,
    val rank: Int,
    val stepsDone: Int,
    val stepsTotal: Int,
    val month: String,
    val monthSteps: Int,
    val me: Boolean = false,
)

/** Участник вызова: семья и «сорвался» (иначе — «держится»). */
@Serializable
data class ChallengeMember(val family: Long, val name: String, val failed: Boolean)

/** Вызов на месяц [month]: [title], кто участвует; [mine] — создала своя семья. */
@Serializable
data class ChallengeInfo(val id: Long, val title: String, val month: String, val members: List<ChallengeMember>, val mine: Boolean = false)

@Serializable
data class ChallengeRequest(val title: String, val month: String)

@Serializable
data class ChallengeStateRequest(val failed: Boolean)

/** Друзья: [sharing] — своя карточка есть (показываемся друзьям); [cards] — свои и друзей; [challenges] — вызовы. */
@Serializable
data class FriendsInfo(val sharing: Boolean, val cards: List<FriendCard>, val challenges: List<ChallengeInfo>)

/** Настройки JSON для обмена — одинаковые у сервера и приложений. */
object Wire {
    @OptIn(ExperimentalSerializationApi::class)
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    /** Заголовок с платформой и версией приложения: `X-Planovo-Client: android/0.10.0`. */
    const val CLIENT_HEADER = "X-Planovo-Client"
}
