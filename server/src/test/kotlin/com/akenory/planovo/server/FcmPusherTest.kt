package com.akenory.planovo.server

import com.akenory.planovo.core.wire.Wire
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Пуши через FCM HTTP v1 (шаг 11.2) против подставного Google на этом же компьютере: токен доступа по JWT,
 * подписанному ключом сервисного аккаунта (подпись проверяется открытым ключом), и сам пуш — только данные.
 */
class FcmPusherTest {
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
    private lateinit var google: HttpServer
    private val tokensIssued = AtomicInteger()
    private val messages = CopyOnWriteArrayList<JsonObject>()
    private val problems = CopyOnWriteArrayList<String>()

    @Volatile
    private var rejectNextSend = false
    private var clock = Instant.parse("2026-10-12T10:00:00Z")

    private val port get() = google.address.port
    private val tokenUri get() = "http://127.0.0.1:$port/token"

    @BeforeTest
    fun start() {
        google = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        google.createContext("/token") { ex -> try { token(ex) } finally { ex.close() } }
        google.createContext("/v1/projects/planovo-test/messages:send") { ex -> try { send(ex) } finally { ex.close() } }
        google.start()
    }

    @AfterTest
    fun stop() {
        runCatching { google.stop(0) }
    }

    /** Ключ, как его отдаёт консоль Firebase: JSON, закрытый ключ PKCS#8 в PEM с переводами строк. */
    private fun accountJson(): String {
        val pem = "-----BEGIN PRIVATE KEY-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keys.private.encoded) +
            "\n-----END PRIVATE KEY-----\n"
        return buildJsonObject {
            put("type", "service_account")
            put("project_id", "planovo-test")
            put("private_key_id", "key-1")
            put("private_key", pem)
            put("client_email", "push@planovo-test.iam.gserviceaccount.com")
            put("client_id", "1234567890")
            put("auth_uri", "https://accounts.google.com/o/oauth2/auth")
            put("token_uri", tokenUri)
        }.toString()
    }

    private fun pusher() = FcmPusher(ServiceAccount.parse(accountJson()), fcmUrl = "http://127.0.0.1:$port", now = { clock })

    private fun HttpExchange.reply(status: Int, body: String) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private fun token(ex: HttpExchange) {
        val form = String(ex.requestBody.readAllBytes()).split('&').associate {
            val (k, v) = it.split('=', limit = 2)
            k to URLDecoder.decode(v, Charsets.UTF_8)
        }
        val ok = runCatching {
            check(ex.requestHeaders.getFirst("Content-Type") == "application/x-www-form-urlencoded")
            check(form["grant_type"] == "urn:ietf:params:oauth:grant-type:jwt-bearer")
            val (header, claims, signature) = form.getValue("assertion").split('.')
            val verified = Signature.getInstance("SHA256withRSA").run {
                initVerify(keys.public)
                update("$header.$claims".toByteArray())
                verify(Jwt.unbase64(signature))
            }
            check(verified) { "подпись JWT не сходится" }
            val h = Jwt.json(header)
            check(h["alg"]?.jsonPrimitive?.contentOrNull == "RS256")
            check(h["kid"]?.jsonPrimitive?.contentOrNull == "key-1")
            val c = Jwt.json(claims)
            check(c["iss"]?.jsonPrimitive?.contentOrNull == "push@planovo-test.iam.gserviceaccount.com")
            check(c["scope"]?.jsonPrimitive?.contentOrNull == FcmPusher.SCOPE)
            check(c["aud"]?.jsonPrimitive?.contentOrNull == tokenUri)
            check(c["iat"]!!.jsonPrimitive.long == clock.epochSecond)
            check(c["exp"]!!.jsonPrimitive.long - c["iat"]!!.jsonPrimitive.long == 3600L)
        }
        ok.exceptionOrNull()?.let {
            problems += "token: ${it.message}"
            ex.reply(400, """{"error":"invalid_grant"}""")
            return
        }
        val n = tokensIssued.incrementAndGet()
        ex.reply(200, """{"access_token":"at-$n","expires_in":3599,"token_type":"Bearer"}""")
    }

