package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** «Есть новое» по WebSocket, пока приложение открыто (шаг 10.1; на телефоне — 11.2). */
class LiveTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    private suspend fun io.ktor.client.plugins.websocket.DefaultClientWebSocketSession.nextHead(): Long =
        withTimeout(5_000) {
            val frame = incoming.receive() as Frame.Text
            Wire.json.decodeFromString(LiveEvent.serializer(), frame.readText()).head
        }

    @Test
    fun partnerHearsAboutNewChanges() {
        val family = server.family(people = 2)
        val other = server.family(people = 1)
        val (dima, marina) = family.tokens
        server.withApp { client ->
            client.pushed(dima, change(1))
            client.webSocket("/sync/live", request = { auth(marina) }) {
                // При подключении — сразу номер последнего изменения: телефон догонит, если отстал.
                assertEquals(1, nextHead())
                client.pushed(dima, change(2), change(3))
                assertEquals(3, nextHead())
                // Изменение чужой семьи сюда не приходит.
                client.pushed(other.tokens[0], change(4))
                assertNull(withTimeoutOrNull(500) { incoming.receive() })
                // Повтор уже принятого — номер тот же, новых событий нет или тот же номер.
                client.pushed(dima, change(3))
                val repeat = withTimeoutOrNull(500) { incoming.receive() }
                if (repeat != null) assertEquals("""{"head":3}""", (repeat as Frame.Text).readText())
                client.pushed(dima, change(5))
                assertEquals(4, nextHead())
            }
        }
    }

    @Test
    fun manyPhonesAtOnce() {
        val family = server.family(people = 2, phones = 2)
        server.withApp { client ->
            coroutineScope {
                val listeners = family.tokens.map { token ->
                    async {
                        val heads = ArrayList<Long>()
                        client.webSocket("/sync/live", request = { auth(token) }) {
                            while (heads.lastOrNull() != 10L) heads += nextHead()
                        }
                        heads
                    }
                }
                kotlinx.coroutines.delay(300)
                for (id in 1L..10L) client.pushed(family.tokens[(id % 4).toInt()], change(id))
                for (heads in listeners.awaitAll()) {
                    assertEquals(10, heads.last())
                    assertTrue(heads.zipWithNext().all { (a, b) -> a < b }, "номера только растут: $heads")
                }
            }
        }
    }
}
