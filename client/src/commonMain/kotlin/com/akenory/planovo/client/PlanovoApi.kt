package com.akenory.planovo.client

import com.akenory.planovo.core.wire.AccountInfo
import com.akenory.planovo.core.wire.AppleRequest
import com.akenory.planovo.core.wire.ChallengeInfo
import com.akenory.planovo.core.wire.ChallengeRequest
import com.akenory.planovo.core.wire.ChallengeStateRequest
import com.akenory.planovo.core.wire.FriendCardRequest
import com.akenory.planovo.core.wire.FriendsInfo
import com.akenory.planovo.core.wire.CodeRequest
import com.akenory.planovo.core.wire.CodeSent
import com.akenory.planovo.core.wire.CrashReport
import com.akenory.planovo.core.wire.Done
import com.akenory.planovo.core.wire.ErrorBody
import com.akenory.planovo.core.wire.FamilyInfo
import com.akenory.planovo.core.wire.Health
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.core.wire.LiveEvent
import com.akenory.planovo.core.wire.LoginResponse
import com.akenory.planovo.core.wire.OutgoingChange
import com.akenory.planovo.core.wire.PullResponse
import com.akenory.planovo.core.wire.PushRequest
import com.akenory.planovo.core.wire.PushResponse
import com.akenory.planovo.core.wire.PushTokenRequest
import com.akenory.planovo.core.wire.RenameRequest
import com.akenory.planovo.core.wire.VerifyRequest
import com.akenory.planovo.core.wire.Wire
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.serializer

/**
 * Ошибка обмена с сервером: [code] — для приложения (`unauthorized`, `wrong_code`, `too_many`…, без связи —
 * [OFFLINE]), [message] — по-русски, для человека. [status] — HTTP-код (без связи — 0).
 */
class ApiError(
    val status: Int,
    val code: String,
    override val message: String,
    val retryAfter: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** Вход на этом телефоне больше не действует (вышли везде, удалили аккаунт) — войти заново. */
    val signedOut: Boolean get() = status == 401

    /** Нет связи или сервер не ответил — попробовать позже, данные ждут в телефоне. */
    val offline: Boolean get() = code == OFFLINE

    /** Сервер не считает человека участником семьи: вышел на другом телефоне, убрали, семью удалили. */
    val familyGone: Boolean get() = status == 403 && code == "no_family"

    companion object {
        const val OFFLINE = "offline"
    }
}

/**
 * Адреса сервера Planovo (описание — server/README.md) для телефона. [http] — клиент Ktor с движком
 * платформы (Android — OkHttp; в тестах — тестовый сервер); [baseUrl] — `https://planovo-app.ru`;
 * [client] — платформа и версия приложения (`android/0.10.0`): старое приложение сервер не пустит
 * («Обновите Planovo»), чтобы оно не портило данные семьи; [token] — токен этого телефона после входа.
 *
 * Ответ с ошибкой — [ApiError] с текстом сервера; нет связи — [ApiError.offline].
 */
