package com.akenory.planovo.client

import com.akenory.planovo.core.sync.SyncStore
import com.akenory.planovo.core.wire.OutgoingChange
import com.akenory.planovo.core.wire.StoredChange

/** Итог обмена: сколько своих правок отдано, сколько изменений семьи получено, последний номер журнала семьи. */
data class SyncResult(val sent: Int, val received: Int, val head: Long)

/**
 * Обмен телефона с сервером (шаг 11.1 ТЗ «Planovo для двоих»): отдать свои правки, забрать чужие.
 * Один и тот же на Android и iPhone; что отправлять и куда записывать — [store] (база телефона).
 *
 * Повтор безопасен на любом месте: оборвалось после отправки — правки уйдут снова и сервер вернёт те же
 * номера; оборвалось посреди приёма — порция без отметки места придёт снова.
 */
class Syncer(
    private val api: PlanovoApi,
    private val store: SyncStore,
    private val pullLimit: Int = PlanovoApi.PULL_LIMIT,
) {
    /**
     * Отдать всё своё, забрать всё новое. Принятое может потребовать починки (`repair`) — это новая своя
     * правка, поэтому круг повторяется, пока есть что отдать (не больше трёх раз).
     */
    suspend fun sync(): SyncResult {
        var sent = 0
        var received = 0
        var head = 0L
        repeat(3) { round ->
            val pushed = push()
            sent += pushed.count
            if (pushed.head > head) head = pushed.head
            val (got, h) = pull()
            received += got
            if (h > head) head = h
            if (store.pending(1).isEmpty() || round == 2) return SyncResult(sent, received, head)
        }
        return SyncResult(sent, received, head)
    }

    /** Весь журнал семьи с первого номера — новому телефону, чтобы собрать из него бюджет. */
    suspend fun journal(): List<StoredChange> {
        val out = ArrayList<StoredChange>()
        var cursor = 0L
        do {
            val page = api.pull(cursor, pullLimit)
            out += page.changes
            cursor = page.changes.lastOrNull()?.seq ?: cursor
        } while (page.more && page.changes.isNotEmpty())
        return out
    }

    private class Pushed(val count: Int, val head: Long)

    private suspend fun push(): Pushed {
        var count = 0
        var head = 0L
        // Предел кругов — на случай, если база почему-то не отмечает отправленное: не крутиться вечно.
        repeat(MAX_BATCHES) {
            val batch = store.pending(PUSH_LIMIT).byBytes(PUSH_BYTES)
            if (batch.isEmpty()) return Pushed(count, head)
            val response = api.push(batch)
            val accepted = response.accepted.map { it.id }
            check(accepted.isNotEmpty()) { "Сервер не принял ни одной правки" }
            store.sent(accepted)
            count += accepted.size
            head = response.head
        }
        return Pushed(count, head)
    }

    private suspend fun pull(): Pair<Int, Long> {
        var cursor = store.cursor()
        var got = 0
        var head = cursor
        do {
            val page = api.pull(cursor, pullLimit)
            head = page.head
            if (page.changes.isNotEmpty()) {
                val last = page.changes.last().seq
                store.receive(page.changes, last)
                got += page.changes.size
                cursor = last
            }
        } while (page.more && page.changes.isNotEmpty())
        return got to head
    }

    /** Правки по порядку, пока влезают в [limit] байт запроса (одна — всегда, даже большая). */
    private fun List<OutgoingChange>.byBytes(limit: Long): List<OutgoingChange> {
        var bytes = 0L
        val out = ArrayList<OutgoingChange>(size)
        for (c in this) {
            val size = c.payload.length * 3L + c.keys.sumOf { it.length + 4 } + 128
            if (out.isNotEmpty() && bytes + size > limit) break
            out += c
            bytes += size
        }
        return out
    }

    companion object {
        /** За раз — не больше 500 правок и ~12 МБ (у сервера пределы 1 000 и 16 МБ). */
        const val PUSH_LIMIT = 500
        const val PUSH_BYTES = 12L * 1024 * 1024
        private const val MAX_BATCHES = 200
    }
}
