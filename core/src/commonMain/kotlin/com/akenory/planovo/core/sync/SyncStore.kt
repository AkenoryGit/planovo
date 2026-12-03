package com.akenory.planovo.core.sync

import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.wire.OutgoingChange
import com.akenory.planovo.core.wire.StoredChange

/** Семья, в которой этот телефон: номер семьи и человека на сервере (`userId` — автор правок в журнале семьи). */
data class FamilyLink(val familyId: Long, val userId: Long)

/**
 * Телефон глазами обмена с сервером (шаг 11.1): что отправить и куда записать принятое. Реализации —
 * база Room на Android (`BudgetRepository`), потом — база iPhone; в тестах — бюджет в памяти.
 * Сам обмен (отдать, забрать порциями) — `Syncer` в модуле `client`, один на все телефоны.
 */
interface SyncStore {
    /** Правки, которые ждут отправки, — старые первыми, не больше [limit]. */
    suspend fun pending(limit: Int): List<OutgoingChange>

    /** Сервер принял правки [ids] — больше их не отправлять. */
    suspend fun sent(ids: List<Long>)

    /** Место в журнале семьи: всё до этого номера уже забрано. */
    suspend fun cursor(): Long

    /**
     * Принять порцию журнала семьи (свои правки в ней — пропустить) и запомнить место [cursor] — одной
     * транзакцией: оборвалось посередине — порция придёт снова целиком.
     */
    suspend fun receive(changes: List<StoredChange>, cursor: Long)
}

/** Своя правка — для отправки на сервер. */
fun JournalEntry.toOutgoing(): OutgoingChange = OutgoingChange(id, hlc.encode(), keys, ChangeCodec.encode(change))

/** Правка из журнала семьи. Автор — человек (а не телефон); удалённый участник — 0. */
fun StoredChange.toEntry(): JournalEntry = JournalEntry(id, Hlc.parse(hlc), author ?: 0, keys, ChangeCodec.decode(payload))
