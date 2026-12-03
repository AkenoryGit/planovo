package com.akenory.planovo.data

import com.akenory.planovo.core.sync.FamilyLink
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.SyncStore
import com.akenory.planovo.core.sync.Version
import com.akenory.planovo.core.sync.diffTo
import com.akenory.planovo.core.sync.fromJournal
import com.akenory.planovo.core.sync.merge
import com.akenory.planovo.core.sync.PartnerSpend
import com.akenory.planovo.core.sync.only
import com.akenory.planovo.core.sync.partnerSpends
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.snapshot
import com.akenory.planovo.core.sync.snapshotKeys
import com.akenory.planovo.core.sync.toEntry
import com.akenory.planovo.core.wire.OutgoingChange
import com.akenory.planovo.core.wire.StoredChange
import com.akenory.planovo.data.db.JournalEntity
import com.akenory.planovo.data.db.PlanovoDatabase
import com.akenory.planovo.data.db.RecordMetaEntity
import com.akenory.planovo.data.db.SyncStateEntity
import com.akenory.planovo.data.db.changes
import com.akenory.planovo.data.db.ioDispatcher
import com.akenory.planovo.data.db.transaction
import com.akenory.planovo.data.db.toBudget
import com.akenory.planovo.data.db.toRows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlin.random.Random

/**
 * Единственный путь к данным бюджета (ТЗ 10: «один источник правды»).
 * Экраны подписаны на [budget] и [forecast]: любая правка в базе → новый бюджет → пересчёт в ядре.
 *
 * Каждая правка той же транзакцией попадает в журнал изменений с меткой гибридных часов и автором
 * (шаг 9.2 ТЗ «Planovo для двоих»). Без семьи журнал — история правок (хранятся последние [historyLimit]),
 * автор — этот телефон [device]. В семье (шаг 11.1) автор — человек, правки ждут отправки, а чужие
 * принимаются слиянием ядра ([receive]) — это [SyncStore] для обмена с сервером.
 */
