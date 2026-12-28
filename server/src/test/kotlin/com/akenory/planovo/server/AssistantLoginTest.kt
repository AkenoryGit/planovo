package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Подключение помощника (OAuth 2.1): кому открывается бюджет, а кому нет, и как доступ заканчивается. */
class AssistantLoginTest {
    private val server = TestServer(clock = ASSISTANT_CLOCK)
    private val family = server.family(people = 2)
    private val email = server.email(family.users[0])

    @AfterTest
    fun close() = server.close()

    @Test
    fun strangerIsToldWhereToSignIn() = server.withApp {
        val http = browser()
        val answer = TestAssistant(http, "чужой ключ").rpc("tools/list")
        assertEquals(HttpStatusCode.Unauthorized, answer.status)
        val where = answer.headers[HttpHeaders.WWWAuthenticate]!!
        assertTrue("https://planovo-app.ru/.well-known/oauth-protected-resource/mcp" in where, where)

        val resource = http.get("/.well-known/oauth-protected-resource/mcp").json()
        assertEquals("https://planovo-app.ru/mcp", resource.str("resource"))
        val about = http.get("/.well-known/oauth-authorization-server").json()
        assertEquals("https://planovo-app.ru", about.str("issuer"))
        assertEquals("https://planovo-app.ru/mcp/token", about.str("token_endpoint"))
        assertEquals(listOf("S256"), about.texts("code_challenge_methods_supported"))
        assertTrue("offline_access" in about.texts("scopes_supported"), "без этого ChatGPT не продлевает вход")
        assertEquals(HttpStatusCode.MethodNotAllowed, http.get("/mcp").status)
    }

    @Test
    fun emailCodeOpensTheBudget() = server.withApp {
        val http = browser()
        val program = TestProgram(http)
        val registered = program.register()
        assertEquals(HttpStatusCode.Created, registered.status)
        assertFalse("client_secret" in registered.json(), "публичной программе секрет не нужен")

        val page = program.page()
        val html = page.bodyAsText()
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue("Подключить «ChatGPT»" in html && "chatgpt.com" in html, html)
        assertTrue("frame-ancestors 'none'" in page.headers["Content-Security-Policy"]!!)

        val sent = program.submit(" ${email.uppercase()} ")
        assertTrue("Введите код" in sent.bodyAsText())
        assertEquals(1, server.mailer.sent.size)
        val wrong = program.submit(email, if (server.mailer.code(email) == "000000") "111111" else "000000")
        assertEquals(HttpStatusCode.OK, wrong.status)
        assertTrue("role=\"alert\"" in wrong.bodyAsText(), "сказали, что код неверный")

        val back = program.submit(email, server.mailer.code(email), zone = "Asia/Yekaterinburg")
        assertEquals(HttpStatusCode.Found, back.status)
        assertTrue(back.headers[HttpHeaders.Location]!!.startsWith("https://chatgpt.com/connector/oauth/test?code="))
        assertTrue("state=s-1" in back.headers[HttpHeaders.Location]!!)

        val keys = program.exchange(back.returnedCode())
        assertEquals(HttpStatusCode.OK, keys.status)
        assertEquals("no-store", keys.headers[HttpHeaders.CacheControl])
        val access = keys.json().str("access_token")
        val hello = TestAssistant(http, access).rpc("initialize").json().obj("result")
        assertEquals("planovo", hello.obj("serverInfo").str("name"))
        assertTrue("план сам не становится тратой" in hello.str("instructions"))
        // В базе — только отпечатки.
        assertEquals(0, server.query("SELECT 1 FROM assistant_connections WHERE position(?::bytea in access_hash) > 0", access.toByteArray()) { 1 }.size)
    }

    @Test
    fun codeWorksOnceAndOnlyForItsProgram() = server.withApp {
        val http = browser()
        val program = TestProgram(http).also { it.register() }
        suspend fun code(): String {
            program.submit(email)
            val code = program.submit(email, server.mailer.code(email)).returnedCode()
            server.sql("DELETE FROM login_sends")
            return code
        }
        val stolen = code()
        assertEquals("invalid_grant", program.exchange(stolen, verifier = "z".repeat(50)).json().str("error"))
        assertEquals("invalid_grant", program.exchange(stolen).json().str("error"), "неверная попытка сожгла код")

        val other = TestProgram(http).also { it.register("Другая") }
        val mine = code()
        assertEquals("invalid_grant", other.exchange(mine, program.verifier).json().str("error"))
        assertEquals(HttpStatusCode.OK, program.exchange(mine).status)
        assertEquals("invalid_grant", program.exchange(mine).json().str("error"))
    }

