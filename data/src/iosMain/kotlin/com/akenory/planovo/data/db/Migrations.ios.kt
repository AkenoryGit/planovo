package com.akenory.planovo.data.db

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

// iPhone: переходы между версиями схемы. База на iPhone началась со схемы 4 (шаг 12.2), поэтому переходы — с 4 → 5.
// SQL — общий с Android ([SchemaChanges]); у Android переходы на SupportSQLiteDatabase, здесь — на SQLiteConnection.

/** 4 → 5 (0.12, «Цели»): долги и подушка. */
private object Migration4To5 : Migration(4, 5) {
    override fun migrate(connection: SQLiteConnection) {
        SchemaChanges.TO_5.forEach { connection.execSQL(it) }
    }
}

/** 5 → 6 («Путь» и «Кредиты»): ранг, движения подушки, договор кредита. */
private object Migration5To6 : Migration(5, 6) {
    override fun migrate(connection: SQLiteConnection) {
        SchemaChanges.TO_6.forEach { connection.execSQL(it) }
    }
}

/** 6 → 7 (0.14.2): «Запас» у регулярной. */
private object Migration6To7 : Migration(6, 7) {
    override fun migrate(connection: SQLiteConnection) {
        SchemaChanges.TO_7.forEach { connection.execSQL(it) }
    }
}

/** Переходы iPhone: 4 → 5… */
val PlanovoDatabase.Companion.IOS_MIGRATIONS: Array<Migration> get() = arrayOf(Migration4To5, Migration5To6, Migration6To7)
