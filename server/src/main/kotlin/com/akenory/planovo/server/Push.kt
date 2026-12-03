package com.akenory.planovo.server

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

// Тихие пуши «в журнале семьи есть новое» (шаг 11.2 ТЗ «Planovo для двоих»): телефон с закрытым Planovo
// на мгновение просыпается, забирает изменения, обновляет виджеты и проверяет «Угрозу». Сумм и содержимого
// изменений в пуше нет — только номер последнего изменения семьи.

/** Чем закончилась отправка пуша. */
enum class PushResult {
    SENT,

    /** Токен больше не действует (приложение удалили, токен сменился) — забыть его. */
    GONE,

    /** Не вышло сейчас (нет связи с Google, предел) — следующее изменение семьи пришлёт новый пуш. */
    FAILED,
}

/** Отправка тихого пуша на телефон по его токену (Android — FCM, iPhone — APNs). */
interface Pusher {
    val enabled: Boolean get() = true

    suspend fun send(token: String, data: Map<String, String>): PushResult
}

/** Пуши не настроены (нет ключа Firebase или APNs): телефоны узнают о новом при открытии и по WebSocket. */
object NoPusher : Pusher {
    override val enabled = false

    override suspend fun send(token: String, data: Map<String, String>) = PushResult.FAILED
}

/** Пуши из настроек: есть ключ Firebase — через FCM, нет или он негодный — без пушей (сервер всё равно работает). */
fun Config.pusher(): Pusher {
    val path = fcmCredentials ?: return NoPusher
    return try {
        FcmPusher(ServiceAccount.parse(File(path).readText()))
    } catch (e: Exception) {
        LoggerFactory.getLogger("planovo.push").error("Ключ Firebase ($path) не прочитан — пушей не будет: ${e.message}")
        NoPusher
    }
}

/**
 * Пуши на iPhone из настроек (шаг 12.4): есть ключ APNs (файл .p8 из Apple Developer, его номер и номер
 * команды) — напрямую в APNs; нет или ключ негодный — без пушей на iPhone.
 */
fun Config.apnsPusher(): Pusher {
    val path = apnsKey ?: return NoPusher
    val keyId = apnsKeyId ?: return NoPusher
    val teamId = apnsTeamId ?: return NoPusher
    return try {
        ApnsPusher(ApnsKey.parse(File(path).readText(), keyId, teamId), apnsTopic)
    } catch (e: Exception) {
        LoggerFactory.getLogger("planovo.push").error("Ключ APNs ($path) не прочитан — пушей на iPhone не будет: ${e.message}")
        NoPusher
    }
}

/**
 * Сервисный аккаунт Google (JSON-ключ из консоли Firebase): проект, адрес аккаунта и закрытый ключ RSA,
 * которым подписывается запрос токена доступа.
 */
class ServiceAccount(
    val projectId: String,
    val clientEmail: String,
    val privateKey: PrivateKey,
    val keyId: String?,
    val tokenUri: String,
) {
    companion object {
        fun parse(json: String): ServiceAccount {
            val o = com.akenory.planovo.core.wire.Wire.json.parseToJsonElement(json).jsonObject
            fun field(name: String) = o[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("в ключе нет поля $name")
            val pem = field("private_key")
            val der = Base64.getMimeDecoder().decode(
                pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").trim(),
            )
            return ServiceAccount(
                projectId = field("project_id"),
                clientEmail = field("client_email"),
                privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der)),
                keyId = o["private_key_id"]?.jsonPrimitive?.contentOrNull,
                tokenUri = o["token_uri"]?.jsonPrimitive?.contentOrNull ?: "https://oauth2.googleapis.com/token",
            )
        }
    }
}

/**
 * Пуши через Firebase Cloud Messaging, HTTP v1 API — без библиотек Google: токен доступа OAuth 2.0
 * получаем сами (JWT RS256, подписанный ключом сервисного аккаунта, → [ServiceAccount.tokenUri]),
 * держим до истечения, пуш — `POST /v1/projects/{проект}/messages:send`.
 *
 * Сообщение — только данные (`data`), без уведомления: приложение решает само, что показать. Приоритет
 * обычный (по умолчанию для данных): телефон в глубоком сне получит его в ближайшее «окно», а открытое
 * приложение догоняет сразу. `collapse_key` — из нескольких ждущих доставки пушей придёт последний.
 */
