package com.akenory.planovo.server

import com.akenory.planovo.core.io.Crashes
import com.akenory.planovo.core.wire.CrashGroups
import com.akenory.planovo.core.wire.CrashReport
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Отчёты о сбоях (этап 14.5): приём без входа, чистка ещё раз, пределы, выдача сбоями по служебному ключу. */
class CrashTest {
    private val key = "test-admin-key-0123456789"
    private val keyHash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    private val server = TestServer(TestServer.testConfig().copy(trustProxy = true, adminKeySha256 = keyHash))

    @AfterTest
    fun close() = server.close()

    private val stack = """
        java.lang.IllegalStateException: Нет статьи «Еда домой» на 1200 ₽
        	at com.akenory.planovo.core.calc.Forecast.build(Forecast.kt:123)
        	at com.akenory.planovo.ui.PlanovoModel.recalc(PlanovoModel.kt:301)
    """.trimIndent()

    private fun report(version: String = "0.13.0", line: Int = 123, platform: String = "android") = CrashReport(
        platform = platform, version = version, build = 1300, device = "Samsung SM-F956B", os = "Android 15",
        at = "2026-12-03T10:00:00Z", error = "x", stack = stack.replace("Forecast.kt:123", "Forecast.kt:$line"), fingerprint = "x",
    )

    private suspend fun HttpClient.send(report: CrashReport, ip: String = "10.0.0.1"): HttpResponse = post("/crash") {
        header("X-Real-IP", ip)
        contentType(ContentType.Application.Json)
        setBody(report)
    }

    private suspend fun HttpClient.groups(key: String? = this@CrashTest.key): HttpResponse = get("/admin/crashes") {
        if (key != null) header(HttpHeaders.Authorization, "Bearer $key")
    }

    @Test
    fun acceptsWithoutLoginAndCleansAgain() = server.withApp { client ->
        // Без версии приложения и токена: о сбое должна рассказать и старая версия.
        assertEquals(HttpStatusCode.OK, client.send(report()).status)
        val stored = server.query("SELECT error, stack, fingerprint, ip FROM crash_reports") {
            listOf(it.getString(1), it.getString(2), it.getString(3), it.getString(4))
        }.single()
        assertEquals("java.lang.IllegalStateException", stored[0])
        assertFalse("Еда" in stored[1])
        assertFalse("1200" in stored[1])
        assertEquals(Crashes.fingerprint(Crashes.cleanStack(stack)), stored[2])
        assertEquals("10.0.0.1", stored[3])
    }

    @Test
    fun groupsByFingerprintForArchive() = server.withApp { client ->
        client.send(report("0.12.0", 120))
        client.send(report("0.13.0", 123))
        client.send(report("0.13.0", 124, platform = "ios"))
        client.send(report().copy(stack = "java.lang.NullPointerException\n\tat com.akenory.planovo.ui.A.b(A.kt:1)"))
        val groups = client.groups().body<CrashGroups>().groups
        assertEquals(2, groups.size)
        val forecast = groups.single { it.error == "java.lang.IllegalStateException" }
        assertEquals(3, forecast.count)
        assertEquals(setOf("android 0.12.0", "android 0.13.0", "ios 0.13.0"), forecast.seen.map { "${it.platform} ${it.version}" }.toSet())
        assertEquals(listOf("Samsung SM-F956B · Android 15 (3)"), forecast.devices)
        assertTrue("Forecast.kt:124" in forecast.stack, "стек — последнего отчёта")
    }

    @Test
    fun adminNeedsKey() = server.withApp { client ->
        assertEquals(HttpStatusCode.Unauthorized, client.groups(key = null).status)
        assertEquals(HttpStatusCode.Unauthorized, client.groups(key = "wrong").status)
        assertEquals(HttpStatusCode.OK, client.groups().status)
    }

    @Test
    fun noKeyConfiguredNoAddress() {
        TestServer().use { plain ->
            plain.withApp { client -> assertEquals(HttpStatusCode.NotFound, client.get("/admin/crashes") { header(HttpHeaders.Authorization, "Bearer $key") }.status) }
        }
    }

    @Test
    fun limitsPerAddress() = server.withApp { client ->
        repeat(CrashStore.PER_IP_HOUR) { assertEquals(HttpStatusCode.OK, client.send(report(), ip = "10.0.0.7").status) }
        val refused = client.send(report(), ip = "10.0.0.7")
        assertEquals(HttpStatusCode.TooManyRequests, refused.status)
        assertEquals(HttpStatusCode.OK, client.send(report(), ip = "10.0.0.8").status)
    }

    @Test
    fun tooLargeRefused() = server.withApp { client ->
        val huge = report().copy(stack = "x".repeat(70 * 1024))
        assertEquals(HttpStatusCode.PayloadTooLarge, client.send(huge).status)
    }

    @Test
    fun purgeAfter90Days() = server.withApp { client ->
        client.send(report())
        client.send(report())
        server.sql("UPDATE crash_reports SET received_at = now() - interval '91 days' WHERE id = (SELECT min(id) FROM crash_reports)")
        server.sql("UPDATE crash_reports SET received_at = now() - interval '2 days' WHERE ip IS NOT NULL AND received_at > now() - interval '1 day'")
        assertEquals(1, server.db.tx { server.services.crashes.purge(it) })
        assertEquals(listOf<String?>(null), server.query("SELECT ip FROM crash_reports") { it.getString(1) })
    }
}
