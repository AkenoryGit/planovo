package com.akenory.planovo.data.db

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow

// Что у Room на Android и на iPhone (Kotlin Multiplatform) называется по-разному. На Android — как было до
// шага 12.2 (withTransaction, InvalidationTracker.Observer), на iPhone — API драйверов Room (одно соединение
// записи на транзакцию, поток изменений таблиц).

/** Транзакция записи: всё внутри [block] записывается целиком или не записывается вовсе. */
internal expect suspend fun <R> PlanovoDatabase.transaction(block: suspend () -> R): R

/** Сигнал «таблицы изменились»: сразу при подписке и после каждой записи в любую из [tables]. */
internal expect fun PlanovoDatabase.changes(tables: Array<String>): Flow<Unit>

/** Поток для чтения базы и сборки бюджета из строк (Dispatchers.IO; в общем коде его нет). */
internal expect val ioDispatcher: CoroutineDispatcher
