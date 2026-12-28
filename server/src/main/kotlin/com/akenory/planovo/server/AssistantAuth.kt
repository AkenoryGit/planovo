package com.akenory.planovo.server

import com.akenory.planovo.core.wire.Wire
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receiveParameters
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.time.ZoneId
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Кто обращается через помощника: человек [user], его подключение [name] и часовой пояс браузера при входе. */
data class AssistantCaller(val connection: Long, val user: Long, val name: String, val zone: ZoneId)

/** Проверенный запрос входа от программы. */
data class AuthRequest(val clientId: String, val name: String, val redirect: String, val challenge: String, val state: String?)

class OAuthError(val code: String, val status: HttpStatusCode = HttpStatusCode.BadRequest) : Exception(code)

/** Отказ с понятным текстом: на странице входа — человеку, в ответе команды — помощнику. */
class AssistantRefusal(override val message: String) : Exception(message)

internal fun refuse(message: String): Nothing = throw AssistantRefusal(message)

/**
 * Вход помощника (OAuth 2.1 с PKCE), как в «Персоналке»: программа сама находит адреса, регистрируется и открывает
 * нашу страницу, а человек входит там же, как в приложении, — почтой и кодом из письма. Программа получает только
 * свои ключи: доступ на час и продление, которое меняется при каждом обмене. Возврат — лишь на сайты ChatGPT и
 * Claude или на компьютер самого человека.
 */
class AssistantAuth(private val s: Services) {
    private val random = SecureRandom()
    val origin: String = s.config.publicUrl

