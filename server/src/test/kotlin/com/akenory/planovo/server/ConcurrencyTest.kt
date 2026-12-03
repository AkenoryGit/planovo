package com.akenory.planovo.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Несколько телефонов отправляют одновременно, кто-то повторяет отправку (ответ потерялся), а один
 * всё это время забирает маленькими порциями. Номера в журнале — 1, 2, 3… без пропусков, каждое
 * изменение — ровно один раз, а читающий ни разу не увидел пропуск (иначе он потерял бы изменение навсегда).
 */
class ConcurrencyTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    @Test
    fun parallelPushesKeepOrder() {
        val family = server.family(people = 3, phones = 2)
        val writers = family.tokens.drop(1)
        val reader = family.tokens.first()
        server.withApp { client ->
            val sent = coroutineScope {
                val done = AtomicBoolean(false)
                val gaps = ArrayList<String>()
                val readerJob = launch(Dispatchers.Default) {
                    var since = 0L
                    while (true) {
                        val finished = done.get()
                        val page = client.pulled(reader, since, limit = 7)
                        for (c in page.changes) {
                            if (c.seq != since + 1) gaps += "после $since пришёл ${c.seq}"
                            since = c.seq
                        }
                        if (finished && !page.more && since == page.head) break
                        if (page.changes.isEmpty()) delay(5)
                    }
                }
                val sent = writers.mapIndexed { w, token ->
                    async(Dispatchers.Default) {
                        val random = Random(w)
                        val mine = ArrayList<Pair<Long, Long>>() // номер изменения → номер в журнале
                        repeat(25) { batch ->
                            val changes = (0 until random.nextInt(1, 6)).map { k ->
                                change((w + 1) * 1_000_000L + batch * 10L + k, node = w + 1L)
                            }.toTypedArray()
                            val accepted = client.pushed(token, *changes).accepted
                            if (random.nextInt(4) == 0) {
                                val again = client.pushed(token, *changes).accepted
                                if (again != accepted) fail("повтор дал другие номера: $accepted / $again")
                            }
                            mine += accepted.map { it.id to it.seq }
                        }
                        mine
                    }
                }.awaitAll()
                done.set(true)
                readerJob.join()
                if (gaps.isNotEmpty()) fail("читающий видел пропуски: ${gaps.take(5)}")
                sent
            }
            val all = client.pulled(reader, limit = 1000)
            val total = sent.sumOf { it.size }
            assertEquals((1L..total).toList(), all.changes.map { it.seq })
            assertEquals(total.toLong(), all.head)
            assertEquals(all.changes.size, all.changes.map { it.id }.toSet().size, "каждое изменение — один раз")
            // У каждого телефона его изменения в журнале — в том порядке, в каком он их отправлял.
            for (mine in sent) {
                assertTrue(mine.zipWithNext().all { (a, b) -> a.second < b.second }, "порядок телефона сохранён")
            }
            val bySeq = all.changes.associate { it.seq to it.id }
            for (mine in sent) for ((id, seq) in mine) assertEquals(id, bySeq[seq])
        }
    }
}