    @Test
    fun foreignReturnAddressIsRefused() = server.withApp {
        val http = browser()
        for (address in listOf("https://evil.example/cb", "http://chatgpt.com/cb", "https://chatgpt.com.evil.example/cb", "https://user@chatgpt.com/cb", "https://chatgpt.com:8443/cb", "javascript:alert(1)")) {
            assertEquals("invalid_redirect_uri", TestProgram(http, address).register().json().str("error"), address)
        }
        val program = TestProgram(http).also { it.register() }
        val changed = http.get("/mcp/authorize?response_type=code&client_id=${program.id}&redirect_uri=https%3A%2F%2Fclaude.ai%2Fcb&code_challenge=${program.challenge}&code_challenge_method=S256")
        assertEquals(HttpStatusCode.OK, changed.status, "остаёмся на своей странице, а не уходим на чужой адрес")
        assertTrue("Не получилось подключить" in changed.bodyAsText())
        assertEquals(HttpStatusCode.Created, TestProgram(http, "http://127.0.0.1:5555/callback").register().status, "программа на своём компьютере")
    }

    @Test
    fun secondPressKeepsThePlaceForTheCode() = server.withApp {
        val program = TestProgram(browser()).also { it.register() }
        program.submit(email)
        val again = program.submit(email).bodyAsText()
        assertTrue("Введите код" in again && "Письмо уже отправлено" in again, again)
        assertEquals(1, server.mailer.sent.size)
        val code = server.mailer.code(email)
        assertEquals(HttpStatusCode.Found, program.submit(email, " ${code.take(3)} ${code.drop(3)}").status, "код с пробелами — тот же код")
        // Код уже использован, а новое письмо ещё рано: вводить нечего — остаёмся на почте.
        val used = program.submit(email).bodyAsText()
        assertTrue("Получить код" in used && "Слишком часто" in used, used)
    }

    @Test
    fun namesAndErrorsAreTextNotMarkup() = server.withApp {
        val http = browser()
        val program = TestProgram(http).also { it.register("<script>alert(1)</script>\"'&") }
        val pages = listOf(program.page().bodyAsText(), program.submit("\"><img src=x onerror=alert(1)>@test.ru").bodyAsText())
        for (html in pages) {
            assertFalse("<script>alert" in html || "<img" in html, html)
            assertTrue("&lt;script&gt;alert(1)&lt;/script&gt;" in html, html)
        }
    }

    @Test
    fun onlyTheFamilyGetsIn() = server.withApp { client ->
        val http = browser()
        val program = TestProgram(http).also { it.register() }
        program.submit("stranger@test.ru")
        val nobody = program.submit("stranger@test.ru", server.mailer.code("stranger@test.ru"))
        assertEquals(HttpStatusCode.OK, nobody.status)
        assertTrue("ещё не входили" in nobody.bodyAsText())
        assertEquals(0, server.query("SELECT 1 FROM users WHERE email = 'stranger@test.ru'") { 1 }.size, "помощник людей не заводит")

        client.login(server, "single@test.ru", node = 77)
        program.submit("single@test.ru")
        assertTrue("не в семье" in program.submit("single@test.ru", server.mailer.code("single@test.ru")).bodyAsText())
        assertEquals(0, server.query("SELECT 1 FROM assistant_connections") { 1 }.size)
    }

    @Test
    fun loginIsExtendedAndStolenKeyClosesTheConnection() = server.withApp {
        val http = browser()
        val program = TestProgram(http, secretBy = "client_secret_post").also { it.register() }
        program.submit(email)
        val first = program.exchange(program.submit(email, server.mailer.code(email)).returnedCode()).json()
        assertEquals(HttpStatusCode.OK, TestAssistant(http, first.str("access_token")).rpc("ping").status)

        val second = program.refresh(first.str("refresh_token")).json()
        assertNotEquals(first.str("access_token"), second.str("access_token"))
        assertEquals(HttpStatusCode.Unauthorized, TestAssistant(http, first.str("access_token")).rpc("ping").status, "прежний ключ больше не действует")
        // Ответ потерялся, и программа повторила обмен сразу же.
        val third = program.refresh(first.str("refresh_token")).json()
        assertEquals(HttpStatusCode.OK, TestAssistant(http, third.str("access_token")).rpc("ping").status)

        // Тот же старый ключ через день — уже чужая копия: подключение закрываем.
        server.sql("UPDATE assistant_spent_refresh SET spent_at = spent_at - interval '1 day'")
        assertEquals("invalid_grant", program.refresh(first.str("refresh_token")).json().str("error"))
        assertEquals(HttpStatusCode.Unauthorized, TestAssistant(http, third.str("access_token")).rpc("ping").status)
        assertEquals("invalid_grant", program.refresh(third.str("refresh_token")).json().str("error"))
    }