class FcmPusher(
    private val account: ServiceAccount,
    private val fcmUrl: String = "https://fcm.googleapis.com",
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
    private val now: () -> Instant = Instant::now,
) : Pusher {
    private val log = LoggerFactory.getLogger("planovo.push")
    private val lock = Mutex()

    @Volatile
    private var access: Pair<String, Instant>? = null

    override suspend fun send(token: String, data: Map<String, String>): PushResult {
        val body = buildJsonObject {
            putJsonObject("message") {
                put("token", token)
                putJsonObject("data") { data.forEach { (k, v) -> put(k, v) } }
                putJsonObject("android") {
                    put("collapse_key", "sync")
                    put("ttl", "86400s")
                }
            }
        }.toString()
        for (attempt in 0..1) {
            val bearer = try {
                accessToken(refresh = attempt > 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Токен доступа Google не получен: ${e.message}")
                return PushResult.FAILED
            }
            val request = HttpRequest.newBuilder(URI.create("${fcmUrl.trimEnd('/')}/v1/projects/${account.projectId}/messages:send"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer $bearer")
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            val response = try {
                withContext(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofString()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("FCM недоступен: ${e.message}")
                return PushResult.FAILED
            }
            val status = response.statusCode()
            val text = response.body().orEmpty()
            when {
                status in 200..299 -> return PushResult.SENT
                // Токен доступа отозван или истёк раньше срока — взять новый и попробовать ещё раз.
                status == 401 && attempt == 0 -> continue
                // Токен телефона не действует. Только по коду ошибки FCM: «404» бывает и от неверного адреса —
                // тогда забыли бы все токены.
                "UNREGISTERED" in text || "SENDER_ID_MISMATCH" in text -> return PushResult.GONE
                status == 400 && "registration token" in text -> return PushResult.GONE
                else -> {
                    // В ответе Google — код и текст ошибки, токена телефона там нет.
                    log.warn("FCM ответил $status: ${text.take(300)}")
                    return PushResult.FAILED
                }
            }
        }
        return PushResult.FAILED
    }

    /** Токен доступа OAuth 2.0 (живёт час); берём новый за 5 минут до истечения или по [refresh]. */
    private suspend fun accessToken(refresh: Boolean): String = lock.withLock {
        val cached = access
        if (!refresh && cached != null && now().isBefore(cached.second.minusSeconds(300))) return@withLock cached.first
        val form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", Charsets.UTF_8) +
            "&assertion=" + assertion()
        val request = HttpRequest.newBuilder(URI.create(account.tokenUri))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build()
        val response = withContext(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofString()) }
        check(response.statusCode() in 200..299) { "Google ответил ${response.statusCode()}: ${response.body().take(300)}" }
        val o = com.akenory.planovo.core.wire.Wire.json.parseToJsonElement(response.body()).jsonObject
        val token = o["access_token"]?.jsonPrimitive?.contentOrNull ?: error("в ответе нет access_token")
        val seconds = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
        access = token to now().plusSeconds(seconds)
        token
    }

    /** Подписанный ключом сервисного аккаунта JWT: «дайте токен на отправку пушей». */
    internal fun assertion(): String {
        val iat = now().epochSecond
        val header = buildJsonObject {
            put("alg", "RS256")
            put("typ", "JWT")
            account.keyId?.let { put("kid", it) }
        }
        val claims = buildJsonObject {
            put("iss", account.clientEmail)
            put("scope", SCOPE)
            put("aud", account.tokenUri)
            put("iat", iat)
            put("exp", iat + 3600)
        }
        val unsigned = Jwt.base64(header.toString().toByteArray()) + "." + Jwt.base64(claims.toString().toByteArray())
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(account.privateKey)
            update(unsigned.toByteArray())
            sign()
        }
        return unsigned + "." + Jwt.base64(signature)
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
    }
}

/** Ключ APNs из Apple Developer: файл .p8 (закрытый ключ EC P-256 в PEM), его номер [keyId] и номер команды [teamId]. */
class ApnsKey(val keyId: String, val teamId: String, val privateKey: PrivateKey) {
    companion object {
        fun parse(pem: String, keyId: String, teamId: String): ApnsKey {
            val der = Base64.getMimeDecoder().decode(
                pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").trim(),
            )
            return ApnsKey(keyId.trim(), teamId.trim(), KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(der)))
        }
    }
}

/**
 * Тихие пуши на iPhone напрямую через APNs (шаг 12.4) — без Firebase на iPhone: HTTP/2 к Apple, вход — JWT ES256,
 * подписанный ключом [key] (Apple просит обновлять его не чаще раза в 20 минут и не реже раза в час — держим 40 минут).
 *
 * Пуш — фоновый (`content-available`, приоритет 5), без текста: приложение просыпается и забирает изменения;
 * в нём только номер последнего изменения семьи. `apns-collapse-id` — из нескольких ждущих доставки придёт последний.
 * Сначала — боевой APNs (TestFlight, App Store); токен сборки из Xcode боевой не знает — тогда «песочница».
 */
class ApnsPusher(
    private val key: ApnsKey,
    /** Идентификатор приложения (bundle id). */
    private val topic: String,
    private val production: String = "https://api.push.apple.com",
    private val sandbox: String = "https://api.sandbox.push.apple.com",
    private val http: HttpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).connectTimeout(Duration.ofSeconds(10)).build(),
    private val now: () -> Instant = Instant::now,
) : Pusher {
    private val log = LoggerFactory.getLogger("planovo.push")

    @Volatile
    private var jwt: Pair<String, Instant>? = null

    override suspend fun send(token: String, data: Map<String, String>): PushResult {
        val body = buildJsonObject {
            putJsonObject("aps") { put("content-available", 1) }
            data.forEach { (k, v) -> put(k, v) }
        }.toString()
        for (host in listOf(production, sandbox)) {
            when (val result = post(host, token, body)) {
                // Токен не этого APNs (сборка из Xcode — «песочница») — пробуем другой.
                Reply.BAD_TOKEN -> continue
                else -> return result.push
            }
        }
        return PushResult.GONE
    }

    private enum class Reply(val push: PushResult) { SENT(PushResult.SENT), GONE(PushResult.GONE), FAILED(PushResult.FAILED), BAD_TOKEN(PushResult.GONE) }

    private suspend fun post(host: String, token: String, body: String): Reply {
        for (attempt in 0..1) {
            val request = HttpRequest.newBuilder(URI.create("${host.trimEnd('/')}/3/device/$token"))
                .timeout(Duration.ofSeconds(20))
                .header("authorization", "bearer ${providerToken(refresh = attempt > 0)}")
                .header("apns-topic", topic)
                .header("apns-push-type", "background")
                .header("apns-priority", "5")
                .header("apns-expiration", (now().epochSecond + 86_400).toString())
                .header("apns-collapse-id", "sync")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            val response = try {
                withContext(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofString()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("APNs недоступен: ${e.message}")
                return Reply.FAILED
            }
            val status = response.statusCode()
            val reason = runCatching {
                com.akenory.planovo.core.wire.Wire.json.parseToJsonElement(response.body()).jsonObject["reason"]?.jsonPrimitive?.contentOrNull
            }.getOrNull().orEmpty()
            when {
                status in 200..299 -> return Reply.SENT
                // Ключ входа устарел или отозван раньше срока — новый и ещё раз.
                status == 403 && (reason == "ExpiredProviderToken" || reason == "InvalidProviderToken") && attempt == 0 -> continue
                status == 410 || reason == "Unregistered" -> return Reply.GONE
                status == 400 && reason == "BadDeviceToken" -> return Reply.BAD_TOKEN
                // Токен другого приложения — забыть.
                status == 400 && reason == "DeviceTokenNotForTopic" -> return Reply.GONE
                else -> {
                    // В ответе Apple — только причина, токена телефона там нет.
                    log.warn("APNs ответил $status $reason")
                    return Reply.FAILED
                }
            }
        }
        return Reply.FAILED
    }

    /** JWT для APNs: ES256, `kid` — номер ключа, `iss` — команда; новый — через 40 минут или по [refresh]. */
    internal fun providerToken(refresh: Boolean = false): String {
        val cached = jwt
        if (!refresh && cached != null && now().isBefore(cached.second.plusSeconds(TOKEN_SECONDS))) return cached.first
        val iat = now()
        val header = buildJsonObject {
            put("alg", "ES256")
            put("kid", key.keyId)
        }
        val claims = buildJsonObject {
            put("iss", key.teamId)
            put("iat", iat.epochSecond)
        }
        val unsigned = Jwt.base64(header.toString().toByteArray()) + "." + Jwt.base64(claims.toString().toByteArray())
        // Подпись JWT — 64 байта R‖S (P1363), а не DER.
        val signature = Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initSign(key.privateKey)
            update(unsigned.toByteArray())
            sign()
        }
        val token = unsigned + "." + Jwt.base64(signature)
        jwt = token to iat
        return token
    }

    companion object {
        const val TOKEN_SECONDS = 40L * 60
    }
}