    private fun send(ex: HttpExchange) {
        if (ex.requestHeaders.getFirst("Authorization") != "Bearer at-${tokensIssued.get()}" || rejectNextSend) {
            rejectNextSend = false
            ex.reply(401, """{"error":{"code":401,"message":"Request had invalid authentication credentials.","status":"UNAUTHENTICATED"}}""")
            return
        }
        val message = Wire.json.parseToJsonElement(String(ex.requestBody.readAllBytes())).jsonObject["message"]!!.jsonObject
        messages += message
        when (message["token"]?.jsonPrimitive?.contentOrNull) {
            "gone" -> ex.reply(
                404,
                """{"error":{"code":404,"message":"Requested entity was not found.","status":"NOT_FOUND",""" +
                    """"details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]}}""",
            )
            "bad" -> ex.reply(
                400,
                """{"error":{"code":400,"message":"The registration token is not a valid FCM registration token","status":"INVALID_ARGUMENT"}}""",
            )
            "busy" -> ex.reply(503, """{"error":{"code":503,"message":"The service is currently unavailable.","status":"UNAVAILABLE"}}""")
            else -> ex.reply(200, """{"name":"projects/planovo-test/messages/0:1"}""")
        }
    }

    @Test
    fun sendsQuietDataMessage() = runBlocking {
        val pusher = pusher()
        assertEquals(PushResult.SENT, pusher.send("phone-token", mapOf("type" to "sync", "head" to "42")))
        assertEquals(PushResult.SENT, pusher.send("phone-token-2", mapOf("type" to "sync", "head" to "43")))
        assertEquals(emptyList(), problems)
        assertEquals(1, tokensIssued.get(), "токен доступа берётся один раз и живёт час")
        val m = messages.first()
        assertEquals("phone-token", m["token"]?.jsonPrimitive?.contentOrNull)
        assertEquals(buildJsonObject { put("type", "sync"); put("head", "42") }, m["data"])
        assertNull(m["notification"], "только данные: уведомление показывает само приложение")
        val android = m["android"]!!.jsonObject
        assertEquals("sync", android["collapse_key"]?.jsonPrimitive?.contentOrNull)
        assertEquals("86400s", android["ttl"]?.jsonPrimitive?.contentOrNull)
        assertFalse("priority" in android, "приоритет обычный — по умолчанию для данных")
    }

    @Test
    fun accessTokenRenewedBeforeItExpires() = runBlocking {
        val pusher = pusher()
        pusher.send("t", mapOf("head" to "1"))
        clock = clock.plusSeconds(3000)
        pusher.send("t", mapOf("head" to "2"))
        assertEquals(1, tokensIssued.get(), "ещё действует")
        clock = clock.plusSeconds(400)
        pusher.send("t", mapOf("head" to "3"))
        assertEquals(2, tokensIssued.get(), "меньше 5 минут до конца — новый")
        assertEquals(emptyList(), problems)
    }

    @Test
    fun revokedAccessTokenIsReplacedOnce() = runBlocking {
        val pusher = pusher()
        pusher.send("t", mapOf("head" to "1"))
        rejectNextSend = true
        assertEquals(PushResult.SENT, pusher.send("t", mapOf("head" to "2")))
        assertEquals(2, tokensIssued.get())
    }

    @Test
    fun deadTokensAndFailures() = runBlocking {
        val pusher = pusher()
        assertEquals(PushResult.GONE, pusher.send("gone", mapOf("head" to "1")), "приложение удалили")
        assertEquals(PushResult.GONE, pusher.send("bad", mapOf("head" to "1")), "токен не FCM")
        assertEquals(PushResult.FAILED, pusher.send("busy", mapOf("head" to "1")), "у Google сбой — токен не трогаем")
        google.stop(0)
        assertEquals(PushResult.FAILED, pusher.send("t", mapOf("head" to "1")), "Google недоступен")
    }

    @Test
    fun wrongKeyIsReportedNotThrown() {
        val config = TestServer.testConfig().copy(fcmCredentials = "/no/such/key.json")
        assertTrue(config.pusher() === NoPusher)
        val file = kotlin.io.path.createTempFile(suffix = ".json").toFile()
        try {
            file.writeText("""{"project_id":"p"}""")
            assertTrue(config.copy(fcmCredentials = file.path).pusher() === NoPusher)
            file.writeText(accountJson())
            assertTrue(config.copy(fcmCredentials = file.path).pusher() is FcmPusher)
        } finally {
            file.delete()
        }
    }
}
