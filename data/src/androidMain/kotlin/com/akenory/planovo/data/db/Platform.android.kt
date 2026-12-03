package com.akenory.planovo.data.db

import androidx.room.InvalidationTracker
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

internal actual suspend fun <R> PlanovoDatabase.transaction(block: suspend () -> R): R = withTransaction { block() }

internal actual fun PlanovoDatabase.changes(tables: Array<String>): Flow<Unit> = callbackFlow {
    val observer = object : InvalidationTracker.Observer(tables) {
        override fun onInvalidated(tables: Set<String>) {
            trySend(Unit)
        }
    }
    invalidationTracker.addObserver(observer)
    trySend(Unit)
    awaitClose { invalidationTracker.removeObserver(observer) }
}.conflate()

internal actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.IO
