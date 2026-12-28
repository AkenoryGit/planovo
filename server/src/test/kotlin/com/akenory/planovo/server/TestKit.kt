package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import com.akenory.planovo.core.sync.Hlc
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.sql.DriverManager

/**
 * База для тестов — настоящий PostgreSQL: `PLANOVO_TEST_DB_URL` (в CI — сервис сборки),
 * пользователь и пароль — `PLANOVO_TEST_DB_USER` / `PLANOVO_TEST_DB_PASSWORD`.
 * Перед каждым тестом схема создаётся заново.
 */
object TestDb {
    private val url = System.getenv("PLANOVO_TEST_DB_URL") ?: "jdbc:postgresql://localhost:5432/planovo_test"
    private val user = System.getenv("PLANOVO_TEST_DB_USER") ?: "postgres"
    private val password = System.getenv("PLANOVO_TEST_DB_PASSWORD") ?: "postgres"

    /** Пустая база без схемы. */
    fun empty(): Db {
        DriverManager.getConnection(url, user, password).use { c ->
            c.createStatement().use { it.execute("DROP SCHEMA IF EXISTS public CASCADE; CREATE SCHEMA public;") }
        }
        return Db(url, user, password, poolSize = 12)
    }

    /** Пустая база с последней схемой. */
    fun fresh(): Db = empty().also { it.migrate() }
}

/** Семья для тестов: люди, их телефоны и токены. */
class Family(val id: Long, val users: List<Long>, val tokens: List<String>)

/** Почта в тестах: письма не уходят, а запоминаются; [fail] — «почта не отвечает». */
class FakeMailer : Mailer {
    val sent = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String, String>>()
    @Volatile var fail = false

    override suspend fun send(to: String, subject: String, text: String) {
        if (fail) throw MailException("почта не отвечает")
        sent += Triple(to, subject, text)
    }

    /** Код из последнего письма на [to]. */
    fun code(to: String): String {
        val text = sent.last { it.first == to }.third
        return Regex("""\b(\d{6})\b""").find(text)!!.groupValues[1]
    }
}

/** Пуши в тестах: не уходят, а запоминаются; токены из [gone] — «больше не действует». */
class FakePusher : Pusher {
    val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
    val gone: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    override suspend fun send(token: String, data: Map<String, String>): PushResult {
        if (token in gone) return PushResult.GONE
        sent += token to data
        return PushResult.SENT
    }

    /** Пуши на телефон с токеном [token]. */
    fun to(token: String): List<Map<String, String>> = sent.filter { it.first == token }.map { it.second }
}

/** Ключи Apple в тестах: свой ключ RSA и токены, подписанные им (как это сделал бы Apple). */
class FakeApple : AppleKeys {
    val pair: java.security.KeyPair = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
    val kid = "test-key"

    override suspend fun key(kid: String) = if (kid == this.kid) pair.public as java.security.interfaces.RSAPublicKey else null

