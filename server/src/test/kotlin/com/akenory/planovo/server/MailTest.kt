package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress
import java.net.URI
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Письма через Postbox: подпись AWS SigV4 (по примеру из документации AWS) и сам запрос. */
class MailTest {
    @Test
    fun signatureMatchesAwsExample() {
        // Пример из документации AWS «Signature Version 4 signing process» (запрос IAM ListUsers).
        val headers = SigV4.sign(
            method = "GET",
            uri = URI.create("https://iam.amazonaws.com/?Action=ListUsers&Version=2010-05-08"),
            headers = mapOf("Content-Type" to "application/x-www-form-urlencoded; charset=utf-8"),
            body = ByteArray(0),
            keyId = "AKIDEXAMPLE",
            secret = "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY",
            region = "us-east-1",
            service = "iam",
            time = Instant.parse("2015-08-30T12:36:00Z"),
            signPayloadHeader = false,
        )
        assertEquals("20150830T123600Z", headers["x-amz-date"])
        assertEquals(
            "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/iam/aws4_request, " +
                "SignedHeaders=content-type;host;x-amz-date, " +
                "Signature=5d672d79c15b13162d9279b0855cfba6789a8edb4c82c400e06b5924a6f2b5d7",
            headers["authorization"],
        )
    }

    @Test
    fun postboxRequest() {
        var method = ""
        var path = ""
        var body = ""
        var received = mapOf<String, String>()
        val fake = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var status = 200
        fake.createContext("/") { ex ->
            method = ex.requestMethod
            path = ex.requestURI.path
            body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            received = ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
            val answer = if (status == 200) """{"MessageId":"m-1"}""" else """{"Code":"MessageRejected","message":"нет"}"""
            val bytes = answer.toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        fake.start()
        try {
            val time = Instant.parse("2026-10-12T10:00:00Z")
            val endpoint = "http://127.0.0.1:${fake.address.port}"
            val mailer = PostboxMailer("KEY", "SECRET", "Planovo <no-reply@planovo-app.ru>", endpoint = endpoint, now = { time })
            val (subject, text) = loginMail("123456")
            runBlocking { mailer.send("dima@example.com", subject, text) }

            assertEquals("POST", method)
            assertEquals("/v2/email/outbound-emails", path)
            val json = Wire.json.parseToJsonElement(body).jsonObject
            assertEquals("Planovo <no-reply@planovo-app.ru>", json["FromEmailAddress"]!!.jsonPrimitive.content)
            assertEquals("dima@example.com", json["Destination"]!!.jsonObject["ToAddresses"]!!.jsonArray.single().jsonPrimitive.content)
            val simple = json["Content"]!!.jsonObject["Simple"]!!.jsonObject
            assertEquals("Код для входа в Planovo: 123456", simple["Subject"]!!.jsonObject["Data"]!!.jsonPrimitive.content)
            assertTrue("123456" in simple["Body"]!!.jsonObject["Text"]!!.jsonObject["Data"]!!.jsonPrimitive.content)
            assertEquals("UTF-8", simple["Subject"]!!.jsonObject["Charset"]!!.jsonPrimitive.content)

            // Подпись сходится с тем, что дошло до «Postbox»: тот же расчёт по полученным заголовкам и телу.
            val auth = received["authorization"]!!
            assertTrue(auth.startsWith("AWS4-HMAC-SHA256 Credential=KEY/20261012/ru-central1/ses/aws4_request, "), auth)
            assertTrue("SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date," in auth, auth)
            val again = SigV4.sign(
                "POST", URI.create("$endpoint/v2/email/outbound-emails"),
                mapOf("content-type" to received["content-type"]!!), body.toByteArray(),
                "KEY", "SECRET", "ru-central1", "ses", time,
            )
            assertEquals(again["authorization"], auth)
            assertEquals("127.0.0.1:${fake.address.port}", received["host"])

            status = 400
            assertFailsWith<MailException> { runBlocking { mailer.send("dima@example.com", subject, text) } }
        } finally {
            fake.stop(0)
        }
        val unreachable = PostboxMailer("KEY", "SECRET", "x@y.z", endpoint = "http://127.0.0.1:1")
        assertFailsWith<MailException> { runBlocking { unreachable.send("a@b.c", "s", "t") } }
    }
}
