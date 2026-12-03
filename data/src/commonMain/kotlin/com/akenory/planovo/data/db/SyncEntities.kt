package com.akenory.planovo.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Таблицы журнала изменений (схема 3, шаг 9.2 ТЗ «Planovo для двоих»).
// Метки гибридных часов — текстом (Hlc.encode): так они сортируются в базе так же, как сравниваются.

/**
 * Запись журнала: одна правка. [recordKeys] — ключи записей через перевод строки, [payload] — правка
 * текстом (ChangeCodec). [pending] — ждёт отправки на сервер; без синхронизации всегда false: тогда
 * журнал — просто история правок, и самые старые записи сверх лимита удаляются.
 */
@Entity(tableName = "journal", indices = [Index("hlc"), Index("pending")])
data class JournalEntity(
    @PrimaryKey val id: Long,
    val hlc: String,
    val author: Long,
    val recordKeys: String,
    val payload: String,
    val pending: Boolean,
    val createdAt: Long,
)

/**
 * Последняя правка каждой записи: метка, кто правил, кто создал и удалена ли. Удалённая запись
 * остаётся здесь отметкой — чтобы удаление дошло до другого телефона и не «воскресло» из старой правки,
 * а [lastValue] — её последний вид (правка текстом с одной этой записью): если на другом телефоне
 * в это время на удалённую статью внесли трату, статью есть из чего вернуть (шаг 9.3).
 * [clearedAt] — у регулярной: метка последнего удаления; отметки вхождений, сделанные раньше, не возвращаются.
 */
@Entity(tableName = "record_meta")
data class RecordMetaEntity(
    @PrimaryKey val recordKey: String,
    val hlc: String,
    val author: Long,
    val createdBy: Long,
    val deleted: Boolean,
    val lastValue: String?,
    val clearedAt: String?,
)

/**
 * Состояние обмена — одна строка с id = 1: последняя выданная метка часов (после перезапуска метки растут дальше);
 * в семье (схема 4, шаг 11.1) — номер семьи [familyId], человек [userId] (автор своих правок вместо номера
 * телефона) и место в журнале семьи [cursor]: всё до этого номера уже принято. Без семьи — null, null, 0.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = 1,
    val hlc: String,
    @ColumnInfo(defaultValue = "NULL") val familyId: Long? = null,
    @ColumnInfo(defaultValue = "NULL") val userId: Long? = null,
    @ColumnInfo(defaultValue = "0") val cursor: Long = 0,
)