    @Test
    fun wrongSecretAndExpiredKey() = server.withApp {
        val http = browser()
        val program = TestProgram(http, secretBy = "client_secret_post").also { it.register() }
        program.submit(email)
        val keys = program.exchange(program.submit(email, server.mailer.code(email)).returnedCode()).json()
        val secret = program.secret
        program.secret = "не тот"
        assertEquals(HttpStatusCode.Unauthorized, program.refresh(keys.str("refresh_token")).status)
        program.secret = secret
        server.sql("UPDATE assistant_connections SET access_until = now() - interval '1 second'")
        assertEquals(HttpStatusCode.Unauthorized, TestAssistant(http, keys.str("access_token")).rpc("ping").status)
        assertEquals(HttpStatusCode.OK, program.refresh(keys.str("refresh_token")).status)
    }

    @Test
    fun disconnectClosesAccess() = server.withApp {
        val http = browser()
        val program = TestProgram(http).also { it.register() }
        program.submit(email)
        val key = program.exchange(program.submit(email, server.mailer.code(email)).returnedCode()).json().str("access_token")
        val revoked = http.submitForm("/mcp/revoke", parameters { append("client_id", program.id); append("token", key) })
        assertEquals(HttpStatusCode.OK, revoked.status)
        assertEquals(HttpStatusCode.Unauthorized, TestAssistant(http, key).rpc("ping").status)
    }

    @Test
    fun leavingTheFamilyHidesTheBudget() = server.withApp { client ->
        val phone = MemoryPhone(1, monthWithoutMarks()) { ASSISTANT_CLOCK.millis() }.apply { startFamily() }
        phone.sync(client, family.tokens[0])
        val marina = connect(server, server.email(family.users[1]))
        assertEquals("2026-12-28", marina.ask("get_overview").str("today"))
        assertEquals(HttpStatusCode.OK, client.deleteAuthed("/families/${family.id}/members/${family.users[1]}", family.tokens[1]).status)
        assertTrue("не в семье" in marina.refusal("get_overview"))
    }

    @Test
    fun deletedAccountClosesConnections() = server.withApp { client ->
        val dima = connect(server, email)
        assertEquals(HttpStatusCode.OK, client.deleteAuthed("/account", family.tokens[0]).status)
        assertEquals(HttpStatusCode.Unauthorized, dima.rpc("ping").status)
        assertEquals(0, server.query("SELECT 1 FROM assistant_connections") { 1 }.size)
    }

    @Test
    fun oldConnectionsAreCleaned() = server.withApp {
        val dima = connect(server, email)
        server.sql("UPDATE assistant_connections SET used_at = now() - interval '91 days'")
        server.sql("UPDATE assistant_clients SET created_at = now() - interval '91 days'")
        server.db.tx { server.services.assistant.purge(it) }
        assertEquals(HttpStatusCode.Unauthorized, dima.rpc("ping").status)
        assertEquals(0, server.query("SELECT 1 FROM assistant_clients") { 1 }.size)
    }

    @Test
    fun protocolBasics() = server.withApp {
        val dima = connect(server, email)
        assertEquals("2025-11-25", dima.rpc("initialize").json().obj("result").str("protocolVersion"))
        assertEquals(JsonPrimitive(-32601), dima.rpc("resources/list").json().obj("error")["code"])
        val tools = dima.rpc("tools/list").json().obj("result").list("tools")
        assertEquals(20, tools.size)
        for (tool in tools) {
            assertTrue(tool.str("description").isNotBlank() && tool.str("title").isNotBlank(), "$tool")
            assertEquals("object", tool.obj("inputSchema").str("type"))
        }
        val hints = tools.associate { it.str("name") to it.obj("annotations") }
        assertEquals("true", hints.getValue("get_overview").str("readOnlyHint"))
        assertEquals("true", hints.getValue("review_statement").str("readOnlyHint"), "разбор бюджет не меняет")
        assertEquals("false", hints.getValue("save_statement").str("readOnlyHint"))
        assertEquals("true", hints.getValue("delete_regular").str("destructiveHint"))
        assertTrue(JsonNull !in dima.rpc("ping").json().values)
    }
}
