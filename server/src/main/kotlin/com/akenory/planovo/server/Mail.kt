package com.akenory.planovo.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Письма (коды входа). Не удалось отправить — [MailException]. */
interface Mailer {
    val enabled: Boolean get() = true

    suspend fun send(to: String, subject: String, text: String)
}

class MailException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Почта не настроена (нет ни ящика SMTP, ни ключа Postbox): вход по почте отвечает «не настроено». */
object NoMailer : Mailer {
    override val enabled = false

    override suspend fun send(to: String, subject: String, text: String) = throw MailException("Отправка писем не настроена")
}

/**
 * Письма через обычный почтовый ящик по SMTP (с 14.10.2026 — ящик Planovo на Mail.ru: Yandex Cloud после атак
 * на дата-центры в аварийном режиме). Отправитель — [from], его адрес должен совпадать с логином ящика.
 * В тексте ошибки адрес получателя заменён на «<адрес>»: адресов людей в журнале сервера нет.
 */
class SmtpMailer(
    private val client: SmtpClient,
    private val from: String,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now(ZoneOffset.UTC) },
) : Mailer {
    override suspend fun send(to: String, subject: String, text: String) {
        val message = MailMessage.build(from, to, subject, text, now())
        try {
            withContext(Dispatchers.IO) { client.send(mailAddress(from), to, message) }
        } catch (e: SmtpException) {
            throw MailException("${client.host}: ${e.message.orEmpty().replace(to, "<адрес>")}", e)
        } catch (e: java.io.IOException) {
            throw MailException("${client.host}:${client.port} недоступен: ${e.message.orEmpty().replace(to, "<адрес>")}", e)
        }
    }
}

/**
 * Письма через Yandex Cloud Postbox — API, совместимый с Amazon SES v2 (`POST /v2/email/outbound-emails`),
 * подпись запроса — AWS Signature V4 (регион `ru-central1`, служба `ses`) статическим ключом сервисного
 * аккаунта с ролью `postbox.sender`. Первые 2 000 писем в месяц бесплатно — нам нужны десятки.
 */
class PostboxMailer(
    private val keyId: String,
    private val secret: String,
    private val from: String,
    private val endpoint: String = "https://postbox.cloud.yandex.net",
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
    private val now: () -> Instant = Instant::now,
) : Mailer {
    override suspend fun send(to: String, subject: String, text: String) {
        val body = buildJsonObject {
            put("FromEmailAddress", from)
            putJsonObject("Destination") { putJsonArray("ToAddresses") { add(kotlinx.serialization.json.JsonPrimitive(to)) } }
            putJsonObject("Content") {
                putJsonObject("Simple") {
                    putJsonObject("Subject") {
                        put("Data", subject)
                        put("Charset", "UTF-8")
                    }
                    putJsonObject("Body") {
                        putJsonObject("Text") {
                            put("Data", text)
                            put("Charset", "UTF-8")
                        }
                    }
                }
            }
        }.toString().toByteArray(Charsets.UTF_8)
        val uri = URI.create(endpoint.trimEnd('/') + "/v2/email/outbound-emails")
        val headers = SigV4.sign(
            method = "POST",
            uri = uri,
            headers = mapOf("content-type" to "application/json"),
            body = body,
            keyId = keyId,
            secret = secret,
            region = "ru-central1",
            service = "ses",
            time = now(),
        )
        val request = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(20))
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .apply { headers.filterKeys { it != "host" }.forEach { (k, v) -> header(k, v) } }
            .build()
        val response = try {
            withContext(Dispatchers.IO) { http.send(request, HttpResponse.BodyHandlers.ofString()) }
        } catch (e: Exception) {
            throw MailException("Postbox недоступен: ${e.message}", e)
        }
        if (response.statusCode() !in 200..299) {
            // В ответе Postbox — код и текст ошибки, адреса и кода входа там нет.
            throw MailException("Postbox ответил ${response.statusCode()}: ${response.body().take(300)}")
        }
    }
}

/**
 * Подпись запроса AWS Signature Version 4 (её понимает Yandex Cloud Postbox).
 * Возвращает заголовки для запроса: переданные, `host`, `x-amz-date`, `x-amz-content-sha256` и `authorization`.
 * Проверена на примере из документации AWS (`SigV4Test`).
 */
object SigV4 {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun sign(
        method: String,
        uri: URI,
        headers: Map<String, String>,
        body: ByteArray,
        keyId: String,
        secret: String,
        region: String,
        service: String,
        time: Instant,
        signPayloadHeader: Boolean = true,
    ): Map<String, String> {
        val amzDate = stamp.format(time)
        val date = amzDate.substring(0, 8)
        val payloadHash = hex(sha256(body))
        val all = sortedMapOf<String, String>()
        headers.forEach { (k, v) -> all[k.lowercase()] = v.trim().replace(Regex("\\s+"), " ") }
        all["host"] = uri.host + (if (uri.port == -1) "" else ":${uri.port}")
        all["x-amz-date"] = amzDate
        if (signPayloadHeader) all["x-amz-content-sha256"] = payloadHash
        val signedHeaders = all.keys.joinToString(";")
        val canonical = listOf(
            method,
            uri.rawPath.ifEmpty { "/" },
            canonicalQuery(uri.rawQuery),
            all.entries.joinToString("") { "${it.key}:${it.value}\n" },
            signedHeaders,
            payloadHash,
        ).joinToString("\n")
        val scope = "$date/$region/$service/aws4_request"
        val toSign = listOf("AWS4-HMAC-SHA256", amzDate, scope, hex(sha256(canonical.toByteArray()))).joinToString("\n")
        var key = hmac("AWS4$secret".toByteArray(), date)
        key = hmac(key, region)
        key = hmac(key, service)
        key = hmac(key, "aws4_request")
        val signature = hex(hmac(key, toSign))
        return all + ("authorization" to "AWS4-HMAC-SHA256 Credential=$keyId/$scope, SignedHeaders=$signedHeaders, Signature=$signature")
    }

    /** Параметры запроса — по алфавиту (в запросе они уже закодированы). */
    private fun canonicalQuery(raw: String?): String =
        raw?.takeIf { it.isNotEmpty() }?.split('&')?.map { p ->
            val i = p.indexOf('=')
            if (i < 0) p to "" else p.substring(0, i) to p.substring(i + 1)
        }?.sortedWith(compareBy({ it.first }, { it.second }))?.joinToString("&") { "${it.first}=${it.second}" } ?: ""

    private fun sha256(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)

    private fun hmac(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}

/** Письмо с кодом входа. */
fun loginMail(code: String): Pair<String, String> =
    "Код для входа в Planovo: $code" to """
        Ваш код для входа в Planovo: $code

        Он действует 10 минут. Если вы не запрашивали код, просто удалите это письмо — без кода в ваш бюджет никто не войдёт.

        Planovo — бюджет семьи по дням
    """.trimIndent()