class PlanovoApi(
    http: HttpClient,
    private val baseUrl: String,
    private val client: String,
    private val token: () -> String? = { null },
) {
    // JSON — сами, через Wire.json (тело запроса — текстом с типом, ответ — из текста): без плагинов Ktor,
    // поэтому годится любой клиент, в том числе уже настроенный приложением или тестом. WebSocket — для «есть новое».
    private val http = http.config {
        expectSuccess = false
        install(WebSockets) { pingIntervalMillis = PING_MS }
    }

    /** Код на почту. Следующий — не раньше, чем через [CodeSent.retryAfter] секунд. */
    suspend fun requestCode(email: String): CodeSent = send(HttpMethod.Post, "/auth/code", auth = false) { json(CodeRequest(email)) }

    /** Вход по коду из письма. [node] — номер этого телефона, [name] — имя при первом входе. */
    suspend fun verify(email: String, code: String, node: Long, name: String? = null): LoginResponse =
        send(HttpMethod.Post, "/auth/verify", auth = false) { json(VerifyRequest(email, code, node, name)) }

    /**
     * «Войти с Apple» (iPhone): [identityToken] — из системного окна Apple, сервер проверяет его ключами Apple.
     * [name] — имя, которое Apple отдаёт только при первом входе.
     */
    suspend fun apple(identityToken: String, node: Long, name: String? = null): LoginResponse =
        send(HttpMethod.Post, "/auth/apple", auth = false) { json(AppleRequest(identityToken, node, name)) }

    /** Выйти на этом телефоне: токен перестаёт действовать. */
    suspend fun logout(): Done = send(HttpMethod.Post, "/auth/logout")

    suspend fun account(): AccountInfo = send(HttpMethod.Get, "/account")

    /** Имя, которое видят в семье («Внёс Дима»). */
    suspend fun rename(name: String): AccountInfo = send(HttpMethod.Patch, "/account") { json(RenameRequest(name)) }

    /** Токен тихих пушей этого телефона (FCM, на iPhone — APNs); null — больше не будить. */
    suspend fun pushToken(token: String?): Done = send(HttpMethod.Post, "/devices") { json(PushTokenRequest(token)) }

    /**
     * Удалить аккаунт (требование Apple): телефоны выходят, человек уходит из семьи — данные семьи остаются
     * у остальных. 30 дней вход тем же способом возвращает аккаунт и семью.
     */
    suspend fun deleteAccount(): Done = send(HttpMethod.Delete, "/account")

    /** Создать семью; создатель — её владелец. Уже в семье — `already_in_family`. */
    suspend fun createFamily(): FamilyInfo = send(HttpMethod.Post, "/families")

    suspend fun family(id: Long): FamilyInfo = send(HttpMethod.Get, "/families/$id")

    /** Приглашение: 6 цифр и ссылка, 24 часа, один раз. */
    suspend fun invite(familyId: Long): InviteInfo = send(HttpMethod.Post, "/families/$familyId/invites")

    /**
     * Убрать участника [userId] из семьи (может владелец) или выйти самому ([userId] — свой номер).
     * Ушёл владелец — владелец тот, кто в семье дольше.
     */
    suspend fun removeMember(familyId: Long, userId: Long): Done = send(HttpMethod.Delete, "/families/$familyId/members/$userId")

    /** Удалить семью со всем журналом у всех (только владелец). Данные остаются в телефонах. */
    suspend fun deleteFamily(familyId: Long): Done = send(HttpMethod.Delete, "/families/$familyId")

    /** Войти в семью по коду приглашения. Неверный или просроченный — `invite_not_found`. */
    suspend fun accept(code: String): FamilyInfo = send(HttpMethod.Post, "/invites/${code.filter(Char::isDigit)}/accept")

    // ——— Друзья (этап 21): дружат семьи, видны только ранги и шаги ———

    /** Свои карточка, друзья и вызовы месяца [month] («2026-12»; null — все последние). Без семьи — `no_family`. */
    suspend fun friends(month: String? = null): FriendsInfo = send(HttpMethod.Get, "/friends") {
        if (month != null) parameter("month", month)
    }

    /** Показываться друзьям: своя карточка (ранг и шаги, без сумм). */
    suspend fun friendCard(card: FriendCardRequest): Done = send(HttpMethod.Put, "/friends/card") { json(card) }

    /** Не показываться друзьям (дружба остаётся). */
    suspend fun hideFriendCard(): Done = send(HttpMethod.Delete, "/friends/card")

    /** Приглашение в друзья: 6 цифр и ссылка, 7 дней, один раз. */
    suspend fun friendInvite(): InviteInfo = send(HttpMethod.Post, "/friends/invites")

    /** Принять приглашение в друзья. Неверный код — `invite_not_found`. */
    suspend fun acceptFriend(code: String): FriendsInfo = send(HttpMethod.Post, "/friends/invites/${code.filter(Char::isDigit)}/accept")

    suspend fun removeFriend(familyId: Long): Done = send(HttpMethod.Delete, "/friends/$familyId")

    /** Новый вызов на месяц; своя семья сразу участвует. */
    suspend fun challenge(title: String, month: String): ChallengeInfo = send(HttpMethod.Post, "/challenges") { json(ChallengeRequest(title, month)) }

    suspend fun joinChallenge(id: Long): Done = send(HttpMethod.Post, "/challenges/$id/join")

    /** «Сорвался» ([failed]) или снова «держится». */
    suspend fun challengeState(id: Long, failed: Boolean): Done = send(HttpMethod.Post, "/challenges/$id/state") { json(ChallengeStateRequest(failed)) }

    /** Отдать свои правки. Повторная отправка (ответ потерялся) безопасна — сервер вернёт те же номера. */
    suspend fun push(changes: List<OutgoingChange>): PushResponse = send(HttpMethod.Post, "/sync/push") { json(PushRequest(changes)) }

    /** Забрать журнал семьи после номера [since] — не больше [limit] за раз. */
    suspend fun pull(since: Long, limit: Int = PULL_LIMIT): PullResponse = send(HttpMethod.Get, "/sync/pull") {
        parameter("since", since)
        parameter("limit", limit)
    }

    suspend fun health(): Health = send(HttpMethod.Get, "/health", auth = false)

    /** Отчёт о сбое (этап 14.5) — без входа: человек согласился его отправить. Много отчётов — `too_many`. */
    suspend fun crash(report: CrashReport): Done = send(HttpMethod.Post, "/crash", auth = false) { json(report) }

    /**
     * «Есть новое» (WebSocket `/sync/live`), пока приложение открыто: [onHead] — номер последнего изменения
     * семьи, сразу при подключении и после каждого нового (телефон сравнивает со своим местом и забирает).
     * [onHead] должен быть быстрым и не бросать — только отметить.
     *
     * Возвращается, когда соединение закрыто штатно (сервер перезапускается); не вошли, не в семье, старая
     * версия — [ApiError] (401, 403, 426); нет связи или она оборвалась — [ApiError.offline].
     */
    suspend fun live(onHead: (Long) -> Unit) {
        val url = baseUrl.trimEnd('/').replaceFirst(Regex("^http"), "ws") + "/sync/live"
        var reason: CloseReason? = null
        try {
            http.webSocket(url, request = {
                header(Wire.CLIENT_HEADER, client)
                token()?.let { bearerAuth(it) }
            }) {
                for (frame in incoming) {
                    if (frame !is Frame.Text) continue
                    val event = try {
                        Wire.json.decodeFromString(LiveEvent.serializer(), frame.readText())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        continue
                    }
                    onHead(event.head)
                }
                reason = closeReason.await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ApiError(0, ApiError.OFFLINE, "Нет связи с сервером — данные подождут в телефоне", cause = e)
        }
        val code = reason?.code?.toInt() ?: return
        if (code in 4000..4999) throw liveError(code - 4000, reason?.message.orEmpty())
    }

    /** Почему сервер закрыл «есть новое»: код 4000 + HTTP-код, в тексте — код ошибки. */
    private fun liveError(status: Int, code: String): ApiError = ApiError(
        status,
        code.ifEmpty { "http_$status" },
        when (status) {
            401 -> "Вход устарел — войдите снова"
            403 -> "Этот телефон больше не в семье"
            426 -> "Обновите Planovo — эта версия устарела для семьи"
            else -> "Сервер закрыл соединение (ошибка $status)"
        },
    )

    // Тип тела — по месту вызова (reified): по нему берётся сериализатор.
    private inline fun <reified B : Any> HttpRequestBuilder.json(body: B) {
        setBody(TextContent(Wire.json.encodeToString(serializer<B>(), body), ContentType.Application.Json))
    }

    private suspend inline fun <reified T> send(
        method: HttpMethod,
        path: String,
        auth: Boolean = true,
        // Не «build»: внутри запроса так зовётся метод самого HttpRequestBuilder — он бы и вызвался.
        crossinline extra: HttpRequestBuilder.() -> Unit = {},
    ): T {
        val response: HttpResponse = try {
            http.request(baseUrl.trimEnd('/') + path) {
                this.method = method
                header(Wire.CLIENT_HEADER, client)
                if (auth) token()?.let { bearerAuth(it) }
                extra(this)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ApiError(0, ApiError.OFFLINE, "Нет связи с сервером — данные подождут в телефоне", cause = e)
        }
        if (!response.status.isSuccess()) throw response.error()
        return try {
            Wire.json.decodeFromString(serializer<T>(), response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ApiError(response.status.value, "bad_response", "Сервер ответил непонятно — обновите Planovo", cause = e)
        }
    }

    private suspend fun HttpResponse.error(): ApiError {
        val body = try {
            Wire.json.decodeFromString(ErrorBody.serializer(), bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val code = status.value
        return when {
            body != null -> ApiError(code, body.error, body.message, body.retryAfter)
            code >= 500 -> ApiError(code, ApiError.OFFLINE, "Сервер сейчас не отвечает — попробуйте позже")
            else -> ApiError(code, "http_$code", "Сервер ответил ошибкой $code")
        }
    }

    companion object {
        /** Сколько изменений забирать за раз (сервер отдаёт не больше 1 000 и ~4 МБ). */
        const val PULL_LIMIT = 500

        /** Пинг WebSocket — как у сервера: оборванное соединение видно за ~40 с (OkHttp пингует сам, своей настройкой). */
        const val PING_MS = 20_000L
    }
}
