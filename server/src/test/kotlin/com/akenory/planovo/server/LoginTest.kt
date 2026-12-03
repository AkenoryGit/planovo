package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Вход по коду на почту (шаг 10.2): письмо, проверка кода, попытки, пределы отправки, выход. */
class LoginTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    private suspend fun HttpClient.askCode(email: String): HttpResponse = post("/auth/code") {
        header(CLIENT_HEADER, ANDROID)
        contentType(ContentType.Application.Json)
        setBody(CodeRequest(email))
    }

    private suspend fun HttpClient.verify(email: String, code: String, node: Long = 101, name: String? = null): HttpResponse =
        post("/auth/verify") {
            header(CLIENT_HEADER, ANDROID)
            contentType(ContentType.Application.Json)
            setBody(VerifyRequest(email, code, node, name))
        }

    /** «Прошло» [minutes] минут для пределов отправки. */
    private fun later(minutes: Int) =
        server.sql("UPDATE login_sends SET sent_at = sent_at - (? * interval '1 minute')", minutes)

    @Test
    fun codeByMailThenAccount() {
        server.withApp { client ->
            val sent = client.askCode("  Dima@Example.COM ")
            assertEquals(HttpStatusCode.OK, sent.status)
            assertEquals(60, sent.body<CodeSent>().retryAfter)
            val mail = server.mailer.sent.single()
            assertEquals("dima@example.com", mail.first)
            val code = server.mailer.code("dima@example.com")
            assertTrue(code in mail.second, "код — в теме письма: ${mail.second}")

            val login = client.verify("dima@example.com", code, node = 101, name = "  Дима ").body<LoginResponse>()
            assertFalse(login.restored)
            assertEquals(AccountInfo(login.account.id, "dima@example.com", "Дима", apple = false, family = null), login.account)
            assertEquals(login.account, client.getAuthed("/account", login.token).body<AccountInfo>())
            // В базе — не код и не токен, а их отпечатки.
            assertTrue(server.query("SELECT count(*) FROM login_codes") { it.getInt(1) }.single() == 0, "код использован — его больше нет")
            val hashes = server.query("SELECT token_hash FROM devices") { it.getBytes(1) }
            assertEquals(1, hashes.size)
            assertTrue(hashes.single().contentEquals(Tokens.hash(login.token)))

            // Тот же код второй раз не подходит.
            assertEquals("code_expired", client.verify("dima@example.com", code).body<ErrorBody>().error)

            // Второй телефон того же человека — тот же аккаунт, свой токен; имя уже есть — не меняется.
            later(2)
            val second = client.login(server, "dima@example.com", node = 102, name = "Дмитрий")
            assertEquals(login.account.id, second.account.id)
            assertEquals("Дима", second.account.name)
            assertNotEquals(login.token, second.token)
            assertEquals(HttpStatusCode.OK, client.getAuthed("/account", login.token).status)
        }
    }

    @Test
    fun wrongCodesUseUpAttempts() {
        server.withApp { client ->
            client.askCode("marina@example.com")
            val code = server.mailer.code("marina@example.com")
            val wrong = if (code == "000000") "111111" else "000000"
            for (left in 4 downTo 1) {
                val r = client.verify("marina@example.com", wrong)
                assertEquals(HttpStatusCode.BadRequest, r.status)
                val body = r.body<ErrorBody>()
                assertEquals("wrong_code", body.error)
                assertTrue(body.message.endsWith(": $left"), body.message)
            }
            // Пятая ошибка — код сгорает; верный после этого тоже не подходит.
            assertEquals("code_expired", client.verify("marina@example.com", wrong).body<ErrorBody>().error)
            assertEquals("code_expired", client.verify("marina@example.com", code).body<ErrorBody>().error)
            // Ерунда вместо кода — тоже попытка, а не падение сервера.
            later(2)
            client.askCode("marina@example.com")
            assertEquals("wrong_code", client.verify("marina@example.com", "12ab").body<ErrorBody>().error)
            assertEquals(HttpStatusCode.OK, client.verify("marina@example.com", server.mailer.code("marina@example.com")).status)
        }
    }

    @Test
    fun codeExpiresInTenMinutes() {
        server.withApp { client ->
            client.askCode("a@example.com")
            server.sql("UPDATE login_codes SET expires_at = now() - interval '1 second'")
            assertEquals("code_expired", client.verify("a@example.com", server.mailer.code("a@example.com")).body<ErrorBody>().error)
            // Без запроса кода — тоже «устарел» (не «неверный»: не подсказываем, был ли код).
            assertEquals("code_expired", client.verify("nobody@example.com", "123456").body<ErrorBody>().error)
        }
    }

    @Test
    fun sendingLimits() {
        server.withApp { client ->
            assertEquals(HttpStatusCode.OK, client.askCode("a@example.com").status)
            // Чаще раза в минуту — нельзя, ответ говорит, сколько ждать.
            val soon = client.askCode("a@example.com")
            assertEquals(HttpStatusCode.TooManyRequests, soon.status)
            val wait = soon.body<ErrorBody>()
            assertEquals("too_many", wait.error)
            assertTrue(wait.retryAfter!! in 1..60, "${wait.retryAfter}")
            assertEquals(wait.retryAfter.toString(), soon.headers[HttpHeaders.RetryAfter])
            assertTrue("секунд" in wait.message, wait.message)
            // Новый код заменяет старый.
            val first = server.mailer.code("a@example.com")
            repeat(4) {
                later(2)
                assertEquals(HttpStatusCode.OK, client.askCode("a@example.com").status)
            }
            assertEquals(5, server.mailer.sent.count { it.first == "a@example.com" })
            // Шестое письмо за час — нельзя, ждать — минуты.
            later(2)
            val hour = client.askCode("a@example.com")
            assertEquals(HttpStatusCode.TooManyRequests, hour.status)
            assertTrue("минут" in hour.body<ErrorBody>().message)
            val last = server.mailer.code("a@example.com")
            if (first != last) assertEquals("wrong_code", client.verify("a@example.com", first).body<ErrorBody>().error)
            assertEquals(HttpStatusCode.OK, client.verify("a@example.com", last).status)
            // Прошёл час — снова можно.
            later(61)
            assertEquals(HttpStatusCode.OK, client.askCode("a@example.com").status)
            // С одного адреса IP — не больше 20 писем в час на разные адреса.
            server.sql("DELETE FROM login_sends")
            repeat(20) { assertEquals(HttpStatusCode.OK, client.askCode("u$it@example.com").status, "письмо $it") }
            assertEquals(HttpStatusCode.TooManyRequests, client.askCode("u20@example.com").status)
        }
    }

    @Test
    fun badEmailAndMailTrouble() {
        server.withApp { client ->
            for (bad in listOf("", "dima", "dima@", "@example.com", "di ma@example.com", "a@b")) {
                assertEquals("invalid_email", client.askCode(bad).body<ErrorBody>().error, "«$bad»")
            }
            // Почта не ответила — 503, код не сохранён, и можно сразу попробовать снова.
            server.mailer.fail = true
            val failed = client.askCode("a@example.com")
            assertEquals(HttpStatusCode.ServiceUnavailable, failed.status)
            assertEquals("mail_failed", failed.body<ErrorBody>().error)
            assertEquals(0, server.query("SELECT count(*) FROM login_codes") { it.getInt(1) }.single())
            server.mailer.fail = false
            assertEquals(HttpStatusCode.OK, client.askCode("a@example.com").status)
            // Без версии приложения — нельзя и здесь.
            val noClient = client.post("/auth/code") {
                contentType(ContentType.Application.Json)
                setBody(CodeRequest("b@example.com"))
            }
            assertEquals("no_client", noClient.body<ErrorBody>().error)
        }
    }

    @Test
    fun mailNotConfigured() {
        TestServer(mailerOverride = NoMailer).use { bare ->
            bare.withApp { client ->
                val r = client.askCode("a@example.com")
                assertEquals(HttpStatusCode.ServiceUnavailable, r.status)
                assertEquals("mail_disabled", r.body<ErrorBody>().error)
            }
        }
    }

    @Test
    fun logoutEndsOnlyThisPhone() {
        server.withApp { client ->
            val fold = client.login(server, "dima@example.com", node = 101)
            val tablet = client.login(server, "dima@example.com", node = 102)
            assertEquals(HttpStatusCode.OK, client.postEmpty("/auth/logout", fold.token).status)
            assertEquals(HttpStatusCode.Unauthorized, client.getAuthed("/account", fold.token).status)
            assertEquals(HttpStatusCode.OK, client.getAuthed("/account", tablet.token).status)
        }
    }

    @Test
    fun renameAndPushToken() {
        server.withApp { client ->
            val login = client.login(server, "marina@example.com", node = 201, client = "ios/0.1.0")
            assertEquals("", login.account.name)
            val renamed = client.patchJson("/account", login.token, RenameRequest("  Марина   Петровна "))
            assertEquals("Марина Петровна", renamed.body<AccountInfo>().name)
            assertEquals("bad_request", client.patchJson("/account", login.token, RenameRequest("   ")).body<ErrorBody>().error)

            assertEquals(HttpStatusCode.OK, client.postJson("/devices", login.token, PushTokenRequest("apns-token-1")).status)
            assertEquals(listOf("apns-token-1" to "ios"), server.query("SELECT push_token, platform FROM devices") { it.getString(1) to it.getString(2) })
            client.postJson("/devices", login.token, PushTokenRequest(null))
            assertNull(server.query("SELECT push_token FROM devices") { it.getString(1) }.single())
        }
    }
}

suspend inline fun <reified T> HttpClient.patchJson(path: String, token: String, body: T): HttpResponse =
    request(path) {
        method = io.ktor.http.HttpMethod.Patch
        auth(token)
        contentType(ContentType.Application.Json)
        setBody(body)
    }
