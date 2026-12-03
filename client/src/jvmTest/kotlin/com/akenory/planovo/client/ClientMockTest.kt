package com.akenory.planovo.client

import com.akenory.planovo.core.sync.SyncStore
import com.akenory.planovo.core.wire.Accepted
import com.akenory.planovo.core.wire.ErrorBody
import com.akenory.planovo.core.wire.OutgoingChange
import com.akenory.planovo.core.wire.PullResponse
import com.akenory.planovo.core.wire.PushRequest
import com.akenory.planovo.core.wire.PushResponse
import com.akenory.planovo.core.wire.StoredChange
import com.akenory.planovo.core.wire.Wire
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Клиент без сервера (подставной ответ): заголовки, ошибки, порции отправки и приёма. Настоящий сервер
 * с PostgreSQL проверяет сквозной тест в сборке «Сервер» (`ClientThroughServerTest`).
 */
class ClientMockTest {
    private val json = io.ktor.http.ContentType.Application.Json.toString()

    private fun api(token: String? = "tok-1", handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): PlanovoApi =
        PlanovoApi(HttpClient(MockEngine(handler)), "https://planovo-app.ru/", "android/0.10.0") { token }

    private fun MockRequestHandleScope.ok(body: String) = respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, json))

    @Test
    fun headersAndToken() = runBlocking {
        var seen: HttpRequestData? = null
        api { req ->
            seen = req
            ok("""{"id":5,"name":"Дима","apple":false,"family":7,"новое":"сервер может добавить поле"}""")
        }.account().also { assertEquals(7L, it.family) }
        val r = seen!!
        assertEquals("https://planovo-app.ru/account", r.url.toString())
        assertEquals("android/0.10.0", r.headers[Wire.CLIENT_HEADER])
        assertEquals("Bearer tok-1", r.headers[HttpHeaders.Authorization])
    }

    @Test
    fun crashReportWithoutToken() = runBlocking {
        var seen: HttpRequestData? = null
        val report = com.akenory.planovo.core.wire.CrashReport(
            "android", "0.13.0", 1300, "Pixel 9", "Android 15", "2026-12-03T10:00:00Z", "java.lang.IllegalStateException",
            "java.lang.IllegalStateException: Пусто\n\tat com.akenory.planovo.A.b(A.kt:1)", "0123456789abcdef",
        )
        api { req ->
            seen = req
            ok("""{"ok":true}""")
        }.crash(report)
        val r = seen!!
        assertEquals("https://planovo-app.ru/crash", r.url.toString())
        assertEquals(null, r.headers[HttpHeaders.Authorization], "отчёт — без токена")
        val body = Wire.json.parseToJsonElement(r.body.toByteArray().decodeToString()).jsonObject
        assertEquals("0123456789abcdef", body["fingerprint"]?.jsonPrimitive?.content)
    }

    @Test
    fun loginHasNoToken() = runBlocking {
        var auth: String? = "?"
        api { req ->
            auth = req.headers[HttpHeaders.Authorization]
            ok("""{"retryAfter":60}""")
        }.requestCode("dima@example.ru")
        assertEquals(null, auth, "код на почту — без токена")
    }

    @Test
    fun appleLoginSendsTokenWithoutAuth() = runBlocking {
        var seen: HttpRequestData? = null
        val login = api { req ->
            seen = req
            ok("""{"token":"tok-9","account":{"id":8,"name":"Марина","apple":true},"restored":false}""")
        }.apple("eyJ.apple.token", node = 42, name = "Марина")
        val r = seen!!
        assertEquals("https://planovo-app.ru/auth/apple", r.url.toString())
        assertEquals(null, r.headers[HttpHeaders.Authorization], "вход — без токена")
        val body = Wire.json.parseToJsonElement(r.body.toByteArray().decodeToString()).jsonObject
        assertEquals("eyJ.apple.token", body["identityToken"]?.jsonPrimitive?.content)
        assertEquals(42L, body["node"]?.jsonPrimitive?.long)
        assertEquals("Марина", body["name"]?.jsonPrimitive?.content)
        assertEquals("tok-9", login.token)
        assertTrue(login.account.apple)
    }

    @Test
    fun serverErrorsHaveHumanText() = runBlocking {
        val e = assertFailsWith<ApiError> {
            api {
                respond(
                    Wire.json.encodeToString(ErrorBody.serializer(), ErrorBody("wrong_code", "Неверный код. Осталось попыток: 3")),
                    HttpStatusCode.BadRequest,
                    headersOf(HttpHeaders.ContentType, json),
                )
            }.verify("dima@example.ru", "000000", node = 1)
        }
        assertEquals("wrong_code", e.code)
        assertEquals("Неверный код. Осталось попыток: 3", e.message)

        val gone = assertFailsWith<ApiError> {
            api { respond("""{"error":"unauthorized","message":"Вход устарел — войдите заново"}""", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, json)) }.account()
        }
        assertTrue(gone.signedOut)

        // Прокси отдал страницу вместо JSON (сервер лежит) — это «нет связи», а не непонятная ошибка.
        val down = assertFailsWith<ApiError> { api { respond("<html>502</html>", HttpStatusCode.BadGateway) }.account() }
        assertTrue(down.offline)

        val offline = assertFailsWith<ApiError> { api { throw IOException("нет сети") }.account() }
        assertTrue(offline.offline)
        assertEquals(0, offline.status)
    }

    @Test
    fun inviteCodeKeepsOnlyDigits() = runBlocking {
        var path = ""
        api { req ->
            path = req.url.encodedPath
            ok("""{"id":7,"head":0,"members":[]}""")
        }.accept(" 123 456 ")
        assertEquals("/invites/123456/accept", path)
    }

    /** Телефон в памяти: что ждёт отправки, что принято, место в журнале. */
    private class Store(var outbox: MutableList<OutgoingChange>) : SyncStore {
        var cursor = 0L
        val got = mutableListOf<StoredChange>()
        val cursors = mutableListOf<Long>()
        override suspend fun pending(limit: Int) = outbox.take(limit)
        override suspend fun sent(ids: List<Long>) {
            outbox.removeAll { it.id in ids }
        }
        override suspend fun cursor() = cursor
        override suspend fun receive(changes: List<StoredChange>, cursor: Long) {
            got += changes
            this.cursor = cursor
            cursors += cursor
        }
    }

    @Test
    fun syncPushesInBatchesAndPullsPages() = runBlocking {
        val outbox = (1L..1_203L).map { OutgoingChange(it, "h$it", listOf("oneOff:$it"), "{}") }.toMutableList()
        val store = Store(outbox)
        val journal = (1L..1_203L).map { StoredChange(it, it, "h$it", listOf("oneOff:$it"), "{}", author = 1, at = "") } +
            (1_204L..1_210L).map { StoredChange(it, 10_000 + it, "x$it", listOf("oneOff:${10_000 + it}"), "{}", author = 2, at = "") }
        val batches = mutableListOf<Int>()
        val api = api { req ->
            when (req.url.encodedPath) {
                "/sync/push" -> {
                    val body = Wire.json.decodeFromString(PushRequest.serializer(), req.body.toByteArray().decodeToString())
                    batches += body.changes.size
                    ok(Wire.json.encodeToString(PushResponse.serializer(), PushResponse(body.changes.map { Accepted(it.id, it.id) }, body.changes.last().id)))
                }
                "/sync/pull" -> {
                    val since = req.url.parameters["since"]!!.toLong()
                    val limit = req.url.parameters["limit"]!!.toInt()
                    val page = journal.filter { it.seq > since }.take(limit)
                    val more = journal.any { it.seq > (page.lastOrNull()?.seq ?: since) }
                    ok(Wire.json.encodeToString(PullResponse.serializer(), PullResponse(page, journal.last().seq, more)))
                }
                else -> error("неожиданный адрес ${req.url}")
            }
        }
        val result = Syncer(api, store, pullLimit = 400).sync()
        assertEquals(listOf(500, 500, 203), batches, "по 500 за раз")
        assertEquals(1_203, result.sent)
        assertEquals(1_210, result.received)
        assertEquals(1_210L, result.head)
        assertEquals(listOf(400L, 800L, 1_200L, 1_210L), store.cursors, "место запоминается после каждой порции")
        assertTrue(store.outbox.isEmpty())

        // Второй обмен — ничего нового: отправлять нечего, приём начинается с запомненного места.
        val again = Syncer(api, store).sync()
        assertEquals(SyncResult(0, 0, 1_210), again)
    }

    @Test
    fun wholeJournalForNewPhone() = runBlocking {
        val journal = (1L..7L).map { StoredChange(it, it, "h$it", listOf("k$it"), "{}", at = "") }
        val api = api { req ->
            val since = req.url.parameters["since"]!!.toLong()
            val page = journal.filter { it.seq > since }.take(3)
            ok(Wire.json.encodeToString(PullResponse.serializer(), PullResponse(page, 7, page.lastOrNull()?.seq != 7L)))
        }
        assertEquals(journal, Syncer(api, Store(mutableListOf()), pullLimit = 3).journal())
    }
}
