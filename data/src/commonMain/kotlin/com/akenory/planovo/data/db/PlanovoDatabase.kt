package com.akenory.planovo.data.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor

/**
 * База Planovo на телефоне.
 *
 * Одна и та же на Android и iPhone (Room для Kotlin Multiplatform, шаг 12.2); на Android — SQLite системы,
 * на iPhone — SQLite в составе приложения (BundledSQLiteDriver). Открывает базу платформа: на Android —
 * `PlanovoDatabase.open(context)` с переходами `MIGRATIONS`, на iPhone — `IosData`.
 *
 * Как менять структуру (ТЗ 9, 10): поднять [VERSION] и `version` в аннотации, добавить переход
 * в `MIGRATIONS` (androidMain) и тест в MigrationTest; новая схема сама появится в data/schemas — её коммитим.
 * На iPhone база началась со схемы 4: его переходы — с 4 → 5 (`IOS_MIGRATIONS` в iosMain), SQL у Android
 * и iPhone общий ([SchemaChanges]).
 * Разрушающих переходов нет: если перехода не хватает, приложение лучше упадёт, чем сотрёт данные.
 * Перед каждым переходом делается копия файла базы (на Android — `DatabaseBackup`).
 */
@Database(
    entities = [
        AccountEntity::class,
        SectionEntity::class,
        CategoryEntity::class,
        RuleEntity::class,
        OccurrenceEditEntity::class,
        PurchaseEntity::class,
        OneOffEntity::class,
        AdjustmentEntity::class,
        EarnerEntity::class,
        EarnerMonthlyEntity::class,
        EarnerDailyEntity::class,
        CalendarDayEntity::class,
        DebtEntity::class,
        CushionMoveEntity::class,
        JournalEntity::class,
        RecordMetaEntity::class,
        SyncStateEntity::class,
    ],
    version = 7,
    exportSchema = true,
)
@ConstructedBy(PlanovoDatabaseConstructor::class)
abstract class PlanovoDatabase : RoomDatabase() {
    abstract fun budgetDao(): BudgetDao

    abstract fun syncDao(): SyncDao

    companion object {
        const val NAME = "planovo.db"

        /** Текущая версия схемы — та же, что в аннотации @Database. */
        const val VERSION = 7

        /** Таблицы бюджета — за ними следит поток данных бюджета (журнал — не бюджет, за ним не следит). */
        val TABLES = arrayOf(
            "account", "sections", "categories", "rules", "occurrence_edits", "purchases",
            "one_offs", "adjustments", "earners", "earner_monthly", "earner_daily", "calendar_days", "debts",
            "cushion_moves",
        )
    }
}

/** Конструктор базы для Kotlin Multiplatform: его `actual` пишет Room (KSP) для каждой платформы. */
@Suppress("NO_ACTUAL_FOR_EXPECT", "KotlinNoActualForExpect")
expect object PlanovoDatabaseConstructor : RoomDatabaseConstructor<PlanovoDatabase> {
    override fun initialize(): PlanovoDatabase
}

/**
 * SQL переходов, общий для Android и iPhone: переходы Room на двух платформах пишутся по-разному
 * (SupportSQLiteDatabase и SQLiteConnection), а команды — одни.
 */
object SchemaChanges {
    /**
     * 4 → 5 (0.12, «Цели»): таблица долгов и подушка в строке счёта. Данные бюджета не меняются:
     * долгов нет, подушка — 0.
     */
    val TO_5 = listOf(
        "CREATE TABLE IF NOT EXISTS `debts` (`id` INTEGER NOT NULL, `categoryId` INTEGER NOT NULL, `balance` INTEGER NOT NULL, " +
            "`date` TEXT NOT NULL, `rate` INTEGER, `kind` TEXT NOT NULL, `startBalance` INTEGER NOT NULL, `startDate` TEXT NOT NULL, " +
            "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
            "FOREIGN KEY(`categoryId`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
        "CREATE INDEX IF NOT EXISTS `index_debts_categoryId` ON `debts` (`categoryId`)",
        "ALTER TABLE `account` ADD COLUMN `cushion` INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE `account` ADD COLUMN `cushionDate` TEXT DEFAULT NULL",
    )

    /**
     * 5 → 6 («Путь» и «Кредиты»): ранг в строке счёта, движения подушки, договор кредита, свои нормы подушки (прежние 100 тыс. и 1,1 млн). Остальное не меняется:
     * ранг 0, движений нет, договор пустой.
     */
    val TO_6 = listOf(
        "ALTER TABLE `account` ADD COLUMN `rank` INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE `account` ADD COLUMN `rankDate` TEXT DEFAULT NULL",
        "ALTER TABLE `account` ADD COLUMN `coolingDays` INTEGER NOT NULL DEFAULT 7",
        "ALTER TABLE `account` ADD COLUMN `cushionOne` INTEGER DEFAULT NULL",
        "ALTER TABLE `account` ADD COLUMN `cushionThree` INTEGER DEFAULT NULL",
        // До этапа 20 нормы подушки были одни на всех (100 тыс. и 1,1 млн) — у прежних бюджетов они остаются своими.
        "UPDATE `account` SET `cushionOne` = 10000000, `cushionThree` = 110000000",
        "CREATE TABLE IF NOT EXISTS `cushion_moves` (`id` INTEGER NOT NULL, `date` TEXT NOT NULL, `amount` INTEGER NOT NULL, " +
            "`reason` TEXT, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "ALTER TABLE `debts` ADD COLUMN `amount` INTEGER DEFAULT NULL",
        "ALTER TABLE `debts` ADD COLUMN `issued` TEXT DEFAULT NULL",
        "ALTER TABLE `debts` ADD COLUMN `months` INTEGER DEFAULT NULL",
        "ALTER TABLE `debts` ADD COLUMN `payment` INTEGER DEFAULT NULL",
    )

    /** 6 → 7 (0.14.2): «Запас» у регулярной. У прежних — выключен. */
    val TO_7 = listOf(
        "ALTER TABLE `rules` ADD COLUMN `reserve` INTEGER NOT NULL DEFAULT 0",
    )
}
