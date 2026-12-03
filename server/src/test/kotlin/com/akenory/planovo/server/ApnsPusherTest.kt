package com.akenory.planovo.server

import com.akenory.planovo.core.wire.Wire
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Пуши на iPhone через APNs (шаг 12.4) против подставного Apple на этом же компьютере: вход — JWT ES256 (подпись
 * проверяется открытым ключом), сам пуш — фоновый, только номер изменения; «песочница» для сборок из Xcode.
 */
class ApnsPusherTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.genKeyPair()
    private lateinit var apple: HttpServer

    /** Что пришло: адрес («prod»/«sandbox»), токен, заголовки, тело. */
    private data class Got(val host: String, val token: String, val headers: Map<String, String>, val body: JsonObject)

    private val got = CopyOnWriteArrayList<Got>()

    /** Ответы по токену и адресу: (код, причина). Нет — 200. */
    private val replies = ConcurrentHashMap<String, Pair<Int, String>>()
    private val problems = CopyOnWriteArrayList<String>()
    private var clock = Instant.parse("2026-10-15T10:00:00Z")

    private val port get() = apple.address.port

    @BeforeTest
    fun start() {
        apple = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        for (host in listOf("prod", "sandbox")) {
            apple.createContext("/$host/3/device/") { ex -> try { device(host, ex) } finally { ex.close() } }
        }
        apple.start()
    }

    @AfterTest
    fun stop() {
        runCatching { apple.stop(0) }
    }

    private fun device(host: String, ex: HttpExchange) {
        val token = ex.requestURI.path.substringAfterLast('/')
        val headers = ex.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.first() }
        val body = Wire.json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
        checkJwt(headers["authorization"].orEmpty().removePrefix("bearer "))
        got += Got(host, token, headers, body)
        val (status, reason) = replies["$host/$token"] ?: (200 to "")
        val text = if (reason.isEmpty()) "" else """{"reason":"$reason"}"""
        ex.sendResponseHeaders(status, if (text.isEmpty()) -1 else text.toByteArray().size.toLong())
        if (text.isNotEmpty()) ex.responseBody.use { it.write(text.toByteArray()) }
    }

    /** JWT: ES256, номер ключа и команды, подпись — открытым ключом (R‖S). */
    private fun checkJwt(jwt: String) {
        val parts = jwt.split('.')
        if (parts.size != 3) return run { problems += "JWT из ${parts.size} частей" }
        val header = Jwt.json(parts[0])
        val claims = Jwt.json(parts[1])
        if (header["alg"]?.jsonPrimitive?.content != "ES256") problems += "alg"
        if (header["kid"]?.jsonPrimitive?.content != "KEY123") problems += "kid"
        if (claims["iss"]?.jsonPrimitive?.content != "TEAM456") problems += "iss"
        if (claims["iat"]?.jsonPrimitive?.long == null) problems += "iat"
        val ok = Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initVerify(keys.public)
            update("${parts[0]}.${parts[1]}".toByteArray())
            verify(Jwt.unbase64(parts[2]))
        }
        if (!ok) problems += "подпись JWT"
    }

    /** Ключ, как его отдаёт Apple Developer: файл .p8 — PKCS#8 в PEM. */
    private fun p8(): String =
        "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keys.private.encoded) +
            "\n-----END PRIVATE KEY-----\n"

    private fun pusher() = ApnsPusher(
        ApnsKey.parse(p8(), "KEY123", "TEAM456"),
        topic = "com.akenory.planovo",
        production = "http://127.0.0.1:$port/prod",
        sandbox = "http://127.0.0.1:$port/sandbox",
        now = { clock },
    )

    private val data = mapOf("type" to "sync", "head" to "42")

    @Test
    fun backgroundPushWithHeadOnly() = runBlocking {
        assertEquals(PushResult.SENT, pusher().send("abc123", data))
        val g = got.single()
        assertEquals("prod", g.host, "сначала боевой APNs")
        assertEquals("abc123", g.token)
        assertEquals("com.akenory.planovo", g.headers["apns-topic"])
        assertEquals("background", g.headers["apns-push-type"])
        assertEquals("5", g.headers["apns-priority"], "фоновый пуш — приоритет 5")
        assertEquals("sync", g.headers["apns-collapse-id"])
        assertEquals(1, g.body.getValue("aps").jsonObject.getValue("content-available").jsonPrimitive.int)
        assertEquals("42", g.body.getValue("head").jsonPrimitive.content)
        assertEquals("sync", g.body.getValue("type").jsonPrimitive.content)
        assertEquals(setOf("aps", "type", "head"), g.body.keys, "ни сумм, ни текста")
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun xcodeBuildTokenGoesToSandbox() = runBlocking {
        replies["prod/dev-token"] = 400 to "BadDeviceToken"
        assertEquals(PushResult.SENT, pusher().send("dev-token", data))
        assertEquals(listOf("prod", "sandbox"), got.map { it.host })
        // Токен, который не знают ни там, ни там, — забыть.
        replies["prod/junk"] = 400 to "BadDeviceToken"
        replies["sandbox/junk"] = 400 to "BadDeviceToken"
        assertEquals(PushResult.GONE, pusher().send("junk", data))
    }

    @Test
    fun deadTokensAreForgottenOthersRetriedLater() = runBlocking {
        replies["prod/gone"] = 410 to "Unregistered"
        assertEquals(PushResult.GONE, pusher().send("gone", data))
        replies["prod/other-app"] = 400 to "DeviceTokenNotForTopic"
        assertEquals(PushResult.GONE, pusher().send("other-app", data))
        replies["prod/busy"] = 503 to "ServiceUnavailable"
        assertEquals(PushResult.FAILED, pusher().send("busy", data), "Apple не ответил — следующий пуш попробует снова")
        replies["prod/many"] = 429 to "TooManyRequests"
        assertEquals(PushResult.FAILED, pusher().send("many", data))
    }

    @Test
    fun providerTokenReusedAndRenewed() = runBlocking {
        val pusher = pusher()
        val first = pusher.providerToken()
        clock = clock.plusSeconds(30 * 60)
        assertEquals(first, pusher.providerToken(), "полчаса — тот же JWT (Apple не любит частых обновлений)")
        clock = clock.plusSeconds(15 * 60)
        val second = pusher.providerToken()
        assertTrue(first != second, "через 45 минут — новый")
        // Apple отозвал ключ входа раньше срока — новый JWT и ещё раз.
        var rejected = false
        apple.removeContext("/prod/3/device/")
        apple.createContext("/prod/3/device/") { ex ->
            try {
                if (!rejected) {
                    rejected = true
                    ex.requestBody.readBytes()
                    val text = """{"reason":"ExpiredProviderToken"}"""
                    ex.sendResponseHeaders(403, text.length.toLong())
                    ex.responseBody.use { it.write(text.toByteArray()) }
                } else {
                    device("prod", ex)
                }
            } finally {
                ex.close()
            }
        }
        assertEquals(PushResult.SENT, pusher.send("abc", data))
        assertTrue(got.single().headers["authorization"] != "bearer $second", "после отказа — новый JWT")
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun configWithoutKeyMeansNoPushes() {
        val config = Config(dbUrl = "jdbc:postgresql://x", dbUser = "x", dbPassword = "x")
        assertTrue(config.apnsPusher() === NoPusher)
        val file = kotlin.io.path.createTempFile("apns", ".p8").toFile()
        try {
            file.writeText("не ключ")
            val withKey = config.copy(apnsKey = file.path, apnsKeyId = "KEY123", apnsTeamId = "TEAM456")
            assertTrue(withKey.apnsPusher() === NoPusher, "негодный ключ — без пушей, сервер работает")
            file.writeText(p8())
            assertTrue(withKey.apnsPusher() is ApnsPusher)
            assertTrue(withKey.copy(apnsTeamId = null).apnsPusher() === NoPusher, "без номера команды — без пушей")
        } finally {
            file.delete()
        }
    }
}
