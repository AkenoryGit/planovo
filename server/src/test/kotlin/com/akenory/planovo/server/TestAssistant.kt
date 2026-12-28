package com.akenory.planovo.server

import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Demo
import com.akenory.planovo.core.wire.Wire
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64

/** «Сегодня» в тестах помощника: понедельник, 28 декабря 2026, вечер в Екатеринбурге. */
val ASSISTANT_TODAY = LocalDate(2026, 12, 28)
val ASSISTANT_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-28T14:30:00Z"), ZoneOffset.UTC)

/** Вымышленная семья ведёт учёт месяц и ни разу ничего не отметила. */
fun monthWithoutMarks(): Budget = Demo.budget(LocalDate(2026, 11, 28))

/** Программа, которая подключается к серверу: регистрируется и просит доступ, как ChatGPT. */
class TestProgram(private val http: HttpClient, val redirect: String = "https://chatgpt.com/connector/oauth/test", private val secretBy: String = "none") {
    val verifier = "v".repeat(20) + System.nanoTime() + "x".repeat(30)
    val challenge: String = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    lateinit var id: String
    var secret: String? = null

    suspend fun register(name: String = "ChatGPT"): HttpResponse {
        val response = http.post("/mcp/register") {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("client_name", name)
                    put("token_endpoint_auth_method", secretBy)
                    putJsonArray("redirect_uris") { add(JsonPrimitive(redirect)) }
                },
            )
        }
        if (response.status == HttpStatusCode.Created) {
            val body = response.json()
            id = body.str("client_id")
            secret = body["client_secret"]?.let { (it as JsonPrimitive).content }
        }
        return response
    }

    private fun request() = parameters {
        append("response_type", "code")
        append("client_id", id)
        append("redirect_uri", redirect)
        append("code_challenge", challenge)
        append("code_challenge_method", "S256")
        append("state", "s-1")
        append("resource", "https://planovo-app.ru/mcp")
    }

    suspend fun page(): HttpResponse = http.get("/mcp/authorize") { request().forEach { name, values -> parameter(name, values[0]) } }

    /** Отправить форму входа: только почту или почту с кодом. */
    suspend fun submit(email: String, code: String? = null, zone: String? = null): HttpResponse = http.submitForm(
        "/mcp/authorize",
        parameters {
            appendAll(request())
            append("email", email)
            code?.let { append("login_code", it) }
            zone?.let { append("zone", it) }
        },
    )

    suspend fun token(vararg fields: Pair<String, String>): HttpResponse = http.submitForm(
        "/mcp/token",
        parameters {
            append("client_id", id)
            secret?.let { append("client_secret", it) }
            fields.forEach { (k, v) -> append(k, v) }
        },
    )

    suspend fun exchange(code: String, verifier: String = this.verifier) =
        token("grant_type" to "authorization_code", "code" to code, "code_verifier" to verifier, "redirect_uri" to redirect)

    suspend fun refresh(key: String) = token("grant_type" to "refresh_token", "refresh_token" to key)
}

/** Код из адреса, на который вернулся браузер. */
fun HttpResponse.returnedCode(): String = Url(headers[HttpHeaders.Location]!!).parameters["code"]!!

/** Подключённый помощник: вызывает команды по MCP с ключом [key]. */
class TestAssistant(private val http: HttpClient, val key: String) {
    suspend fun rpc(method: String, params: JsonObject = JsonObject(emptyMap())): HttpResponse = http.post("/mcp") {
        header(HttpHeaders.Authorization, "Bearer $key")
        header(HttpHeaders.Accept, "application/json, text/event-stream")
        contentType(ContentType.Application.Json)
        setBody(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", method)
                put("params", params)
            },
        )
    }

    private suspend fun call(name: String, arguments: JsonObject): Pair<String, Boolean> {
        val response = rpc("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) })
        check(response.status == HttpStatusCode.OK) { "$name: ${response.status} ${response.bodyAsText()}" }
        val result = response.json().obj("result")
        return result.list("content").single().str("text") to (result["isError"] == JsonPrimitive(true))
    }

    /** Ответ команды; отказ — ошибка теста. */
    suspend fun ask(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val (text, refused) = call(name, buildJsonObject(arguments))
        check(!refused) { "$name отказала: $text" }
        return Wire.json.parseToJsonElement(text) as JsonObject
    }

    /** Текст отказа. */
    suspend fun refusal(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): String {
        val (text, refused) = call(name, buildJsonObject(arguments))
        check(refused) { "$name должна была отказать, а ответила: $text" }
        return text
    }
}

