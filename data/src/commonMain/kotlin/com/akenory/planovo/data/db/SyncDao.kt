package com.akenory.planovo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** Журнал изменений, метки записей и часы (схема 3). Вызывать внутри транзакции правки. */
@Dao
abstract class SyncDao {
    @Query("SELECT * FROM sync_state WHERE id = 1")
    abstract suspend fun state(): SyncStateEntity?

    @Upsert
    abstract suspend fun saveState(row: SyncStateEntity)

    @Query("SELECT * FROM record_meta WHERE recordKey IN (:keys)")
    abstract suspend fun metaChunk(keys: List<String>): List<RecordMetaEntity>

    /** Метки записей [keys]; запрос кусками — у старых SQLite не больше 999 параметров. */
    open suspend fun meta(keys: Collection<String>): List<RecordMetaEntity> =
        keys.chunked(500).flatMap { metaChunk(it) }

    @Upsert
    abstract suspend fun upsertMeta(rows: List<RecordMetaEntity>)

    @Insert
    abstract suspend fun insertJournal(row: JournalEntity)

    /** Чужие правки — в историю; уже записанные (повтор порции) пропускаются. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertJournalIgnoring(rows: List<JournalEntity>)

    /** Правки, которые ждут отправки (в семье), — старые первыми. */
    @Query("SELECT * FROM journal WHERE pending = 1 ORDER BY hlc ASC LIMIT :limit")
    abstract suspend fun pending(limit: Int): List<JournalEntity>

    @Query("SELECT COUNT(*) FROM journal WHERE pending = 1")
    abstract suspend fun pendingCount(): Int

    @Query("UPDATE journal SET pending = 0 WHERE id IN (:ids)")
    abstract suspend fun markSentChunk(ids: List<Long>)

    /** Сервер принял правки [ids] — больше не ждут отправки (кусками — предел параметров SQLite). */
    open suspend fun markSent(ids: Collection<Long>) = ids.chunked(500).forEach { markSentChunk(it) }

    /** Вышли из семьи: всё, что ждало отправки, остаётся историей. */
    @Query("UPDATE journal SET pending = 0 WHERE pending = 1")
    abstract suspend fun markAllSent()

    @Query("SELECT id FROM journal WHERE id IN (:ids)")
    abstract suspend fun knownIdsChunk(ids: List<Long>): List<Long>

    /** Какие из правок [ids] уже есть в журнале — свои и принятые раньше. */
    open suspend fun knownIds(ids: Collection<Long>): Set<Long> = ids.chunked(500).flatMapTo(HashSet()) { knownIdsChunk(it) }

    /** Метки всех записей — для слияния чужих правок (записей сотни, удалённых — отметками). */
    @Query("SELECT * FROM record_meta")
    abstract suspend fun allMeta(): List<RecordMetaEntity>

    /** Последние записи журнала, новые первыми. */
    @Query("SELECT * FROM journal ORDER BY hlc DESC LIMIT :limit")
    abstract suspend fun journal(limit: Int): List<JournalEntity>

    /** Записи журнала старше метки [before], новые первыми (следующая страница «Истории изменений»). */
    @Query("SELECT * FROM journal WHERE hlc < :before ORDER BY hlc DESC LIMIT :limit")
    abstract suspend fun journalBefore(before: String, limit: Int): List<JournalEntity>

    @Query("SELECT COUNT(*) FROM journal WHERE pending = 0")
    abstract suspend fun historyCount(): Int

    /** Оставить [keep] последних записей истории; ждущие отправки не трогаем. */
    @Query(
        "DELETE FROM journal WHERE pending = 0 AND id NOT IN " +
            "(SELECT id FROM journal WHERE pending = 0 ORDER BY hlc DESC LIMIT :keep)",
    )
    abstract suspend fun trimHistory(keep: Int)

    @Query("DELETE FROM journal")
    abstract suspend fun clearJournal()

    @Query("DELETE FROM record_meta")
    abstract suspend fun clearMeta()
}
