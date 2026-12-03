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