/** Клиент без переходов по адресам возврата: браузер в тесте не ходит в ChatGPT. */
fun ApplicationTestBuilder.browser(): HttpClient = createClient {
    followRedirects = false
    install(ContentNegotiation) { json(Wire.json) }
}

/** Подключить помощника к человеку с почтой [email]: весь путь, как в ChatGPT. */
suspend fun ApplicationTestBuilder.connect(server: TestServer, email: String, zone: String? = "Asia/Yekaterinburg", name: String = "ChatGPT"): TestAssistant {
    val http = browser()
    val program = TestProgram(http)
    check(program.register(name).status == HttpStatusCode.Created)
    check(program.submit(email, zone = zone).status == HttpStatusCode.OK)
    val back = program.submit(email, server.mailer.code(email), zone)
    check(back.status == HttpStatusCode.Found) { "вход не удался: ${back.status} ${back.bodyAsText()}" }
    val keys = program.exchange(back.returnedCode()).json()
    server.sql("DELETE FROM login_sends WHERE email = ?", email)
    return TestAssistant(http, keys.str("access_token"))
}

/** Почта человека [user] в тестовой семье. */
fun TestServer.email(user: Long): String = query("SELECT email FROM users WHERE id = ?", user) { it.getString(1) }.single()

suspend fun HttpResponse.json(): JsonObject = Wire.json.parseToJsonElement(bodyAsText()) as JsonObject

// --- Чтение ответов ---

fun JsonObject.str(name: String): String = (this[name] as? JsonPrimitive)?.content ?: error("нет «$name»: $this")
fun JsonObject.obj(name: String): JsonObject = this[name] as? JsonObject ?: error("нет «$name»: $this")
fun JsonObject.list(name: String): List<JsonObject> = (this[name] as? JsonArray ?: error("нет «$name»: $this")).map { it as JsonObject }
fun JsonObject.texts(name: String): List<String> = (this[name] as? JsonArray ?: error("нет «$name»: $this")).map { (it as JsonPrimitive).content }
fun JsonObject.num(name: String): Double = str(name).toDouble()

/** Операция из списка по номеру. */
fun List<JsonObject>.op(ref: String): JsonObject = firstOrNull { it["operation"] == JsonPrimitive(ref) } ?: error("нет $ref: $this")

/** Строка выписки в запросе помощника. */
class Row(val date: String, val amount: Double, val text: String, val category: String? = null)

/** Поля review_statement: счёт, дни и строки. */
fun JsonObjectBuilder.statement(account: String, from: String, to: String, vararg rows: Row) {
    put("account", account)
    put("from", from)
    put("to", to)
    putJsonArray("rows") {
        for (row in rows) addJsonObject {
            put("date", row.date)
            put("amount", row.amount)
            put("text", row.text)
            row.category?.let { put("category", it) }
        }
    }
}

/** Список объектов с одинаковыми по смыслу полями: `items`, `changes`. */
fun JsonObjectBuilder.items(name: String, vararg items: Map<String, Any>) {
    putJsonArray(name) { items.forEach { fields -> addJsonObject { fields.forEach { (k, v) -> put(k, element(v)) } } } }
}

/** Список номеров: `passed`, `operations`. */
fun texts(vararg values: String): JsonArray = JsonArray(values.map(::JsonPrimitive))

private fun element(value: Any): JsonElement = when (value) {
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is List<*> -> texts(*value.map { it.toString() }.toTypedArray())
    else -> JsonPrimitive(value.toString())
}