    fun token(
        sub: String,
        email: String? = null,
        verified: Any? = true,
        aud: String = APPLE_AUDIENCE,
        iss: String = "https://appleid.apple.com",
        exp: Long = System.currentTimeMillis() / 1000 + 600,
        kid: String = this.kid,
        alg: String = "RS256",
        key: java.security.PrivateKey = pair.private,
    ): String {
        val header = Jwt.base64("""{"alg":"$alg","kid":"$kid"}""".toByteArray())
        val claims = buildString {
            append("""{"iss":"$iss","aud":"$aud","exp":$exp,"iat":${exp - 600},"sub":"$sub"""")
            if (email != null) append(""","email":"$email"""")
            when (verified) {
                is String -> append(""","email_verified":"$verified"""")
                is Boolean -> append(""","email_verified":$verified""")
            }
            append("}")
        }
        val payload = Jwt.base64(claims.toByteArray())
        val signature = java.security.Signature.getInstance("SHA256withRSA").run {
            initSign(key)
            update("$header.$payload".toByteArray())
            sign()
        }
        return "$header.$payload.${Jwt.base64(signature)}"
    }
}

const val APPLE_AUDIENCE = "com.akenory.planovo"

/** Сервер в тестах: своя база, почта и ключи Apple; семьи можно создать и напрямую ([family]). */
class TestServer(
    config: Config = testConfig(),
    val mailer: FakeMailer = FakeMailer(),
    val apple: FakeApple = FakeApple(),
    mailerOverride: Mailer? = null,
    val pusher: FakePusher = FakePusher(),
    /** Пуши на iPhone (APNs). */
    val apns: FakePusher = FakePusher(),
    pushInterval: Long = 400,
    clock: java.time.Clock = java.time.Clock.systemUTC(),
) : AutoCloseable {
    val db = TestDb.fresh()
    val services = Services(config, db, mailerOverride ?: mailer, apple, pusher, apns, pushInterval, clock)

    /** Запрос к базе в обход сервера — «перевести часы»: сделать код старым, аккаунт удалённым давно и т. п. */
    fun sql(statement: String, vararg params: Any?): Int = db.tx { it.update(statement, *params) }

    fun <T> query(statement: String, vararg params: Any?, row: (java.sql.ResultSet) -> T): List<T> =
        db.tx { it.query(statement, *params, row = row) }

    /** Семья из [people] человек, у каждого по [phones] телефонов (токены — по порядку: человек 1 телефоны…). */
    fun family(people: Int = 2, phones: Int = 1, platform: Platform = Platform.ANDROID): Family = db.tx { c ->
        val users = (1..people).map { services.accounts.createUser(c, "user${System.nanoTime()}-$it@test.ru", "Человек $it") }
        val family = services.accounts.createFamily(c, users.first())
        users.drop(1).forEach { services.accounts.join(c, family, it) }
        val tokens = users.flatMap { u -> (1..phones).map { n -> services.accounts.addDevice(c, u, u * 100 + n, platform) } }
        Family(family, users, tokens)
    }

    /** Человек без семьи с одним телефоном — его токен. */
    fun loner(): String = db.tx { c ->
        val u = services.accounts.createUser(c, "loner${System.nanoTime()}@test")
        services.accounts.addDevice(c, u, 999, Platform.ANDROID)
    }

    override fun close() {
        services.close()
        db.close()
    }

    companion object {
        fun testConfig() = Config(
            dbUrl = "", dbUser = "", dbPassword = "",
            minAndroid = AppVersion(0, 10, 0), minIos = AppVersion(0, 1, 0),
            appleAudiences = setOf(APPLE_AUDIENCE),
        )
    }
}

/** Тест с сервером Ktor в памяти и клиентом с JSON и WebSocket. */
fun TestServer.withApp(block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) = testApplication {
    application { planovo(services) }
    val client = createClient {
        install(ContentNegotiation) { json(Wire.json) }
        install(WebSockets)
    }
    block(client)
}

const val ANDROID = "android/0.10.0"

fun HttpRequestBuilder.auth(token: String, client: String = ANDROID) {
    header(HttpHeaders.Authorization, "Bearer $token")
    header(CLIENT_HEADER, client)
}

suspend fun HttpClient.push(token: String, vararg changes: OutgoingChange): HttpResponse = post("/sync/push") {
    auth(token)
    contentType(ContentType.Application.Json)
    setBody(PushRequest(changes.toList()))
}

suspend fun HttpClient.pushed(token: String, vararg changes: OutgoingChange): PushResponse = push(token, *changes).body()

suspend fun HttpClient.pull(token: String, since: Long = 0, limit: Int? = null): HttpResponse =
    get("/sync/pull?since=$since" + (limit?.let { "&limit=$it" } ?: "")) { auth(token) }

suspend fun HttpClient.pulled(token: String, since: Long = 0, limit: Int? = null): PullResponse = pull(token, since, limit).body()

/** Простое изменение для тестов: номер [id], метка из [millis] и телефона [node]. */
fun change(id: Long, millis: Long = 1_790_000_000_000 + id, node: Long = 1, keys: List<String> = listOf("oneOff:$id"), payload: String = """{"v":1}""") =
    OutgoingChange(id, Hlc(millis, 0, node).encode(), keys, payload)

/** Вход по коду, как в приложении: запросить код, взять его из письма, ввести. Пределы отправки после входа сброшены. */
suspend fun HttpClient.login(server: TestServer, email: String, node: Long, name: String? = null, client: String = ANDROID): LoginResponse {
    val sent = post("/auth/code") {
        header(CLIENT_HEADER, client)
        contentType(ContentType.Application.Json)
        setBody(CodeRequest(email))
    }
    check(sent.status == io.ktor.http.HttpStatusCode.OK) { "код не отправлен: ${sent.status} ${sent.body<String>()}" }
    val normalized = Emails.normalize(email)!!
    val response = post("/auth/verify") {
        header(CLIENT_HEADER, client)
        contentType(ContentType.Application.Json)
        setBody(VerifyRequest(email, server.mailer.code(normalized), node, name))
    }
    check(response.status == io.ktor.http.HttpStatusCode.OK) { "вход не удался: ${response.status} ${response.body<String>()}" }
    server.sql("DELETE FROM login_sends WHERE email = ?", normalized)
    return response.body()
}

/** Запрос с токеном и JSON-телом. */
suspend inline fun <reified T> HttpClient.postJson(path: String, token: String?, body: T): HttpResponse = post(path) {
    header(CLIENT_HEADER, ANDROID)
    if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
    contentType(ContentType.Application.Json)
    setBody(body)
}

suspend fun HttpClient.postEmpty(path: String, token: String): HttpResponse = post(path) { auth(token) }

suspend fun HttpClient.getAuthed(path: String, token: String): HttpResponse = get(path) { auth(token) }

suspend fun HttpClient.deleteAuthed(path: String, token: String): HttpResponse = delete(path) { auth(token) }

