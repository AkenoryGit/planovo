package com.akenory.planovo.data.db

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map

// Запросы DAO внутри блока идут тем же соединением записи (Room держит его в контексте корутины).
internal actual suspend fun <R> PlanovoDatabase.transaction(block: suspend () -> R): R =
    useWriterConnection { transactor -> transactor.immediateTransaction { block() } }

internal actual fun PlanovoDatabase.changes(tables: Array<String>): Flow<Unit> =
    invalidationTracker.createFlow(*tables).map { }.conflate()

internal actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.IO