class BudgetRepository internal constructor(
    private val db: PlanovoDatabase,
    private val device: () -> Long = randomDevice(),
    private val historyLimit: Int = HISTORY_LIMIT,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : SyncStore {
    private val dao = db.budgetDao()
    private val sync = db.syncDao()

    /** Данные бюджета; null — данных ещё нет (первый запуск). Новое значение — после каждой правки. */
    val budget: Flow<Budget?> = db.changes(PlanovoDatabase.TABLES)
        .map { dao.load()?.toBudget() }
        .distinctUntilChanged()
        .flowOn(ioDispatcher)

    /**
     * Прогноз на каждый день горизонта; null — данных нет.
     * Пересчитывается целиком при каждой правке и при смене даты [today] (ТЗ 4.4).
     */
    fun forecast(today: Flow<LocalDate>): Flow<Forecast?> =
        combine(budget, today.distinctUntilChanged()) { b, t -> b to t }
            .conflate()
            .map { (b, t) -> b?.let { Forecast(it, t) } }
            .flowOn(Dispatchers.Default)

    /** Текущие данные одним снимком; null — данных нет. */
    suspend fun load(): Budget? = dao.load()?.toBudget()

    suspend fun hasData(): Boolean = dao.account() != null

    /** Когда последний раз что-то вносили или отмечали (миллисекунды); null — ни разу (для «Внесите траты»). */
    suspend fun lastEditedAt(): Long? = dao.lastEditedAt()

    /**
     * Записать правку одной транзакцией (ТЗ 6: «отмена вместо вопросов»).
     * Возвращает обратную правку: её [apply] отменяет эту (а она — снова повторяет).
     */
    suspend fun apply(change: Change): Change {
        if (change.isEmpty) return change
        return db.transaction { applyInTransaction(change) }
    }

    private suspend fun applyInTransaction(change: Change): Change {
        val rows = dao.load() ?: throw IllegalStateException("Данных ещё нет — править нечего")
        val before = rows.toBudget()
        val inverse = before.inverse(change)
        dao.writeChange(change.toRows(now(), rows))
        record(change, before, inverse)
        return inverse
    }

    /**
     * Заменить все данные (импорт, восстановление копии, «Начать с нуля») одной транзакцией.
     * Без семьи история правок начинается заново: прежние правки относятся к прежним данным.
     * В семье замена — обычная правка «было → стало» ([diffTo]): она уходит на другие телефоны семьи,
     * а журнал и метки записей остаются — иначе этот телефон перестал бы сходиться с семьёй.
     */
    suspend fun replaceAll(budget: Budget) {
        db.transaction {
            val current = if (sync.state()?.familyId != null) dao.load()?.toBudget() else null
            if (current != null) {
                applyInTransaction(current.diffTo(budget))
            } else {
                dao.replaceAll(budget.toRows(now()))
                sync.clearJournal()
                sync.clearMeta()
            }
        }
    }

    // ——— Семья (шаг 11.1 ТЗ «Planovo для двоих») ———

    /** В какой семье этот телефон; null — без семьи (всё как до синхронизации). */
    suspend fun family(): FamilyLink? = sync.state()?.link()

    /** То же потоком: меняется при создании семьи, входе в неё и выходе. */
    val familyFlow: Flow<FamilyLink?> = db.changes(arrayOf("sync_state"))
        .map { sync.state()?.link() }
        .distinctUntilChanged()
        .flowOn(ioDispatcher)

    /** Сколько своих правок ждут отправки (в семье); без семьи — 0. */
    val pendingFlow: Flow<Int> = db.changes(arrayOf("journal"))
        .map { sync.pendingCount() }
        .distinctUntilChanged()
        .flowOn(ioDispatcher)

    /**
     * «Создать семью из своих данных»: данные этого телефона становятся данными семьи [familyId].
     * Весь бюджет — одной правкой «к отправке» (снимок, первой записью журнала семьи); у каждой записи —
     * его метка, автор — человек [userId]. Данные не меняются; другие телефоны увидят их после отправки.
     */
    suspend fun startFamily(familyId: Long, userId: Long) {
        db.transaction {
            val budget = dao.load()?.toBudget() ?: throw IllegalStateException("Данных ещё нет — семью создать не из чего")
            val state = sync.state()
            val hlc = HlcClock(device.invoke(), state?.hlc?.let(Hlc::parse) ?: Hlc.ZERO, now).tick().encode()
            val keys = budget.snapshotKeys()
            val known = sync.meta(keys).associateBy { it.recordKey }
            sync.upsertMeta(keys.map { RecordMetaEntity(it, hlc, userId, known[it]?.createdBy ?: userId, false, null, known[it]?.clearedAt) })
            sync.insertJournal(
                JournalEntity(Ids.next(), hlc, userId, keys.joinToString("\n"), ChangeCodec.encode(budget.snapshot()), pending = true, createdAt = now()),
            )
            sync.saveState(SyncStateEntity(hlc = hlc, familyId = familyId, userId = userId, cursor = 0))
        }
    }

    /**
     * Данные семьи на этот телефон (вход по приглашению, второй телефон, переустановка): бюджет собирается
     * ядром из всего журнала семьи [journal] и заменяет данные телефона одной транзакцией. Свои прежние
     * данные с семейными не смешиваются — копию перед этим делает [com.akenory.planovo.data.backup.Backups].
     * В журнале нет данных (семья пустая) — [IllegalStateException], на телефоне ничего не меняется.
     */
    suspend fun joinFamily(familyId: Long, userId: Long, journal: List<StoredChange>) {
        val entries = journal.map { it.toEntry() }
        val result = withContext(Dispatchers.Default) { fromJournal(entries) }
        db.transaction {
            val clock = HlcClock(device.invoke(), sync.state()?.hlc?.let(Hlc::parse) ?: Hlc.ZERO, now)
            entries.forEach { clock.receive(it.hlc) }
            // Починка — своей правкой ниже; в базу сразу пишем бюджет уже с ней (связи проверяются сразу).
            dao.replaceAll(result.budget.apply(result.repair).toRows(now()))
            sync.clearJournal()
            sync.clearMeta()
            writeVersions(result.versions, entries, emptyMap())
            sync.insertJournalIgnoring(entries.map { it.toRow() })
            sync.saveState(SyncStateEntity(hlc = clock.last.encode(), familyId = familyId, userId = userId, cursor = journal.lastOrNull()?.seq ?: 0))
            if (!result.repair.isEmpty) record(result.repair, result.budget, result.budget.inverse(result.repair))
        }
    }

    /**
     * Выйти из семьи на этом телефоне (вышли сами, убрали, семью удалили, аккаунт удалён): данные и история
     * остаются, обмен выключается — дальше как без семьи. Неотправленные правки остаются историей.
     */
    suspend fun leaveFamily() {
        db.transaction {
            val state = sync.state() ?: return@transaction
            if (state.familyId == null) return@transaction
            sync.markAllSent()
            sync.saveState(state.copy(familyId = null, userId = null, cursor = 0))
        }
    }

    // ——— Обмен с сервером ([SyncStore]) ———

    override suspend fun pending(limit: Int): List<OutgoingChange> =
        sync.pending(limit).map { OutgoingChange(it.id, it.hlc, it.recordKeys.split('\n'), it.payload) }

    override suspend fun sent(ids: List<Long>) {
        db.transaction { sync.markSent(ids) }
    }

    override suspend fun cursor(): Long = sync.state()?.cursor ?: 0

    /**
     * Принять порцию журнала семьи одной транзакцией: свои и уже принятые правки пропускаются, чужие
     * сливаются ядром ([merge]: по каждой записи — более поздняя метка), их метки и авторы — в метки
     * записей, сами правки — в историю; починка целостности — своей правкой «к отправке». Место [cursor]
     * запоминается той же транзакцией. Телефон уже вне семьи — ничего не принимаем.
     */
    override suspend fun receive(changes: List<StoredChange>, cursor: Long) {
        val got = db.transaction {
            val state = sync.state() ?: return@transaction null
            if (state.familyId == null) return@transaction null
            val known = sync.knownIds(changes.map { it.id })
            val entries = changes.filter { it.id !in known }.map { it.toEntry() }
            if (entries.isEmpty()) {
                sync.saveState(state.copy(cursor = maxOf(state.cursor, cursor)))
                return@transaction null
            }
            val rows = dao.load() ?: throw IllegalStateException("Данных нет — принимать некуда")
            val before = rows.toBudget()
            val meta = sync.allMeta().associateBy { it.recordKey }
            val clock = HlcClock(device.invoke(), Hlc.parse(state.hlc), now)
            entries.forEach { clock.receive(it.hlc) }
            val result = before.merge(entries, meta.mapValues { it.value.toVersion() })
            // Чужое и починка — в базу вместе: починка возвращает то, на что ещё ссылаются (связи проверяются сразу).
            val total = result.applied + result.repair
            if (!total.isEmpty) dao.writeChange(total.toRows(now(), rows))
            writeVersions(result.versions, entries, meta)
            sync.insertJournalIgnoring(entries.map { it.toRow() })
            sync.saveState(state.copy(hlc = clock.last.encode(), cursor = maxOf(state.cursor, cursor)))
            if (!result.repair.isEmpty) record(result.repair, result.budget, result.budget.inverse(result.repair))
            Received(entries.size, partnerSpends(before, result.budget, entries, me = state.userId ?: 0))
        }
        // Что пришло — для виджетов, «Угрозы» и уведомлений о тратах партнёра: только после записи в базу.
        if (got != null) received.update { it + got }
    }

    private val received = MutableStateFlow<List<Received>>(emptyList())

    /** Что приняли от других телефонов с прошлого вызова (и забыть): сколько правок и новые крупные траты. */
    fun takeReceived(): Received {
        val all = received.getAndUpdate { emptyList() }
        return Received(all.sumOf { it.changes }, all.flatMap { it.spends })
    }

    /** Метки записей после слияния; автор — у правки с той же меткой, иначе прежний. */
    private suspend fun writeVersions(versions: Map<String, Version>, entries: List<JournalEntry>, known: Map<String, RecordMetaEntity>) {
        if (versions.isEmpty()) return
        val authors = entries.associate { it.hlc to it.author }
        sync.upsertMeta(
            versions.map { (key, v) ->
                val old = known[key]
                val author = authors[v.hlc] ?: old?.author ?: 0
                RecordMetaEntity(key, v.hlc.encode(), author, old?.createdBy ?: author, v.deleted, v.lastValue?.let(ChangeCodec::encode), v.clearedAt?.encode())
            },
        )
    }

    private fun JournalEntry.toRow() =
        JournalEntity(id, hlc.encode(), author, keys.joinToString("\n"), ChangeCodec.encode(change), pending = false, createdAt = now())

    /** Номер этого телефона — автор его правок (до входа в семью «я» — это он). */
    fun deviceId(): Long = device.invoke()

    /** Последние правки, новые первыми. */
    suspend fun journal(limit: Int = 100): List<JournalEntry> = sync.journal(limit).map { it.asEntry() }

    /** «История изменений»: [limit] правок старше [before] (null — самые новые), новые первыми. */
    suspend fun history(limit: Int, before: Hlc? = null): List<JournalEntry> =
        (if (before == null) sync.journal(limit) else sync.journalBefore(before.encode(), limit)).map { it.asEntry() }

    private fun JournalEntity.asEntry() =
        JournalEntry(id, Hlc.parse(hlc), author, recordKeys.split('\n'), ChangeCodec.decode(payload))

    /** Последняя правка записи (ключ — [com.akenory.planovo.core.sync.RecordKey]); null — её не правили с версии 0.9. */
    suspend fun version(key: String): RecordVersion? = sync.meta(listOf(key)).singleOrNull()?.let {
        RecordVersion(Hlc.parse(it.hlc), it.author, it.createdBy, it.deleted, it.lastValue?.let(ChangeCodec::decode), it.clearedAt?.let(Hlc::parse))
    }

    /**
     * Запись в журнал: метка часов, автор, ключи записей; у каждой записи — последняя метка и отметка «удалена».
     * В семье автор — человек, правка ждёт отправки; без семьи — автор этот телефон, правка — только история.
     */
    private suspend fun record(change: Change, before: Budget, inverse: Change) {
        val records = change.records(before)
        if (records.isEmpty()) return
        val state = sync.state()
        val inFamily = state?.familyId != null
        val me = state?.userId?.takeIf { inFamily } ?: device.invoke()
        val clock = HlcClock(device.invoke(), state?.hlc?.let(Hlc::parse) ?: Hlc.ZERO, now)
        val hlc = clock.tick().encode()
        sync.saveState(state?.copy(hlc = hlc) ?: SyncStateEntity(hlc = hlc))
        val known = sync.meta(records.keys).associateBy { it.recordKey }
        sync.upsertMeta(
            records.map { (key, deleted) ->
                val last = if (deleted) ChangeCodec.encode(inverse.only(setOf(key))) else null
                val cleared = if (deleted && RecordKey.isRule(key)) hlc else known[key]?.clearedAt
                RecordMetaEntity(key, hlc, me, known[key]?.createdBy ?: me, deleted, last, cleared)
            },
        )
        sync.insertJournal(
            JournalEntity(Ids.next(), hlc, me, records.keys.joinToString("\n"), ChangeCodec.encode(change), pending = inFamily, createdAt = now()),
        )
        if (sync.historyCount() > historyLimit + historyLimit / 10) sync.trimHistory(historyLimit)
    }

    companion object {
        /** Сколько правок помнить без синхронизации — на годы обычного пользования. */
        const val HISTORY_LIMIT = 20_000
    }
}

/**
 * Последняя правка записи: метка, кто правил, кто создал, удалена ли и, если удалена, её последний вид;
 * у регулярной — когда её удаляли последний раз ([com.akenory.planovo.core.sync.Version.clearedAt]).
 */
data class RecordVersion(
    val hlc: Hlc,
    val author: Long,
    val createdBy: Long,
    val deleted: Boolean,
    val lastValue: Change? = null,
    val clearedAt: Hlc? = null,
)

/** Принятое от других телефонов: сколько чужих правок и новые крупные траты других участников. */
data class Received(val changes: Int, val spends: List<PartnerSpend>)

/** Телефон в семье [familyId]; [userId] — человек, автор правок этого телефона. */
private fun SyncStateEntity.link(): FamilyLink? = familyId?.let { FamilyLink(it, userId ?: 0) }

private fun RecordMetaEntity.toVersion() =
    Version(Hlc.parse(hlc), deleted, lastValue?.let(ChangeCodec::decode), clearedAt?.let(Hlc::parse))

/** Случайный номер телефона — для тестов и на случай, если номер не передали. */
private fun randomDevice(): () -> Long {
    val id = Random.nextLong(1, Long.MAX_VALUE)
    return { id }
}
