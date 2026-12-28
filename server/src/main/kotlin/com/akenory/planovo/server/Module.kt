package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.PayloadTooLargeException
import io.ktor.server.plugins.bodylimit.RequestBodyLimit
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.slf4j.event.Level
import java.sql.Connection
import java.time.Clock

/**
 * Всё, что нужно обработчикам: настройки, база, хранилища, почта, проверка входа через Apple, пуши и помощник.
 * В тестах почта, ключи Apple, пуши и часы подменяются.
 */
class Services(
    val config: Config,
    val db: Db,
    val mailer: Mailer = config.mailer(),
    appleKeys: AppleKeys = HttpAppleKeys(),
    val pusher: Pusher = config.pusher(),
    val apns: Pusher = config.apnsPusher(),
    pushInterval: Long = PushQueue.INTERVAL_MS,
    /** Часы сервера: по ним помощник знает, какое сегодня число. */
    val clock: Clock = Clock.systemUTC(),
) : AutoCloseable {
    /** Фоновые дела сервера (пуши): ошибка одного не останавливает остальные. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val accounts = Accounts()
    val logins = Logins()
    val families = Families()
    val friends = Friends(families)
    val sync = SyncStore()
    val live = Live()
    val apple = AppleVerifier(appleKeys, config.appleAudiences)
    val pushes = PushQueue(db, mapOf("android" to pusher, "ios" to apns), background, pushInterval)
    val crashes = CrashStore()
    val assistant = Assistant(this)

    override fun close() = background.cancel()
}

/** Почта из настроек: ящик SMTP, иначе ключ Postbox, иначе вход по почте «не настроен». */
fun Config.mailer(): Mailer {
    val host = smtpHost
    if (host != null) return SmtpMailer(SmtpClient(host, smtpPort, smtpSecurity, smtpUser, smtpPassword), mailFrom)
    val key = postboxKeyId
    val secret = postboxSecret
    return if (key != null && secret != null) PostboxMailer(key, secret, mailFrom) else NoMailer
}

/** Сервер Planovo: подключить к Ktor (в Main — настоящий, в тестах — тестовый). */
fun Application.planovo(services: Services) {
    install(ContentNegotiation) { json(Wire.json) }
    install(WebSockets) {
        pingPeriodMillis = 20_000L
        timeoutMillis = 40_000L
        maxFrameSize = 64L * 1024
    }
    install(RequestBodyLimit) {
        bodyLimit { call ->
            when (call.request.path()) {
                "/sync/push" -> SyncStore.MAX_PUSH_BYTES
                "/crash" -> CrashStore.MAX_BYTES
                "/mcp" -> Assistant.MAX_BYTES
                else -> 256L * 1024
            }
        }
    }
    install(CallLogging) {
        level = Level.INFO
        filter { call -> call.request.path() != "/health" }
        // Коды приглашений в журнал сервера не пишем.
        format { call -> "${call.response.status()?.value}: ${call.request.httpMethod.value} ${maskCodes(call.request.path())}" }
    }
    install(StatusPages) {
        exception<ApiException> { call, e ->
            e.retryAfter?.let { call.response.headers.append(HttpHeaders.RetryAfter, it.toString()) }
            call.respond(e.status, ErrorBody(e.code, e.message, e.retryAfter))
        }
        exception<PayloadTooLargeException> { call, _ -> call.respondTooLarge() }
        exception<BadRequestException> { call, e ->
            if (e.tooLarge()) call.respondTooLarge() else call.respond(HttpStatusCode.BadRequest, ErrorBody("bad_request", "Неверный запрос"))
        }
        exception<Throwable> { call, e ->
            if (e.tooLarge()) {
                call.respondTooLarge()
            } else {
                call.application.log.error("Ошибка при обработке ${call.request.path()}", e)
                call.respond(HttpStatusCode.InternalServerError, ErrorBody("server", "Ошибка сервера — попробуйте позже"))
            }
        }
    }
    routing {
        health(services)
        sync(services)
        accounts(services)
        friends(services)
        crashes(services)
        assistantAuth(services)
        assistantMcp(services)
        pages()
    }
}

/** «/invites/123456/accept» → «/invites/******/accept». */
fun maskCodes(path: String): String = path.replace(Regex("/(join|invites)/[^/]+"), "/$1/******")

private fun Throwable.tooLarge(): Boolean = generateSequence(this) { it.cause }.take(10).any { it is PayloadTooLargeException }

private suspend fun ApplicationCall.respondTooLarge() =
    respond(HttpStatusCode.PayloadTooLarge, ErrorBody("too_large", "Слишком большой запрос"))

/** Жив ли сервер и база — для наблюдения (шаг 10.3). */
private fun Route.health(s: Services) {
    get("/health") {
        val schema = runCatching {
            s.db.io(readOnly = true) { c -> c.queryOne("SELECT max(version) FROM schema_version") { it.getInt(1) } ?: 0 }
        }.getOrNull()
        if (schema == null) {
            call.respond(HttpStatusCode.ServiceUnavailable, Health("db_unavailable", SERVER_VERSION, 0))
        } else {
            call.respond(Health("ok", SERVER_VERSION, schema))
        }
    }
}

/** Обмен изменениями: отдать свои, забрать чужие, «есть новое». */
private fun Route.sync(s: Services) {
    post("/sync/push") {
        val device = call.device(s)
        val family = device.familyId ?: throw Errors.noFamily()
        val changes = SyncStore.validate(call.receive<PushRequest>())
        val response = s.db.io { s.sync.push(it, family, device.userId, device.deviceId, changes) }
        s.live.published(family, response.head)
        // Остальным телефонам семьи — тихий пуш (пачкой, не чаще раза в 30 секунд), открытым — по WebSocket.
        if (response.accepted.isNotEmpty()) s.pushes.changed(family, device.deviceId)
        call.respond(response)
    }

    get("/sync/pull") {
        val device = call.device(s)
        val family = device.familyId ?: throw Errors.noFamily()
        val params = call.request.queryParameters
        val since = params["since"]?.let { it.toLongOrNull() ?: throw Errors.badRequest("Неверный since") } ?: 0L
        if (since < 0) throw Errors.badRequest("Неверный since")
        val limit = params["limit"]?.let { it.toIntOrNull() ?: throw Errors.badRequest("Неверный limit") } ?: SyncStore.DEFAULT_PULL
        if (limit !in 1..SyncStore.MAX_PULL) throw Errors.badRequest("limit — от 1 до ${SyncStore.MAX_PULL}")
        val response = s.db.io(Connection.TRANSACTION_REPEATABLE_READ, readOnly = true) { s.sync.pull(it, family, since, limit) }
        call.respond(response)
    }

    // Пока приложение открыто: при подключении и после каждого нового изменения семьи — {"head": N}.
    // Телефон ничего не шлёт; не вошёл — закрываем с кодом 4000 + HTTP-код (4401, 4403, 4426) и кодом ошибки в тексте.
    webSocket("/sync/live") {
        val device = try {
            call.device(s)
        } catch (e: ApiException) {
            close(CloseReason((4000 + e.status.value).toShort(), e.code))
            return@webSocket
        }
        val family = device.familyId ?: run {
            close(CloseReason(4403.toShort(), "no_family"))
            return@webSocket
        }
        val heads = s.live.subscribe(family)
        s.live.published(family, s.db.io(readOnly = true) { s.sync.head(it, family) })
        val sender = launch {
            heads.collect { head -> outgoing.send(Frame.Text(Wire.json.encodeToString(LiveEvent.serializer(), LiveEvent(head)))) }
        }
        try {
            for (frame in incoming) {
                // Телефон ничего не присылает; пинги отвечает сам Ktor.
            }
        } finally {
            sender.cancel()
        }
    }
}

/**
 * Кто спрашивает: проверка версии приложения ([CLIENT_HEADER]) и токена (`Authorization: Bearer …`).
 * Ошибки — [ApiException]: 400 без версии, 426 «обновите», 401 «войдите заново».
 */
suspend fun ApplicationCall.device(s: Services): DeviceSession {
    client(s)
    val token = request.headers[HttpHeaders.Authorization]?.let(::bearer) ?: throw Errors.unauthorized()
    return s.db.io { s.accounts.session(it, token) } ?: throw Errors.unauthorized()
}

/** Платформа и версия приложения из [CLIENT_HEADER]; нет — 400, старее минимальной — 426. */
fun ApplicationCall.client(s: Services): ClientInfo {
    val client = ClientInfo.parse(request.headers[CLIENT_HEADER]) ?: throw Errors.noClient()
    val min = s.config.minVersion(client.platform)
    if (client.version < min) throw Errors.updateRequired(min)
    return client
}

internal fun bearer(header: String): String? {
    val parts = header.trim().split(' ', limit = 2)
    if (parts.size != 2 || !parts[0].equals("Bearer", ignoreCase = true)) return null
    return parts[1].trim().takeIf { it.isNotEmpty() }
}
