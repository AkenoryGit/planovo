package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.call.body
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Кто может что: версия приложения, вход, семья; «чужая семья недоступна» (ТЗ, раздел «Качество»). */
class AccessTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    @Test
    fun otherFamilyIsInvisible() {
        val ours = server.family(people = 2)
        val theirs = server.family(people = 2)
        server.withApp { client ->
            client.pushed(ours.tokens[0], change(1), change(2))
            // Чужая семья ничего не видит и считает свои номера с единицы.
            val their = client.pulled(theirs.tokens[0])
            assertTrue(their.changes.isEmpty())
            assertEquals(0, their.head)
            assertEquals(listOf(Accepted(3, 1)), client.pushed(theirs.tokens[1], change(3)).accepted)
            // Тот же номер изменения в другой семье — другое изменение, не повтор.
            assertEquals(listOf(Accepted(1, 2)), client.pushed(theirs.tokens[1], change(1)).accepted)
            assertEquals(listOf(1L, 2L), client.pulled(ours.tokens[1]).changes.map { it.id })
            assertEquals(listOf(3L, 1L), client.pulled(theirs.tokens[0]).changes.map { it.id })
        }
    }

    @Test
    fun withoutFamily() {
        val loner = server.loner()
        server.withApp { client ->
            for (response in listOf(client.push(loner, change(1)), client.pull(loner))) {
                assertEquals(HttpStatusCode.Forbidden, response.status)
                assertEquals("no_family", response.body<ErrorBody>().error)
            }
        }
    }

    @Test
    fun tokenIsRequired() {
        val (dima) = server.family(people = 1).tokens
        server.withApp { client ->
            val tokens = listOf("", "pv1_", "pv1_" + "A".repeat(43), dima.dropLast(1) + (if (dima.last() == 'x') "y" else "x"), "Basic $dima")
            for (token in tokens) {
                val response = client.get("/sync/pull") {
                    header(CLIENT_HEADER, ANDROID)
                    if (token.isNotEmpty()) header(HttpHeaders.Authorization, if (token.startsWith("Basic")) token else "Bearer $token")
                }
                assertEquals(HttpStatusCode.Unauthorized, response.status, "токен «$token»")
                assertEquals("unauthorized", response.body<ErrorBody>().error)
            }
            assertEquals(HttpStatusCode.OK, client.pull(dima).status)
            // «bearer» маленькими буквами — тоже можно.
            val lower = client.get("/sync/pull") {
                header(CLIENT_HEADER, ANDROID)
                header(HttpHeaders.Authorization, "bearer $dima")
            }
            assertEquals(HttpStatusCode.OK, lower.status)
        }
    }

    @Test
    fun oldAppIsAskedToUpdate() {
        val (dima) = server.family(people = 1).tokens
        server.withApp { client ->
            suspend fun status(clientHeader: String?): Pair<HttpStatusCode, String?> {
                val r = client.get("/sync/pull") {
                    header(HttpHeaders.Authorization, "Bearer $dima")
                    if (clientHeader != null) header(CLIENT_HEADER, clientHeader)
                }
                return r.status to (if (r.status == HttpStatusCode.OK) null else r.body<ErrorBody>().error)
            }
            assertEquals(HttpStatusCode.BadRequest to "no_client", status(null))
            assertEquals(HttpStatusCode.BadRequest to "no_client", status("android"))
            assertEquals(HttpStatusCode.BadRequest to "no_client", status("windows/1.0.0"))
            assertEquals(HttpStatusCode.UpgradeRequired to "update_required", status("android/0.9.0"))
            assertEquals(HttpStatusCode.UpgradeRequired to "update_required", status("ios/0.0.9"))
            assertEquals(HttpStatusCode.OK to null, status("android/0.10.0"))
            assertEquals(HttpStatusCode.OK to null, status("Android/1.2.3-debug"))
            assertEquals(HttpStatusCode.OK to null, status("ios/0.1.0"))
            // Текст для человека — с минимальной версией.
            val r = client.get("/sync/pull") { auth(dima, "android/0.9.5") }
            assertTrue("0.10.0" in r.body<ErrorBody>().message)
        }
    }

    @Test
    fun liveClosesWithReason() {
        val loner = server.loner()
        server.withApp { client ->
            suspend fun closeCode(token: String, clientHeader: String = ANDROID): Short? {
                var code: Short? = null
                client.webSocket("/sync/live", request = { auth(token, clientHeader) }) {
                    code = closeReason.await()?.code
                }
                return code
            }
            assertEquals(4401.toShort(), closeCode("pv1_" + "B".repeat(43)))
            assertEquals(4403.toShort(), closeCode(loner))
            assertEquals(4426.toShort(), closeCode(loner, "android/0.1.0"))
        }
    }

    @Test
    fun healthShowsSchema() {
        server.withApp { client ->
            val health = client.get("/health").body<Health>()
            assertEquals(Health("ok", SERVER_VERSION, Migrations.latest), health)
        }
    }

    @Test
    fun unknownPathIsNotFound() {
        server.withApp { client ->
            assertEquals(HttpStatusCode.NotFound, client.get("/sync/everything").status)
        }
    }
}
