package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import com.akenory.planovo.core.sync.Hlc
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Types
import java.time.OffsetDateTime

/**
 * Журнал изменений семьи (шаг 10.1). Сервер содержимое не разбирает — только хранит и раздаёт по порядку.
 *
 * Номера: каждое принятое изменение получает следующий номер семьи (1, 2, 3…). Номер выдаётся под
 * блокировкой строки семьи, а блокировка держится до конца транзакции — поэтому изменения становятся
 * видны строго по порядку номеров и без пропусков: телефон, забравший всё до номера N, ничего до N уже
 * не пропустит. Повторная отправка (ответ потерялся по дороге) — тот же номер, без дубля.
 */
class SyncStore {
    /** Принять изменения [changes] (уже проверенные [validate]) в журнал семьи [family]; [device] == null — от помощника. */
    fun push(c: Connection, family: Long, author: Long, device: Long?, changes: List<OutgoingChange>): PushResponse {
        var head = c.queryOne("SELECT head FROM families WHERE id = ? FOR UPDATE", family) { it.getLong(1) }
            ?: throw Errors.noFamily()
        if (changes.isEmpty()) return PushResponse(emptyList(), head)
        val ids = c.createArrayOf("bigint", changes.map { it.id }.toTypedArray())
        val known = HashMap<Long, Pair<Long, String>>()
        c.query("SELECT change_id, seq, hlc FROM changes WHERE family_id = ? AND change_id = ANY(?)", family, ids) { rs ->
            known[rs.getLong(1)] = rs.getLong(2) to rs.getString(3)
        }
        val accepted = ArrayList<Accepted>(changes.size)
        c.prepareStatement(
            "INSERT INTO changes (family_id, seq, change_id, hlc, author_id, device_id, record_keys, payload) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        ).use { insert ->
            var added = 0
            for (change in changes) {
                val old = known[change.id]
                if (old != null) {
                    // Тот же номер — та же правка (повтор). Другая метка — это уже не повтор: так быть не должно.
                    if (old.second != change.hlc) throw Errors.conflict("Изменение ${change.id} уже есть с другой меткой")
                    accepted += Accepted(change.id, old.first)
                    continue
                }
                head += 1
                known[change.id] = head to change.hlc
                insert.setLong(1, family)
                insert.setLong(2, head)
                insert.setLong(3, change.id)
                insert.setString(4, change.hlc)
                insert.setLong(5, author)
                insert.setObject(6, device, Types.BIGINT)
                insert.setArray(7, c.createArrayOf("text", change.keys.toTypedArray()))
                insert.setString(8, change.payload)
                insert.addBatch()
                added++
                accepted += Accepted(change.id, head)
            }
            if (added > 0) {
                insert.executeBatch()
                c.update("UPDATE families SET head = ? WHERE id = ?", head, family)
            }
        }
        return PushResponse(accepted, head)
    }

    /**
     * Изменения семьи после номера [since], по порядку: не больше [limit] штук и примерно [maxBytes]
     * содержимого (хотя бы одно). Читать в транзакции REPEATABLE READ — тогда номер [PullResponse.head]
     * и изменения из одного и того же момента.
     */
    fun pull(c: Connection, family: Long, since: Long, limit: Int, maxBytes: Long = PULL_BYTES): PullResponse {
        val head = head(c, family)
        val out = ArrayList<StoredChange>()
        var bytes = 0L
        var cut = false
        c.query(
            """
            SELECT seq, change_id, hlc, record_keys, payload, author_id, device_id, received_at
            FROM changes WHERE family_id = ? AND seq > ? ORDER BY seq LIMIT ?
            """.trimIndent(),
            family, since, limit,
        ) { rs ->
            if (cut) return@query
            val change = rs.toStored()
            val size = change.payload.length.toLong() + change.keys.sumOf { it.length + 3 }
            if (out.isNotEmpty() && bytes + size > maxBytes) {
                cut = true
                return@query
            }
            bytes += size
            out += change
        }
        val last = out.lastOrNull()?.seq ?: since
        return PullResponse(out, head, more = last < head)
    }

    fun head(c: Connection, family: Long): Long =
        c.queryOne("SELECT head FROM families WHERE id = ?", family) { it.getLong(1) } ?: throw Errors.noFamily()

    private fun ResultSet.toStored(): StoredChange {
        @Suppress("UNCHECKED_CAST")
        val keys = (getArray("record_keys").array as Array<String>).toList()
        return StoredChange(
            seq = getLong("seq"),
            id = getLong("change_id"),
            hlc = getString("hlc"),
            keys = keys,
            payload = getString("payload"),
            author = longOrNull("author_id"),
            device = longOrNull("device_id"),
            at = getObject("received_at", OffsetDateTime::class.java).toInstant().toString(),
        )
    }

    companion object {
        /** Сколько изменений за раз можно отправить. */
        const val MAX_PUSH = 1_000

        /** Сколько изменений за раз можно забрать (по умолчанию — [DEFAULT_PULL]). */
        const val MAX_PULL = 1_000
        const val DEFAULT_PULL = 500

        /** Примерный предел содержимого в одном ответе на «забрать». */
        const val PULL_BYTES = 4L * 1024 * 1024

        /** Пределы одного изменения: правка текстом и ключи записей (первая выгрузка бюджета семьи — самая большая). */
        const val MAX_PAYLOAD = 4 * 1024 * 1024
        const val MAX_KEYS = 50_000
        const val MAX_KEY_LENGTH = 200

        /** Тело запроса «отдать» целиком. */
        const val MAX_PUSH_BYTES = 16L * 1024 * 1024

        /**
         * Проверка изменений до записи: номер, метка (её текст — тот же, что выдаёт ядро), ключи, содержимое.
         * Одинаковые номера в одной пачке — одно изменение (если метки совпадают).
         */
        fun validate(request: PushRequest): List<OutgoingChange> {
            if (request.changes.size > MAX_PUSH) throw Errors.badRequest("За раз — не больше $MAX_PUSH изменений")
            val seen = HashMap<Long, String>()
            val out = ArrayList<OutgoingChange>(request.changes.size)
            for (ch in request.changes) {
                if (ch.id <= 0) throw Errors.badRequest("Неверный номер изменения ${ch.id}")
                val hlc = runCatching { Hlc.parse(ch.hlc) }.getOrNull()
                if (hlc == null || hlc.encode() != ch.hlc) throw Errors.badRequest("Неверная метка изменения ${ch.id}")
                if (ch.keys.isEmpty() || ch.keys.size > MAX_KEYS) throw Errors.badRequest("У изменения ${ch.id} неверный список записей")
                if (ch.keys.any { it.isEmpty() || it.length > MAX_KEY_LENGTH }) throw Errors.badRequest("У изменения ${ch.id} неверный ключ записи")
                if (ch.payload.isEmpty() || ch.payload.length > MAX_PAYLOAD) throw Errors.badRequest("Изменение ${ch.id} пустое или слишком большое")
                val previous = seen.put(ch.id, ch.hlc)
                if (previous != null) {
                    if (previous != ch.hlc) throw Errors.badRequest("Номер изменения ${ch.id} повторяется с другой меткой")
                    continue
                }
                out += ch
            }
            return out
        }
    }
}
