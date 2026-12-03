package com.akenory.planovo.core

import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.Version
import com.akenory.planovo.core.sync.merge
import com.akenory.planovo.core.sync.only
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.repair

// Телефоны и сервер для тестов слияния (шаг 9.3): то же, что будут делать база и сервер.

/** Сервер: журнал всех правок по порядку прихода — он ничего не разбирает, только хранит и раздаёт. */
class TestServer {
    val log = mutableListOf<JournalEntry>()
}

/** Телефон: бюджет, метки записей, гибридные часы (время телефона — [now]) и журнал «к отправке». */
class TestPhone(val node: Long, start: Budget, now: () -> Long) {
    var budget = start
    val versions = HashMap<String, Version>()
    val clock = HlcClock(node, now = now)
    val outbox = mutableListOf<JournalEntry>()
    var cursor = 0
    /** Обратная правка последней своей — для «Отменить». */
    var lastInverse: Change? = null

    /** Своя правка: как в базе — метка часов, метки записей, запись в журнал «к отправке». */
    fun edit(change: Change, remember: Boolean = true) {
        if (change.isEmpty) return
        val records = change.records(budget)
        val inverse = budget.inverse(change)
        budget = budget.apply(change)
        if (remember) lastInverse = inverse
        if (records.isEmpty()) return
        val hlc = clock.tick()
        for ((key, deleted) in records) {
            val last = if (deleted) inverse.only(setOf(key)).takeUnless { it.isEmpty } else null
            val cleared = if (deleted && RecordKey.isRule(key)) hlc else versions[key]?.clearedAt
            versions[key] = Version(hlc, deleted, last, cleared)
        }
        // Правка уходит текстом — как на настоящий сервер.
        val wire = ChangeCodec.decode(ChangeCodec.encode(change))
        outbox += JournalEntry(Ids.next(), hlc, node, records.keys.toList(), wire)
        // «Отменить» после обмена может вернуть операцию в статью, которую уже удалили на другом
        // телефоне, — проверка целостности и после своих правок.
        if (remember) budget.repair(versions).takeUnless { it.isEmpty }?.let { edit(it, remember = false) }
    }

    /** Принять чужие правки: часы — вперёд, слияние, починка — своей правкой. */
    fun receive(entries: List<JournalEntry>) {
        if (entries.isEmpty()) return
        entries.forEach { clock.receive(it.hlc) }
        val result = budget.merge(entries, versions)
        budget = result.budget
        versions.putAll(result.versions)
        edit(result.repair, remember = false)
    }

    /** Отдать своё, забрать чужое с места, где остановились. Возвращает, было ли новое. */
    fun sync(server: TestServer): Boolean {
        val sent = outbox.isNotEmpty()
        server.log += outbox
        outbox.clear()
        val incoming = server.log.subList(cursor, server.log.size).filter { it.author != node }
        cursor = server.log.size
        receive(incoming)
        return sent || incoming.isNotEmpty()
    }
}
