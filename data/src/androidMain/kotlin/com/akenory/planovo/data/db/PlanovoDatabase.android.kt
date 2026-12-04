package com.akenory.planovo.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Android: открыть базу Planovo и переходы между версиями схемы (схемы 1–3 были только на Android,
// переходы написаны на SupportSQLiteDatabase — API Android). Объявлены расширениями PlanovoDatabase.Companion,
// поэтому пишутся как раньше: PlanovoDatabase.MIGRATIONS, PlanovoDatabase.open(context).

/**
 * 1 → 2 (версия приложения 0.2): порог крупной операции по умолчанию стал 5 000 ₽, как в ТЗ 5.1.
 * Структура таблиц та же. Меняется только старое значение по умолчанию (10 000 ₽):
 * в 0.1 настроек не было, значит, его никто не выбирал сам.
 */
private object Migration1To2 : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE account SET largeOperation = 500000 WHERE largeOperation = 1000000")
    }
}

/**
 * 2 → 3 (шаг 9.2 ТЗ «Planovo для двоих»): журнал изменений, метки записей и часы — новые таблицы.
 * Данные бюджета не меняются; журнал начинается пустым.
 */
private object Migration2To3 : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `journal` (`id` INTEGER NOT NULL, `hlc` TEXT NOT NULL, `author` INTEGER NOT NULL, " +
                "`recordKeys` TEXT NOT NULL, `payload` TEXT NOT NULL, `pending` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_hlc` ON `journal` (`hlc`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_pending` ON `journal` (`pending`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `record_meta` (`recordKey` TEXT NOT NULL, `hlc` TEXT NOT NULL, `author` INTEGER NOT NULL, " +
                "`createdBy` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `lastValue` TEXT, `clearedAt` TEXT, PRIMARY KEY(`recordKey`))",
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS `sync_state` (`id` INTEGER NOT NULL, `hlc` TEXT NOT NULL, PRIMARY KEY(`id`))")
    }
}

/**
 * 3 → 4 (шаг 11.1, версия 0.10): семья в состоянии обмена — номер семьи, человек и место в журнале семьи.
 * Без семьи всё как раньше: null, null, 0.
 */
private object Migration3To4 : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `sync_state` ADD COLUMN `familyId` INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE `sync_state` ADD COLUMN `userId` INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE `sync_state` ADD COLUMN `cursor` INTEGER NOT NULL DEFAULT 0")
    }
}

/** 4 → 5 (0.12, «Цели»): долги и подушка; SQL общий с iPhone — [SchemaChanges.TO_5]. */
private object Migration4To5 : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        SchemaChanges.TO_5.forEach(db::execSQL)
    }
}

/** 5 → 6 («Путь» и «Кредиты»): ранг, движения подушки, договор кредита; SQL общий — [SchemaChanges.TO_6]. */
private object Migration5To6 : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        SchemaChanges.TO_6.forEach(db::execSQL)
    }
}

/** 6 → 7 (0.14.2): «Запас» у регулярной; SQL общий — [SchemaChanges.TO_7]. */
private object Migration6To7 : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        SchemaChanges.TO_7.forEach(db::execSQL)
    }
}

val PlanovoDatabase.Companion.MIGRATION_1_2: Migration get() = Migration1To2
val PlanovoDatabase.Companion.MIGRATION_2_3: Migration get() = Migration2To3
val PlanovoDatabase.Companion.MIGRATION_3_4: Migration get() = Migration3To4
val PlanovoDatabase.Companion.MIGRATION_4_5: Migration get() = Migration4To5
val PlanovoDatabase.Companion.MIGRATION_5_6: Migration get() = Migration5To6
val PlanovoDatabase.Companion.MIGRATION_6_7: Migration get() = Migration6To7

/** Переходы между версиями схемы: 1 → 2, 2 → 3… */
val PlanovoDatabase.Companion.MIGRATIONS: Array<Migration> get() = arrayOf(Migration1To2, Migration2To3, Migration3To4, Migration4To5, Migration5To6, Migration6To7)

fun PlanovoDatabase.Companion.open(context: Context): PlanovoDatabase =
    Room.databaseBuilder(context.applicationContext, PlanovoDatabase::class.java, NAME)
        .addMigrations(*MIGRATIONS)
        .build()