    fun register(c: Connection, body: JsonObject): JsonObject {
        val uris = (body["redirect_uris"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        if (uris.isEmpty() || uris.size > 10 || uris.any { !trusted(it) }) throw OAuthError("invalid_redirect_uri")
        val method = body.text("token_endpoint_auth_method").ifEmpty { "client_secret_basic" }
        if (method !in METHODS) throw OAuthError("invalid_client_metadata")
        val id = UUID.randomUUID().toString()
        val secret = if (method == "none") null else key()
        val name = body.text("client_name").filter { !it.isISOControl() }.trim().take(60).ifEmpty { "Помощник" }
        c.update(
            "INSERT INTO assistant_clients (id, name, redirect_uris, auth_method, secret_hash) VALUES (?, ?, ?, ?, ?)",
            id, name, c.createArrayOf("text", uris.toTypedArray()), method, secret?.let(Tokens::hash),
        )
        return buildJsonObject {
            put("client_id", id)
            put("client_id_issued_at", System.currentTimeMillis() / 1000)
            secret?.let {
                put("client_secret", it)
                put("client_secret_expires_at", 0)
            }
            put("client_name", name)
            putJsonArray("redirect_uris") { uris.forEach { add(it) } }
            putJsonArray("grant_types") { add("authorization_code"); add("refresh_token") }
            putJsonArray("response_types") { add("code") }
            put("token_endpoint_auth_method", method)
        }
    }

    /** Запрос входа проверен; иначе — текст для страницы: возвращать браузер по непроверенному адресу нельзя. */
    fun request(c: Connection, p: Parameters): AuthRequest {
        val (name, uris) = c.queryOne("SELECT name, redirect_uris FROM assistant_clients WHERE id = ?", p["client_id"].orEmpty()) { rs ->
            @Suppress("UNCHECKED_CAST")
            rs.getString(1) to (rs.getArray(2).array as Array<String>).toList()
        } ?: throw AssistantRefusal("Программа не зарегистрирована. Удалите подключение в ChatGPT или Claude и добавьте его заново.")
        val redirect = p["redirect_uri"] ?: uris.singleOrNull().orEmpty()
        if (!trusted(redirect) || uris.none { sameRedirect(it, redirect) }) throw AssistantRefusal("Адрес возврата не подходит. Добавьте подключение заново.")
        val challenge = p["code_challenge"].orEmpty()
        if (p["response_type"] != "code" || p["code_challenge_method"] != "S256" || !CHALLENGE.matches(challenge)) {
            throw AssistantRefusal("Программа прислала неполный запрос. Добавьте подключение заново.")
        }
        p["resource"]?.let { if (!ours(it)) throw AssistantRefusal("Программа просит доступ не к этому серверу.") }
        return AuthRequest(p["client_id"]!!, name, redirect, challenge, p["state"])
    }

    /** Человек [user] разрешил доступ: одноразовый код для программы. */
    fun approve(c: Connection, request: AuthRequest, user: Long, zone: String?): String {
        val code = key()
        c.update(
            """
            INSERT INTO assistant_connections (user_id, client_id, name, zone, redirect_uri, code_hash, code_until, challenge)
            VALUES (?, ?, ?, ?, ?, ?, now() + interval '5 minutes', ?)
            """.trimIndent(),
            user, request.clientId, request.name, zone(zone).id, request.redirect, Tokens.hash(code), request.challenge,
        )
        return code
    }

    /** Ключи по коду или по ключу продления. `null` — отказ `invalid_grant`; закрытие подключения при этом сохраняется. */
    fun token(c: Connection, p: Parameters, basic: String?): JsonObject? {
        val client = client(c, p, basic)
        p["resource"]?.let { if (!ours(it)) throw OAuthError("invalid_target") }
        val connection = when (p["grant_type"]) {
            "authorization_code" -> byCode(c, client, p)
            "refresh_token" -> byRefresh(c, client, p["refresh_token"].orEmpty())
            else -> throw OAuthError("unsupported_grant_type")
        } ?: return null
        val access = key()
        val refresh = key()
        c.update(
            """
            INSERT INTO assistant_spent_refresh (hash, connection_id)
            SELECT refresh_hash, id FROM assistant_connections WHERE id = ? AND refresh_hash IS NOT NULL ON CONFLICT DO NOTHING
            """.trimIndent(),
            connection,
        )
        c.update(
            """
            UPDATE assistant_connections SET code_hash = NULL, code_until = NULL, challenge = NULL, access_hash = ?,
                access_until = now() + $ACCESS_SECONDS * interval '1 second', refresh_hash = ?, unproven = true, used_at = now()
            WHERE id = ?
            """.trimIndent(),
            Tokens.hash(access), Tokens.hash(refresh), connection,
        )
        return buildJsonObject {
            put("access_token", access)
            put("token_type", "Bearer")
            put("expires_in", ACCESS_SECONDS)
            put("refresh_token", refresh)
            put("scope", "$SCOPE $OFFLINE")
        }
    }

    private fun client(c: Connection, p: Parameters, basic: String?): String {
        val pair = basic?.takeIf { it.startsWith("Basic ", ignoreCase = true) }?.let {
            runCatching { String(Base64.getDecoder().decode(it.substring(6).trim())).split(":", limit = 2).map { v -> URLDecoder.decode(v, "UTF-8") } }.getOrNull()
        }
        val id = pair?.getOrNull(0) ?: p["client_id"].orEmpty()
        val secret = pair?.getOrNull(1) ?: p["client_secret"]
        val (method, hash) = c.queryOne("SELECT auth_method, secret_hash FROM assistant_clients WHERE id = ?", id) { it.getString(1) to it.getBytes(2) }
            ?: throw OAuthError("invalid_client", HttpStatusCode.Unauthorized)
        if (method != "none" && (secret == null || !MessageDigest.isEqual(hash, Tokens.hash(secret)))) throw OAuthError("invalid_client", HttpStatusCode.Unauthorized)
        return id
    }

    private fun byCode(c: Connection, client: String, p: Parameters): Long? {
        class Row(val id: Long, val alive: Boolean, val challenge: String, val redirect: String)
        val row = c.queryOne(
            "SELECT id, code_until > now(), challenge, redirect_uri FROM assistant_connections WHERE code_hash = ? AND client_id = ? FOR UPDATE",
            Tokens.hash(p["code"].orEmpty()), client,
        ) { Row(it.getLong(1), it.getBoolean(2), it.getString(3), it.getString(4)) } ?: return null
        val sent = base64(MessageDigest.getInstance("SHA-256").digest(p["code_verifier"].orEmpty().toByteArray()))
        val proven = MessageDigest.isEqual(sent.toByteArray(), row.challenge.toByteArray())
        if (row.alive && proven && (p["redirect_uri"] ?: row.redirect) == row.redirect) return row.id
        // Код одноразовый: неверная попытка его сжигает.
        close(c, row.id)
        return null
    }

    private fun byRefresh(c: Connection, client: String, token: String): Long? {
        val hash = Tokens.hash(token)
        c.queryOne("SELECT id FROM assistant_connections WHERE refresh_hash = ? AND client_id = ? FOR UPDATE", hash, client) { it.getLong(1) }?.let { return it }
        // Уже обменянный ключ: ответ потерялся или программа продлила вход дважды сразу. Позже — ключ украден, отключаем.
        val (id, forgiven) = c.queryOne(
            """
            SELECT a.id, s.spent_at > now() - interval '2 minutes' OR (a.unproven AND s.spent_at =
                (SELECT max(x.spent_at) FROM assistant_spent_refresh x WHERE x.connection_id = a.id))
            FROM assistant_spent_refresh s JOIN assistant_connections a ON a.id = s.connection_id
            WHERE s.hash = ? AND a.client_id = ? FOR UPDATE OF a
            """.trimIndent(),
            hash, client,
        ) { it.getLong(1) to it.getBoolean(2) } ?: return null
        if (forgiven) return id
        close(c, id)
        return null
    }

    /** Чей ключ; `null` — войти заново. */
    fun caller(c: Connection, token: String?): AssistantCaller? {
        if (token.isNullOrEmpty()) return null
        val caller = c.queryOne(
            """
            SELECT a.id, a.user_id, a.name, a.zone FROM assistant_connections a JOIN users u ON u.id = a.user_id
            WHERE a.access_hash = ? AND a.access_until > now() AND u.deleted_at IS NULL
            """.trimIndent(),
            Tokens.hash(token),
        ) { AssistantCaller(it.getLong(1), it.getLong(2), it.getString(3), zone(it.getString(4))) } ?: return null
        c.update("UPDATE assistant_connections SET used_at = now(), unproven = false WHERE id = ?", caller.connection)
        return caller
    }

    fun revoke(c: Connection, p: Parameters, basic: String?) {
        val client = client(c, p, basic)
        val hash = Tokens.hash(p["token"].orEmpty())
        c.update("DELETE FROM assistant_connections WHERE client_id = ? AND (access_hash = ? OR refresh_hash = ?)", client, hash, hash)
    }

    private fun close(c: Connection, connection: Long) {
        c.update("DELETE FROM assistant_connections WHERE id = ?", connection)
    }

    private fun ours(resource: String) = resource.trimEnd('/').let { it == origin || it == "$origin/mcp" }

    private fun key(): String = base64(ByteArray(32).also(random::nextBytes))

    companion object {
        const val SCOPE = "planovo"

        /** Без этой отметки ChatGPT и Claude не ждут продления входа и просят войти заново. */
        const val OFFLINE = "offline_access"
        val METHODS = listOf("none", "client_secret_post", "client_secret_basic")
        private const val ACCESS_SECONDS = 3600
        private val CHALLENGE = Regex("[A-Za-z0-9_-]{43}")
        private val SITES = setOf("claude.ai", "claude.com", "chatgpt.com", "chat.openai.com", "platform.openai.com")
        private val LOCAL = setOf("localhost", "127.0.0.1")

        /** Браузер не сказал свой пояс — берём пояс семьи, для которой приложение сделано. */
        private val HOME_ZONE = ZoneId.of("Asia/Yekaterinburg")

        fun zone(id: String?): ZoneId = id?.takeIf { it.length <= 60 }?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: HOME_ZONE

        fun trusted(uri: String): Boolean {
            val u = runCatching { URI(uri) }.getOrNull() ?: return false
            if (u.fragment != null || u.userInfo != null || uri.any { it.isISOControl() }) return false
            return u.scheme == "https" && u.host in SITES && u.port == -1 || u.scheme == "http" && u.host in LOCAL
        }

        /** Адрес — один из записанных; у программы на компьютере порт каждый раз свой (RFC 8252). */
        private fun sameRedirect(saved: String, sent: String): Boolean {
            if (saved == sent) return true
            val a = URI(saved)
            val b = URI(sent)
            return a.scheme == "http" && b.scheme == "http" && a.host == b.host && a.path == b.path && a.query == b.query
        }

        private fun base64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        /** Закрыть все подключения человека (удалил аккаунт). */
        fun closeAll(c: Connection, user: Long) {
            c.update("DELETE FROM assistant_connections WHERE user_id = ?", user)
        }

        /** Чистка: подключения, которыми не пользовались 90 дней, начатый и брошенный вход, программы без подключений. */
        fun purge(c: Connection) {
            c.update("DELETE FROM assistant_connections WHERE used_at < now() - interval '90 days' OR (access_hash IS NULL AND code_until < now())")
            c.update("DELETE FROM assistant_spent_refresh WHERE spent_at < now() - interval '90 days'")
            c.update(
                """
                DELETE FROM assistant_clients p WHERE p.created_at < now() - interval '90 days'
                AND NOT EXISTS (SELECT 1 FROM assistant_connections a WHERE a.client_id = p.id)
                """.trimIndent(),
            )
        }
    }
}

/** Не больше [perMinute] обращений за последние 60 секунд по одному ключу. Сервер один — хватает памяти процесса. */
class RateLimit(private val perMinute: Int, private val now: () -> Long = System::currentTimeMillis) {
    private val hits = ConcurrentHashMap<String, ArrayDeque<Long>>()

    /** Учесть обращение; false — предел исчерпан. */
    fun allow(key: String): Boolean {
        val now = now()
        if (hits.size > 10_000) hits.entries.removeIf { (_, q) -> synchronized(q) { (q.lastOrNull() ?: 0L) <= now - MINUTE } }
        val queue = hits.computeIfAbsent(key) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && queue.first() <= now - MINUTE) queue.removeFirst()
            if (queue.size >= perMinute) return false
            queue.addLast(now)
            return true
        }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}

private val log = LoggerFactory.getLogger("planovo.assistant")

/** Адреса входа: описания для программ (`/.well-known/…`), регистрация, страница входа, ключи, отключение. */
fun Route.assistantAuth(s: Services) {
    val auth = s.assistant.auth
    val origin = auth.origin
    val limit = RateLimit(perMinute = 30)

    suspend fun ApplicationCall.oauth(block: suspend () -> Unit) {
        response.header(HttpHeaders.CacheControl, "no-store")
        try {
            if (!limit.allow(ip(s).orEmpty())) throw OAuthError("temporarily_unavailable", HttpStatusCode.TooManyRequests)
            block()
        } catch (e: OAuthError) {
            respondJson(buildJsonObject { put("error", e.code) }, e.status)
        }
    }

    for (path in listOf("/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp")) {
        get(path) {
            call.respondJson(
                buildJsonObject {
                    put("resource", "$origin/mcp")
                    putJsonArray("authorization_servers") { add(origin) }
                    putJsonArray("scopes_supported") { add(AssistantAuth.SCOPE) }
                    putJsonArray("bearer_methods_supported") { add("header") }
                    put("resource_name", "Planovo")
                },
            )
        }
    }
    for (path in listOf("/.well-known/oauth-authorization-server", "/.well-known/oauth-authorization-server/mcp")) {
        get(path) {
            call.respondJson(
                buildJsonObject {
                    put("issuer", origin)
                    put("authorization_endpoint", "$origin/mcp/authorize")
                    put("token_endpoint", "$origin/mcp/token")
                    put("registration_endpoint", "$origin/mcp/register")
                    put("revocation_endpoint", "$origin/mcp/revoke")
                    putJsonArray("response_types_supported") { add("code") }
                    putJsonArray("grant_types_supported") { add("authorization_code"); add("refresh_token") }
                    putJsonArray("code_challenge_methods_supported") { add("S256") }
                    putJsonArray("token_endpoint_auth_methods_supported") { AssistantAuth.METHODS.forEach { add(it) } }
                    putJsonArray("scopes_supported") { add(AssistantAuth.SCOPE); add(AssistantAuth.OFFLINE) }
                },
            )
        }
    }
    post("/mcp/register") {
        call.oauth {
            val body = runCatching { Wire.json.parseToJsonElement(call.receiveText()) as JsonObject }.getOrNull() ?: throw OAuthError("invalid_client_metadata")
            call.respondJson(s.db.io { c -> auth.register(c, body) }, HttpStatusCode.Created)
        }
    }
    post("/mcp/token") {
        call.oauth {
            val form = call.receiveParameters()
            val answer = s.db.io { c -> auth.token(c, form, call.request.header(HttpHeaders.Authorization)) }
            call.respondJson(answer ?: throw OAuthError("invalid_grant"))
        }
    }
    post("/mcp/revoke") {
        call.oauth {
            val form = call.receiveParameters()
            s.db.io { c -> auth.revoke(c, form, call.request.header(HttpHeaders.Authorization)) }
            call.respondJson(JsonObject(emptyMap()))
        }
    }
    get("/mcp/authorize") {
        val params = call.request.queryParameters
        val screen = try {
            LoginScreen(s.db.io { c -> auth.request(c, params) }, params)
        } catch (e: AssistantRefusal) {
            LoginScreen(null, params, e.message)
        }
        call.login(screen)
    }
    post("/mcp/authorize") {
        val form = call.receiveParameters()
        val request = try {
            s.db.io { c -> auth.request(c, form) }
        } catch (e: AssistantRefusal) {
            return@post call.login(LoginScreen(null, form, e.message))
        }
        try {
            if (!limit.allow(call.ip(s).orEmpty())) throw AssistantRefusal("Слишком много попыток. Подождите минуту.")
            val email = Emails.normalize(form["email"].orEmpty()) ?: throw Errors.invalidEmail()
            val code = form["login_code"]?.filter { it.isDigit() }
            if (code == null) {
                val early = try {
                    call.sendCode(s, email)
                    null
                } catch (e: ApiException) {
                    // Нажали дважды или просят новое письмо раньше минуты: код из прежнего подходит, поле для него нужно.
                    if (e.retryAfter == null || !s.db.io { s.logins.isWaiting(it, email) }) throw e
                    "Письмо уже отправлено, код из него подходит. Новое можно запросить через ${Errors.waitText(e.retryAfter)}."
                }
                return@post call.login(LoginScreen(request, form, early, email, codeSent = true))
            }
            // Неверную попытку надо записать, поэтому ошибку показываем уже после транзакции.
            val result = s.db.io { c ->
                when (val check = s.logins.check(c, email, code)) {
                    CodeCheck.Ok -> {
                        val user = c.queryOne("SELECT id FROM users WHERE email = ? AND deleted_at IS NULL", email) { it.getLong(1) }
                        when {
                            user == null -> NO_ACCOUNT
                            s.families.familyOf(c, user) == null -> NO_FAMILY
                            else -> Granted(auth.approve(c, request, user, form["zone"]))
                        }
                    }
                    else -> check
                }
            }
            when (result) {
                is Granted -> {
                    call.closedPage(nonce = null)
                    val back = URLBuilder(request.redirect).apply {
                        parameters.append("code", result.code)
                        request.state?.let { parameters.append("state", it) }
                    }
                    call.response.header(HttpHeaders.Location, back.buildString())
                    call.respond(HttpStatusCode.Found)
                }
                is CodeCheck.Wrong -> call.login(LoginScreen(request, form, Errors.wrongCode(result.attemptsLeft).message, email, codeSent = true))
                CodeCheck.Expired -> throw Errors.codeExpired()
                else -> throw AssistantRefusal(result as String)
            }
        } catch (e: AssistantRefusal) {
            call.login(LoginScreen(request, form, e.message))
        } catch (e: ApiException) {
            call.login(LoginScreen(request, form, e.message))
        }
    }
}

private class Granted(val code: String)

private const val NO_ACCOUNT = "С этой почтой в Planovo ещё не входили. Введите ту, что указана в приложении: «Ещё» → «Семья»."
private const val NO_FAMILY = "Вы пока не в семье: помощник работает с общим бюджетом. Создайте семью в приложении: «Ещё» → «Семья»."

/** Код входа на почту — тот же, что для приложения, с теми же пределами. */
private suspend fun ApplicationCall.sendCode(s: Services, email: String) {
    if (!s.mailer.enabled) throw Errors.mailDisabled()
    val ip = ip(s)
    val code = s.db.io { s.logins.prepare(it, email, ip) }
    val (subject, text) = loginMail(code)
    try {
        s.mailer.send(email, subject, text)
    } catch (e: MailException) {
        log.warn("Письмо с кодом не ушло: ${e.message}")
        s.db.io { s.logins.cancel(it, email) }
        throw Errors.mailFailed()
    }
}

/** Что показать на странице входа: почта, потом код ([codeSent]); [request] == null — подключить нельзя. */
private class LoginScreen(
    val request: AuthRequest?,
    val params: Parameters,
    val problem: String? = null,
    val email: String = params["email"].orEmpty(),
    val codeSent: Boolean = false,
)

private suspend fun ApplicationCall.login(screen: LoginScreen) {
    val nonce = Tokens.new().takeLast(20)
    closedPage(nonce)
    respondText(loginPage(screen, nonce), ContentType.Text.Html)
}

/** Страницу входа не вставить в чужую и не сохранить; `form-action` не задаём — браузер не пустил бы обратно в ChatGPT. */
private fun ApplicationCall.closedPage(nonce: String?) {
    val own = nonce?.let { "'nonce-$it'" } ?: "'none'"
    response.header("Content-Security-Policy", "default-src 'none'; style-src $own; script-src $own; base-uri 'none'; frame-ancestors 'none'")
    response.header("X-Frame-Options", "DENY")
    response.header("X-Content-Type-Options", "nosniff")
    response.header("Referrer-Policy", "no-referrer")
    response.header(HttpHeaders.CacheControl, "no-store")
}

private val PASSED = listOf("client_id", "redirect_uri", "response_type", "code_challenge", "code_challenge_method", "state", "resource", "zone")

private fun loginPage(screen: LoginScreen, nonce: String): String {
    val request = screen.request ?: return page(
        "Не получилось подключить", "<h1>Не получилось подключить</h1><p>${html(screen.problem.orEmpty())}</p>", LOGIN_STYLE, nonce,
    )
    val hidden = PASSED.mapNotNull { name -> screen.params[name]?.let { """<input type="hidden" name="$name" value="${html(it)}">""" } }.joinToString("\n")
    val problem = screen.problem?.let { """<p class="problem" role="alert">${html(it)}</p>""" }.orEmpty()
    val back = "После входа вы вернётесь на ${html(Url(request.redirect).host)}."
    val body = if (screen.codeSent) {
        """
        <h1>Введите код</h1>
        <p>Мы отправили его на ${html(screen.email)}. Он действует 10 минут.</p>
        <form action="/mcp/authorize" method="post">
          $hidden
          <input type="hidden" name="email" value="${html(screen.email)}">
          <label for="login_code">Код из письма</label>
          <input id="login_code" name="login_code" inputmode="numeric" autocomplete="one-time-code" maxlength="12" required autofocus>
          $problem
          <button type="submit">Подключить</button>
        </form>
        <form action="/mcp/authorize" method="post">
          $hidden
          <input type="hidden" name="email" value="${html(screen.email)}">
          <p class="note">Письма нет? Загляните в «Спам» или попросите новое.</p>
          <button type="submit" class="second">Отправить код ещё раз</button>
        </form>
        <p class="note">$back</p>
        """.trimIndent()
    } else {
        """
        <h1>Подключить «${html(request.name)}»</h1>
        <p>Помощник увидит бюджет вашей семьи: остаток, планы, траты, поступления, кредиты и прогноз. Он сможет записывать траты
        из выписок, отмечать и менять планы. Каждую его запись можно отменить.</p>
        <p class="note">Суммы, названия и выписки, о которых вы спрашиваете, получит сервис ИИ.</p>
        <form action="/mcp/authorize" method="post">
          $hidden
          <label for="email">Почта, с которой вы входите в Planovo</label>
          <input id="email" name="email" type="email" autocomplete="email" value="${html(screen.email)}" required>
          $problem
          <button type="submit">Получить код</button>
        </form>
        <p class="note">$back</p>
        <script nonce="$nonce">
          try {
            var zone = document.createElement('input');
            zone.type = 'hidden'; zone.name = 'zone'; zone.value = Intl.DateTimeFormat().resolvedOptions().timeZone;
            if (zone.value && !document.querySelector('[name=zone]')) document.querySelector('form').appendChild(zone);
          } catch (e) {}
        </script>
        """.trimIndent()
    }
    return page("Подключить помощника", body, LOGIN_STYLE, nonce)
}

private val LOGIN_STYLE = """
      form { margin: 32px 0; }
      label { display: block; margin-bottom: 8px; }
      input { width: 100%; box-sizing: border-box; font: inherit; padding: 12px; border: 1px solid var(--pencil); border-radius: 8px; background: var(--paper); color: var(--ink); }
      button { margin-top: 16px; width: 100%; font: inherit; font-weight: 600; padding: 12px; border: 0; border-radius: 8px; background: var(--ink); color: var(--paper); cursor: pointer; }
      .second { margin-top: 0; background: none; color: var(--ink); border: 1px solid var(--pencil); }
      .problem { color: #b3261e; }
      @media (prefers-color-scheme: dark) { .problem { color: #f2a3a3; } }
""".trim()

/** Текст внутрь страницы: разметка в нём не действует. */
internal fun html(text: String): String = buildString {
    for (ch in text) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(ch)
        }
    }
}

internal fun JsonObject.text(name: String): String = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

internal suspend fun ApplicationCall.respondJson(json: JsonElement, status: HttpStatusCode = HttpStatusCode.OK) =
    respondText(json.toString(), ContentType.Application.Json, status)
