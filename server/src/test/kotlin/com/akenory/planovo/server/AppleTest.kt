package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.security.KeyPairGenerator
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** «Войти с Apple» (шаг 10.2): подпись ключом Apple, издатель, получатель, срок; привязка к аккаунту по почте. */
class AppleTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    private suspend fun HttpClient.apple(token: String, node: Long = 201, name: String? = null): HttpResponse = post("/auth/apple") {
        header(CLIENT_HEADER, "ios/0.1.0")
        contentType(ContentType.Application.Json)
        setBody(AppleRequest(token, node, name))
    }

    @Test
    fun signInCreatesThenFindsAccount() {
        server.withApp { client ->
            val first = client.apple(server.apple.token("001234.abcd", email = "marina@icloud.com"), name = "Марина").body<LoginResponse>()
            assertEquals(AccountInfo(first.account.id, "marina@icloud.com", "Марина", apple = true), first.account)
            assertEquals(HttpStatusCode.OK, client.getAuthed("/account", first.token).status)
            // Второй вход — тот же человек, даже без почты в токене (Apple отдаёт её не всегда).
            val second = client.apple(server.apple.token("001234.abcd"), node = 202).body<LoginResponse>()
            assertEquals(first.account.id, second.account.id)
            assertEquals("Марина", second.account.name)
            assertEquals(listOf("ios", "ios"), server.query("SELECT platform FROM devices") { it.getString(1) })
        }
    }

    @Test
    fun verifiedEmailLinksToExistingAccount() {
        server.withApp { client ->
            val byMail = client.login(server, "marina@example.com", node = 201, name = "Марина")
            val viaApple = client.apple(server.apple.token("sub-1", email = "Marina@Example.com", verified = "true")).body<LoginResponse>()
            assertEquals(byMail.account.id, viaApple.account.id)
            assertTrue(viaApple.account.apple)
            // Неподтверждённая почта — не повод считать, что это тот же человек.
            val other = client.login(server, "dima@example.com", node = 101)
            val stranger = client.apple(server.apple.token("sub-2", email = "dima@example.com", verified = false)).body<LoginResponse>()
            assertTrue(stranger.account.id != other.account.id)
            assertNull(stranger.account.email)
            assertFalse(server.query("SELECT apple_sub IS NOT NULL FROM users WHERE id = ?", other.account.id) { it.getBoolean(1) }.single())
        }
    }

    @Test
    fun badTokensAreRefused() {
        val stranger = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val apple = server.apple
        val bad = mapOf(
            "чужое приложение" to apple.token("s", aud = "com.example.other"),
            "чужой издатель" to apple.token("s", iss = "https://evil.example.com"),
            "истёк" to apple.token("s", exp = System.currentTimeMillis() / 1000 - 3600),
            "подпись не Apple" to apple.token("s", key = stranger.private),
            "незнакомый ключ" to apple.token("s", kid = "other"),
            "не RS256" to apple.token("s", alg = "HS256"),
            "мусор" to "abc.def.ghi",
            "не JWT" to "token",
        )
        server.withApp { client ->
            for ((what, token) in bad) {
                val r = client.apple(token)
                assertEquals(HttpStatusCode.Unauthorized, r.status, what)
                assertEquals("apple_invalid", r.body<ErrorBody>().error, what)
            }
            assertEquals(0, server.query("SELECT count(*) FROM users") { it.getInt(1) }.single())
            // Подпись проверяется по всему токену: подменить данные внутри нельзя.
            val good = apple.token("victim")
            val (h, p, sig) = good.split('.')
            val forged = Jwt.base64(String(Jwt.unbase64(p)).replace("victim", "attacker").toByteArray())
            assertEquals(HttpStatusCode.Unauthorized, client.apple("$h.$forged.$sig").status)
            assertEquals(HttpStatusCode.OK, client.apple(good).status)
        }
    }

    @Test
    fun appleNotConfigured() {
        TestServer(config = TestServer.testConfig().copy(appleAudiences = emptySet())).use { bare ->
            bare.withApp { client ->
                val r = client.apple(bare.apple.token("s"))
                assertEquals(HttpStatusCode.ServiceUnavailable, r.status)
                assertEquals("apple_disabled", r.body<ErrorBody>().error)
            }
        }
    }

    @Test
    fun jwksParsing() {
        val key = server.apple.pair.public as java.security.interfaces.RSAPublicKey
        val jwks = """{"keys":[
            {"kty":"RSA","kid":"k1","use":"sig","alg":"RS256","n":"${Jwt.base64(key.modulus.toByteArray())}","e":"${Jwt.base64(key.publicExponent.toByteArray())}"},
            {"kty":"EC","kid":"k2","crv":"P-256","x":"a","y":"b"}
        ]}"""
        val parsed = HttpAppleKeys.parseJwks(jwks)
        assertEquals(setOf("k1"), parsed.keys)
        assertEquals(key.modulus, parsed.getValue("k1").modulus)
        assertEquals(key.publicExponent, parsed.getValue("k1").publicExponent)
    }
}
