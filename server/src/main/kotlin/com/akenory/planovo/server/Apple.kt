package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.math.BigInteger
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.time.Duration
import java.util.Base64

/** Кто вошёл через Apple: постоянный номер `sub` и почта (может быть скрытой — @privaterelay.appleid.com). */
data class AppleIdentity(val sub: String, val email: String?, val emailVerified: Boolean)

/** Открытые ключи Apple для проверки подписи (по номеру ключа `kid`). */
interface AppleKeys {
    suspend fun key(kid: String): RSAPublicKey?
}

/**
 * Ключи с https://appleid.apple.com/auth/keys: хранятся в памяти; незнакомый `kid` — ключи заново,
 * но не чаще раза в 5 минут (Apple иногда меняет ключи).
 */
class HttpAppleKeys(
    private val url: String = "https://appleid.apple.com/auth/keys",
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
) : AppleKeys {
    private val mutex = Mutex()
    private var keys: Map<String, RSAPublicKey> = emptyMap()
    private var fetchedAt = 0L

    override suspend fun key(kid: String): RSAPublicKey? = mutex.withLock {
        keys[kid]?.let { return@withLock it }
        if (System.currentTimeMillis() - fetchedAt < 5 * 60_000) return@withLock null
        fetchedAt = System.currentTimeMillis()
        val text = withContext(Dispatchers.IO) {
            http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString())
        }.takeIf { it.statusCode() == 200 }?.body() ?: return@withLock null
        keys = parseJwks(text)
        keys[kid]
    }

    companion object {
        /** Ключи RSA из JWKS: `{"keys": [{"kty": "RSA", "kid": …, "n": …, "e": …}]}`. */
        fun parseJwks(text: String): Map<String, RSAPublicKey> {
            val factory = KeyFactory.getInstance("RSA")
            return Wire.json.parseToJsonElement(text).jsonObject["keys"]?.jsonArray.orEmpty().mapNotNull { el ->
                val k = el.jsonObject
                if (k["kty"]?.jsonPrimitive?.contentOrNull != "RSA") return@mapNotNull null
                val kid = k["kid"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val n = BigInteger(1, Jwt.unbase64(k["n"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null))
                val e = BigInteger(1, Jwt.unbase64(k["e"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null))
                kid to factory.generatePublic(RSAPublicKeySpec(n, e)) as RSAPublicKey
            }.toMap()
        }
    }
}

/**
 * Проверка токена «Войти с Apple» (identity token, JWT RS256): подпись ключом Apple, издатель
 * https://appleid.apple.com, получатель — наше приложение ([audiences]), срок не истёк.
 * Неверный токен — [ApiException] 401 `apple_invalid`.
 */
class AppleVerifier(
    private val keys: AppleKeys,
    private val audiences: Set<String>,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    val enabled: Boolean get() = audiences.isNotEmpty()

    suspend fun verify(token: String): AppleIdentity {
        val invalid = ApiException(io.ktor.http.HttpStatusCode.Unauthorized, "apple_invalid", "Не удалось войти через Apple — попробуйте ещё раз")
        val parts = token.split('.')
        if (parts.size != 3 || token.length > 8_000) throw invalid
        val header = runCatching { Jwt.json(parts[0]) }.getOrNull() ?: throw invalid
        val claims = runCatching { Jwt.json(parts[1]) }.getOrNull() ?: throw invalid
        if (header.string("alg") != "RS256") throw invalid
        val key = header.string("kid")?.let { keys.key(it) } ?: throw invalid
        val signature = runCatching { Jwt.unbase64(parts[2]) }.getOrNull() ?: throw invalid
        val ok = Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
            runCatching { verify(signature) }.getOrDefault(false)
        }
        if (!ok) throw invalid
        if (claims.string("iss") != "https://appleid.apple.com") throw invalid
        val aud = claims["aud"]
        val audOk = when (aud) {
            is JsonPrimitive -> aud.contentOrNull in audiences
            is kotlinx.serialization.json.JsonArray -> aud.any { it.jsonPrimitive.contentOrNull in audiences }
            else -> false
        }
        if (!audOk) throw invalid
        val exp = claims["exp"]?.jsonPrimitive?.longOrNull ?: throw invalid
        if (exp < now() - 60) throw invalid
        val sub = claims.string("sub")?.takeIf { it.isNotEmpty() && it.length <= 255 } ?: throw invalid
        // email_verified у Apple — то строка "true", то true.
        val verified = claims["email_verified"]?.jsonPrimitive?.let { it.booleanOrNull ?: (it.contentOrNull == "true") } ?: false
        val email = claims.string("email")?.let(Emails::normalize)
        return AppleIdentity(sub, email, verified && email != null)
    }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
}

/** Части JWT: base64url без выравнивания. */
object Jwt {
    fun unbase64(text: String): ByteArray = Base64.getUrlDecoder().decode(text.trimEnd('='))

    fun base64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun json(part: String): JsonObject = Wire.json.parseToJsonElement(String(unbase64(part), Charsets.UTF_8)).jsonObject
}
