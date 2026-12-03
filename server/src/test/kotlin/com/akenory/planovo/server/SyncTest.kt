package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Обмен изменениями: отдать, забрать, повтор без дублей, порции, проверки (шаг 10.1). */
class SyncTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    @Test
    fun pushThenPartnerPulls() {
        val family = server.family(people = 2)
        val (dima, marina) = family.tokens
        server.withApp { client ->
            val pushed = client.pushed(dima, change(11), change(12, keys = listOf("rule:5", "edit:5:2026-10-15")), change(13))
            assertEquals(listOf(Accepted(11, 1), Accepted(12, 2), Accepted(13, 3)), pushed.accepted)
            assertEquals(3, pushed.head)

            val pulled = client.pulled(marina)
            assertEquals(listOf(1L, 2L, 3L), pulled.changes.map { it.seq })
            assertEquals(listOf(11L, 12L, 13L), pulled.changes.map { it.id })
            assertEquals(3, pulled.head)
            assertFalse(pulled.more)
            val second = pulled.changes[1]
            assertEquals(change(12).hlc, second.hlc)
            assertEquals(listOf("rule:5", "edit:5:2026-10-15"), second.keys)
            assertEquals("""{"v":1}""", second.payload)
            assertEquals(family.users[0], second.author, "автор — человек, а не телефон")
            assertNotNull(second.device)
            assertTrue(second.at.endsWith("Z"), "время приёма — UTC: ${second.at}")

            // Свои изменения автор тоже видит в журнале — телефон отличит их по номеру.
            assertEquals(3, client.pulled(dima).changes.size)
            // Дальше последнего — пусто.
            val tail = client.pulled(marina, since = 3)
            assertTrue(tail.changes.isEmpty())
            assertEquals(3, tail.head)
            assertFalse(tail.more)
        }
    }

    @Test
    fun retryDoesNotDuplicate() {
        val (dima, marina) = server.family(people = 2).tokens
        server.withApp { client ->
            val first = client.pushed(dima, change(1), change(2))
            // Ответ «потерялся» — телефон отправляет то же ещё раз, плюс новое.
            val again = client.pushed(dima, change(1), change(2), change(3))
            assertEquals(first.accepted, again.accepted.take(2))
            assertEquals(Accepted(3, 3), again.accepted[2])
            // Тот же номер с другого телефона семьи — тоже повтор (номер изменения уникален в семье).
            assertEquals(listOf(Accepted(3, 3)), client.pushed(marina, change(3)).accepted)
            assertEquals(listOf(1L, 2L, 3L), client.pulled(marina).changes.map { it.id })

            // Одинаковый номер дважды в одной пачке — одно изменение.
            val twice = client.pushed(dima, change(4), change(4))
            assertEquals(listOf(Accepted(4, 4)), twice.accepted)
            assertEquals(4, twice.head)
        }
    }

    @Test
    fun sameIdWithOtherStampIsConflict() {
        val (dima) = server.family(people = 1).tokens
        server.withApp { client ->
            client.pushed(dima, change(1))
            val response = client.push(dima, change(1, millis = 1))
            assertEquals(HttpStatusCode.Conflict, response.status)
            assertEquals("conflict", response.body<ErrorBody>().error)
            // Пачка с конфликтом не записана целиком.
            val mixed = client.push(dima, change(2), change(1, millis = 1))
            assertEquals(HttpStatusCode.Conflict, mixed.status)
            assertEquals(listOf(1L), client.pulled(dima).changes.map { it.id })
        }
    }

    @Test
    fun pagesByCountAndSize() {
        val (dima, marina) = server.family(people = 2).tokens
        server.withApp { client ->
            client.pushed(dima, *(1L..25L).map { change(it) }.toTypedArray())
            val seen = ArrayList<Long>()
            var since = 0L
            var pages = 0
            do {
                val page = client.pulled(marina, since, limit = 10)
                seen += page.changes.map { it.seq }
                since = page.changes.last().seq
                pages++
            } while (page.more)
            assertEquals((1L..25L).toList(), seen)
            assertEquals(3, pages)

            // Большие изменения: в ответ — сколько влезает (но хотя бы одно).
            val big = "x".repeat((SyncStore.PULL_BYTES / 2 + 10).toInt())
            client.pushed(dima, change(100, payload = big), change(101, payload = big), change(102))
            val first = client.pulled(marina, since = 25)
            assertEquals(listOf(26L), first.changes.map { it.seq })
            assertTrue(first.more)
            val second = client.pulled(marina, since = 26)
            assertEquals(listOf(27L, 28L), second.changes.map { it.seq })
            assertFalse(second.more)
        }
    }

    @Test
    fun badChangesAreRejected() {
        val (dima) = server.family(people = 1).tokens
        server.withApp { client ->
            suspend fun bad(vararg c: OutgoingChange) {
                val r = client.push(dima, *c)
                assertEquals(HttpStatusCode.BadRequest, r.status, "ожидали отказ: ${c.toList().take(3)}")
                assertEquals("bad_request", r.body<ErrorBody>().error)
            }
            bad(change(0))
            bad(change(1).copy(hlc = "вчера"))
            bad(change(1).copy(hlc = change(1).hlc + "0")) // метка не в том виде, что выдаёт ядро
            bad(change(1).copy(keys = emptyList()))
            bad(change(1).copy(keys = listOf("x".repeat(201))))
            bad(change(1).copy(payload = ""))
            bad(change(1), change(1, millis = 5))
            bad(*(1L..1001L).map { change(it) }.toTypedArray())

            val notJson = client.post("/sync/push") {
                auth(dima)
                contentType(ContentType.Application.Json)
                setBody("""{"changes": 5}""")
            }
            assertEquals(HttpStatusCode.BadRequest, notJson.status)
            assertEquals(HttpStatusCode.BadRequest, client.pull(dima, since = -1).status)
            assertEquals(HttpStatusCode.BadRequest, client.pull(dima, limit = 0).status)
            assertEquals(HttpStatusCode.BadRequest, client.pull(dima, limit = 1001).status)
            // Ничего не записано.
            assertEquals(0, client.pulled(dima).head)
        }
    }

    @Test
    fun hugeRequestIsRefused() {
        val (dima) = server.family(people = 1).tokens
        server.withApp { client ->
            val payload = "x".repeat(SyncStore.MAX_PAYLOAD - 10)
            val changes = (1L..5L).map { change(it, payload = payload) }.toTypedArray()
            val response = client.push(dima, *changes)
            assertEquals(HttpStatusCode.PayloadTooLarge, response.status)
            assertEquals("too_large", response.body<ErrorBody>().error)
            // Одно большое изменение (первая выгрузка бюджета) — принимается.
            assertEquals(1, client.pushed(dima, change(1, payload = payload)).head)
        }
    }

    @Test
    fun emptyPushReturnsHead() {
        val (dima) = server.family(people = 1).tokens
        server.withApp { client ->
            client.pushed(dima, change(1))
            val empty = client.pushed(dima)
            assertTrue(empty.accepted.isEmpty())
            assertEquals(1, empty.head)
        }
    }
}
