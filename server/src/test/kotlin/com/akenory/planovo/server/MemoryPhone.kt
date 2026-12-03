package com.akenory.planovo.server

import com.akenory.planovo.client.PlanovoApi
import com.akenory.planovo.client.Syncer
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.sync.EMPTY_BUDGET
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.SyncStore
import com.akenory.planovo.core.sync.Version
import com.akenory.planovo.core.sync.fromJournal
import com.akenory.planovo.core.sync.merge
import com.akenory.planovo.core.sync.only
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.repair
import com.akenory.planovo.core.sync.snapshot
import com.akenory.planovo.core.sync.snapshotKeys
import com.akenory.planovo.core.sync.toEntry
import com.akenory.planovo.core.sync.toOutgoing
import com.akenory.planovo.core.wire.StoredChange
import io.ktor.client.HttpClient
import kotlin.random.Random

/**
 * Телефон в памяти — как база приложения (`BudgetRepository`), только без Android: бюджет, метки записей,
 * гибридные часы, правки «к отправке», место в журнале семьи. Обменивается настоящим клиентом
 * ([Syncer] + [PlanovoApi]) с настоящим сервером — так сквозные тесты проверяют и сервер, и клиент.
 */
class MemoryPhone(val node: Long, start: Budget? = null, now: () -> Long) : SyncStore {
    var budget: Budget = start ?: EMPTY_BUDGET
    val versions = HashMap<String, Version>()
    val clock = HlcClock(node, now = now)
    val outbox = mutableListOf<JournalEntry>()
    private val mine = HashSet<Long>()
    var cursor = 0L
    var lastInverse: Change? = null

    /** Иногда «теряет» ответ сервера на отправку: правки уже на сервере, а телефон отправляет их снова. */
    var loseAnswers: Random? = null

    /** Для итога тестов: сколько правок отправлено повторно и сколько раз понадобилась починка. */
    var resent = 0
    var repairs = 0

    /** Своя правка, как в приложении: журнал, метки записей, «Отменить»; потом — проверка целостности. */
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
        add(JournalEntry(Ids.next(), hlc, node, records.keys.toList(), change))
        if (remember) budget.repair(versions).takeUnless { it.isEmpty }?.let {
            repairs++
            edit(it, remember = false)
        }
    }

    /** «Создать семью из своих данных»: весь бюджет — одной правкой, первой в журнале семьи. */
    fun startFamily() {
        val hlc = clock.tick()
        val keys = budget.snapshotKeys()
        keys.forEach { versions[it] = Version(hlc) }
        add(JournalEntry(Ids.next(), hlc, node, keys, budget.snapshot()))
    }

    /** Новый телефон в семье: бюджет — из всего журнала семьи, свои прежние данные не смешиваются. */
    fun join(journal: List<StoredChange>) {
        val entries = journal.map { it.toEntry() }
        entries.forEach { clock.receive(it.hlc) }
        val result = fromJournal(entries)
        budget = result.budget
        versions.clear()
        versions.putAll(result.versions)
        outbox.clear()
        cursor = journal.lastOrNull()?.seq ?: 0
        edit(result.repair, remember = false)
    }

    /** Обменяться с сервером настоящим клиентом; [pullLimit] — размер порций приёма. */
    suspend fun sync(http: HttpClient, token: String, pullLimit: Int = PlanovoApi.PULL_LIMIT) =
        Syncer(api(http, token), this, pullLimit).sync()

    private fun add(entry: JournalEntry) {
        outbox += entry
        mine += entry.id
    }

    override suspend fun pending(limit: Int) = outbox.take(limit).map { it.toOutgoing() }

    override suspend fun sent(ids: List<Long>) {
        if (loseAnswers?.nextInt(5) == 0) {
            resent += ids.size
            return
        }
        val done = ids.toSet()
        outbox.removeAll { it.id in done }
    }

    override suspend fun cursor() = cursor

    override suspend fun receive(changes: List<StoredChange>, cursor: Long) {
        val entries = changes.filter { it.id !in mine }.map { it.toEntry() }
        if (entries.isNotEmpty()) {
            entries.forEach { clock.receive(it.hlc) }
            val result = budget.merge(entries, versions)
            budget = result.budget
            versions.putAll(result.versions)
            if (!result.repair.isEmpty) repairs++
            edit(result.repair, remember = false)
        }
        this.cursor = cursor
    }

    companion object {
        /** Клиент сервера в тестах: тот же, что в приложении, поверх клиента тестового сервера. */
        fun api(http: HttpClient, token: String?): PlanovoApi = PlanovoApi(http, "http://localhost", ANDROID) { token }
    }
}