/**
 * Очередь пушей по семьям: после новых изменений семьи — тихий пуш на её телефоны с токеном, но не чаще
 * раза в [interval] на семью; изменения, пришедшие за это время, уходят одним пушем (ТЗ: «не чаще раза
 * в 30 секунд на семью, пачкой»). Телефон, который сам и прислал все эти изменения, не будим — он о них знает.
 *
 * Android — через [pushers]`["android"]` (FCM), iPhone — `["ios"]` (APNs, шаг 12.4).
 */
class PushQueue(
    private val db: Db,
    private val pushers: Map<String, Pusher>,
    private val scope: CoroutineScope,
    private val interval: Long = INTERVAL_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val log = LoggerFactory.getLogger("planovo.push")

    private class State {
        var lastSent = Long.MIN_VALUE / 2
        val origins = HashSet<Long>()
        var job: Job? = null
    }

    private val families = ConcurrentHashMap<Long, State>()

    /** В журнал семьи [family] записаны изменения с телефона [device]. */
    fun changed(family: Long, device: Long) {
        if (pushers.values.none { it.enabled }) return
        val state = families.computeIfAbsent(family) { State() }
        synchronized(state) {
            state.origins += device
            if (state.job != null) return
            val wait = (state.lastSent + interval - now()).coerceAtLeast(0)
            state.job = scope.launch {
                delay(wait)
                flush(family, state)
            }
        }
    }

    private suspend fun flush(family: Long, state: State) {
        val origins = synchronized(state) {
            state.lastSent = now()
            state.job = null
            state.origins.toSet().also { state.origins.clear() }
        }
        try {
            val (head, targets) = db.io(readOnly = true) { c ->
                val head = c.queryOne("SELECT head FROM families WHERE id = ?", family) { it.getLong(1) } ?: return@io 0L to emptyList<Triple<Long, String, String>>()
                head to c.query(
                    """
                    SELECT d.id, d.push_token, d.platform FROM devices d JOIN members m ON m.user_id = d.user_id
                    WHERE m.family_id = ? AND d.push_token IS NOT NULL
                    ORDER BY d.id
                    """.trimIndent(),
                    family,
                ) { Triple(it.getLong(1), it.getString(2), it.getString(3)) }
            }
            val skip = if (origins.size == 1) origins else emptySet()
            val data = mapOf("type" to "sync", "head" to head.toString())
            for ((device, token, platform) in targets) {
                if (device in skip) continue
                val pusher = pushers[platform]?.takeIf { it.enabled } ?: continue
                if (pusher.send(token, data) == PushResult.GONE) {
                    db.io { it.update("UPDATE devices SET push_token = NULL WHERE id = ? AND push_token = ?", device, token) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Пуши семье $family не отправлены", e)
        }
    }

    companion object {
        const val INTERVAL_MS = 30_000L
    }
}
