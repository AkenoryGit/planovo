package com.akenory.planovo.data

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.cushionOn
import com.akenory.planovo.core.calc.setContract
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.reachRank
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.edit.takeFromCushion
import com.akenory.planovo.core.edit.updateRule
import com.akenory.planovo.core.model.Cushion
import com.akenory.planovo.core.model.CushionReason
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.PathState
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.data.db.MIGRATIONS
import com.akenory.planovo.data.db.MIGRATION_1_2
import com.akenory.planovo.data.db.MIGRATION_2_3
import com.akenory.planovo.data.db.MIGRATION_3_4
import com.akenory.planovo.data.db.MIGRATION_4_5
import com.akenory.planovo.data.db.MIGRATION_5_6
import com.akenory.planovo.data.db.MIGRATION_6_7
import com.akenory.planovo.data.db.PlanovoDatabase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Тесты миграций (ТЗ 10: «данные старой версии читаются новой»).
 * База создаётся по сохранённой схеме из data/schemas, заполняется как в старой версии
 * и открывается текущей версией приложения со всеми переходами.
 * Новая версия схемы: добавить сюда тест «N → N+1» с данными, характерными для версии N.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MigrationTest {
    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), PlanovoDatabase::class.java)

    @Test
    fun schema1IsReadByCurrentVersion() {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO account (id, startDate, startBalance, creditLimit, horizonMonths, minimum, largeOperation, createdAt, updatedAt) " +
                    "VALUES (1, '2026-10-05', -16898958, 18000000, 24, 0, 1000000, 1, 1)",
            )
            execSQL("INSERT INTO sections (id, name, kind, sortOrder, createdAt, updatedAt) VALUES (1, 'Доходы', 'income', 0, 1, 1)")
            execSQL(
                "INSERT INTO categories (id, sectionId, name, parentId, icon, color, sortOrder, archived, createdAt, updatedAt) " +
                    "VALUES (101, 1, 'Зарплата Паша', NULL, NULL, NULL, 0, 0, 1, 1)",
            )
            execSQL(
                "INSERT INTO rules (id, categoryId, amount, scheduleType, scheduleDay, scheduleWeekdays, scheduleEvery, scheduleMonth, " +
                    "start, endDate, endCount, lastAmount, weekendShift, title, note, createdAt, updatedAt) " +
                    "VALUES (1, 101, 1300000, 'monthly', 25, NULL, NULL, NULL, '2026-10-25', NULL, NULL, NULL, 'none', '', 'аванс', 1, 1)",
            )
            execSQL(
                "INSERT INTO occurrence_edits (ruleId, originalDate, newDate, newAmount, status, note, createdAt, updatedAt) " +
                    "VALUES (1, '2026-10-25', '2026-10-24', NULL, 'fact', NULL, 1, 1)",
            )
            close()
        }

        helper.runMigrationsAndValidate(dbName, PlanovoDatabase.VERSION, true, *PlanovoDatabase.MIGRATIONS).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PlanovoDatabase::class.java, dbName)
            .addMigrations(*PlanovoDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val budget = assertNotNull(runBlocking { BudgetRepository(db).load() })
            assertEquals(Money(-16_898_958), budget.account.startBalance)
            assertEquals(SectionKind.INCOME, budget.sections.single().kind)
            assertEquals(Schedule.MonthlyOnDay(25), budget.rules.single().schedule)
            assertEquals("аванс", budget.rules.single().note)
            assertEquals(1, budget.edits.size)
            // 1 → 2: старый порог по умолчанию 10 000 ₽ стал 5 000 ₽.
            assertEquals(Money.rub(5_000), budget.settings.largeOperation)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration1to2KeepsOtherThreshold() {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO account (id, startDate, startBalance, creditLimit, horizonMonths, minimum, largeOperation, createdAt, updatedAt) " +
                    "VALUES (1, '2026-10-05', 0, 0, 24, 0, 2000000, 1, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(dbName, 2, true, PlanovoDatabase.MIGRATION_1_2).use { db ->
            db.query("SELECT largeOperation FROM account").use { c ->
                c.moveToFirst()
                assertEquals(2_000_000L, c.getLong(0), "порог, отличный от старого по умолчанию, не трогаем")
            }
        }
    }

    @Test
    fun migration2to3KeepsDataAndStartsJournal() {
        // Данные версии 0.8 (схема 2) — после перехода на месте, журнал пустой и сразу пишется.
        helper.createDatabase(dbName, 2).apply {
            execSQL(
                "INSERT INTO account (id, startDate, startBalance, creditLimit, horizonMonths, minimum, largeOperation, createdAt, updatedAt) " +
                    "VALUES (1, '2026-10-05', 1000000, 0, 24, 0, 500000, 1, 1)",
            )
            execSQL("INSERT INTO sections (id, name, kind, sortOrder, createdAt, updatedAt) VALUES (4, 'Повседневные', 'expense', 0, 1, 1)")
            execSQL(
                "INSERT INTO categories (id, sectionId, name, parentId, icon, color, sortOrder, archived, createdAt, updatedAt) " +
                    "VALUES (103, 4, 'Еда', NULL, NULL, NULL, 0, 0, 1, 1)",
            )
            execSQL(
                "INSERT INTO one_offs (id, date, amount, categoryId, status, plannedAmount, note, purchaseId, createdAt, updatedAt) " +
                    "VALUES (1, '2026-10-06', 35000, 103, 'fact', NULL, 'кофе', NULL, 1, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(dbName, 3, true, PlanovoDatabase.MIGRATION_2_3).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PlanovoDatabase::class.java, dbName)
            .addMigrations(*PlanovoDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = BudgetRepository(db, device = { 5L })
            val budget = assertNotNull(runBlocking { repo.load() })
            assertEquals("кофе", budget.oneOffs.single().note)
            assertEquals(0, runBlocking { repo.journal() }.size, "журнал начинается пустым")
            runBlocking { repo.apply(budget.addOneOff(LocalDate(2026, 10, 7), Money.rub(200), 103, "", LocalDate(2026, 10, 7))) }
            assertEquals(5L, runBlocking { repo.journal() }.single().author)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration3to4KeepsJournalAndStaysOutsideFamily() {
        // Версия 0.9 (схема 3): часы и журнал есть, семьи нет — после перехода всё на месте, телефон вне семьи.
        val hlc = "000001791800000000-0000-0000000000000005"
        helper.createDatabase(dbName, 3).apply {
            execSQL(
                "INSERT INTO account (id, startDate, startBalance, creditLimit, horizonMonths, minimum, largeOperation, createdAt, updatedAt) " +
                    "VALUES (1, '2026-10-05', 1000000, 0, 24, 0, 500000, 1, 1)",
            )
            execSQL("INSERT INTO sync_state (id, hlc) VALUES (1, '$hlc')")
            execSQL(
                "INSERT INTO journal (id, hlc, author, recordKeys, payload, pending, createdAt) " +
                    "VALUES (9, '$hlc', 5, 'settings:minimum', '{\"v\":1}', 0, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(dbName, 4, true, PlanovoDatabase.MIGRATION_3_4).use { db ->
            db.query("SELECT hlc, familyId, userId, cursor FROM sync_state").use { c ->
                c.moveToFirst()
                assertEquals(hlc, c.getString(0), "часы продолжают с той же метки")
                assertTrue(c.isNull(1), "вне семьи")
                assertTrue(c.isNull(2))
                assertEquals(0L, c.getLong(3))
            }
            db.query("SELECT COUNT(*) FROM journal").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0), "история на месте")
            }
        }
    }

    @Test
    fun migration4to5AddsGoalsAndKeepsBudget() {
        // Версия 0.11 (схема 4): бюджет с кредитом — после перехода долгов нет, подушка 0, а долг вписывается.
        helper.createDatabase(dbName, 4).apply {
            execSQL(
                "INSERT INTO account (id, startDate, startBalance, creditLimit, horizonMonths, minimum, largeOperation, createdAt, updatedAt) " +
                    "VALUES (1, '2026-10-05', 1000000, 0, 24, 2000000, 500000, 1, 1)",
            )
            execSQL("INSERT INTO sections (id, name, kind, sortOrder, createdAt, updatedAt) VALUES (2, 'Кредиты и ипотеки', 'expense', 1, 1, 1)")
            execSQL(
                "INSERT INTO categories (id, sectionId, name, parentId, icon, color, sortOrder, archived, createdAt, updatedAt) " +
                    "VALUES (104, 2, 'Кредит наличными 27,9% (Паша)', NULL, NULL, NULL, 0, 0, 1, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(dbName, 5, true, PlanovoDatabase.MIGRATION_4_5).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PlanovoDatabase::class.java, dbName)
            .addMigrations(*PlanovoDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val repository = BudgetRepository(db)
            val budget = assertNotNull(runBlocking { repository.load() })
            assertEquals(Money(2_000_000), budget.settings.minimum)
            assertTrue(budget.debts.isEmpty())
            assertEquals(Cushion(), budget.cushion)
            val day = LocalDate(2026, 10, 21)
            runBlocking {
                repository.apply(budget.saveDebt(104, Money.rub(317_000), day, 3390, DebtKind.LOAN))
                repository.apply(budget.setCushion(Money.rub(100_000), day))
            }
            val after = assertNotNull(runBlocking { repository.load() })
            assertEquals(Money.rub(317_000), after.debts.single().balance)
            assertEquals(Cushion(Money.rub(100_000), day), after.cushion)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration5to6AddsPathAndKeepsGoals() {
        // Версия 0.12 (схема 5): долг и подушка — после перехода ранг 0, движений нет, договор пустой; всё вписывается.
        helper.createDatabase(dbName, 5).apply {
            execSQL(
                "INSERT INTO account (id, startDate, startBalance, creditLimit, horizonMonths, minimum, largeOperation, createdAt, updatedAt, cushion, cushionDate) " +
                    "VALUES (1, '2026-10-05', 1000000, 0, 24, 2000000, 500000, 1, 1, 10000000, '2026-10-05')",
            )
            execSQL("INSERT INTO sections (id, name, kind, sortOrder, createdAt, updatedAt) VALUES (2, 'Кредиты и ипотеки', 'expense', 1, 1, 1)")
            execSQL(
                "INSERT INTO categories (id, sectionId, name, parentId, icon, color, sortOrder, archived, createdAt, updatedAt) " +
                    "VALUES (104, 2, 'Кредит на мебель', NULL, NULL, NULL, 0, 0, 1, 1)",
            )
            execSQL(
                "INSERT INTO debts (id, categoryId, balance, date, rate, kind, startBalance, startDate, createdAt, updatedAt) " +
                    "VALUES (7, 104, 9000000, '2026-10-05', 1990, 'loan', 9000000, '2026-10-05', 1, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(dbName, 6, true, PlanovoDatabase.MIGRATION_5_6).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PlanovoDatabase::class.java, dbName)
            .addMigrations(*PlanovoDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val repository = BudgetRepository(db)
            val budget = assertNotNull(runBlocking { repository.load() })
            // Прежние нормы подушки остаются своими (этап 20).
            val own = PathState(cushionOne = Money.rub(100_000), cushionThree = Money.rub(1_100_000))
            assertEquals(own, budget.path)
            assertTrue(budget.cushionMoves.isEmpty())
            assertNull(budget.debts.single().months)
            assertEquals(Money.rub(100_000), budget.cushion.amount)
            val day = LocalDate(2026, 10, 21)
            runBlocking {
                repository.apply(budget.reachRank(1, day))
                repository.apply(budget.takeFromCushion(Money.rub(30_000), day, CushionReason.HEALTH))
                repository.apply(budget.setContract(7, Money.rub(90_000), LocalDate(2026, 10, 5), 12, Money.rub(8_000)))
            }
            val after = assertNotNull(runBlocking { repository.load() })
            assertEquals(own.copy(rank = 1, rankDate = day), after.path)
            assertEquals(CushionReason.HEALTH, after.cushionMoves.single().reason)
            assertEquals(12, after.debts.single().months)
            assertEquals(Money.rub(70_000), after.cushionOn(day))
        } finally {
            db.close()
        }
    }

    @Test
    fun migration6to7AddsReserve() {
        // Версия 0.14 (схема 6): регулярная — после перехода «Запас» выключен, включается и сохраняется.
        helper.createDatabase(dbName, 6).apply {
            execSQL(
                "INSERT INTO account (id, startDate, startBalance, creditLimit, horizonMonths, minimum, largeOperation, createdAt, updatedAt, cushion, cushionDate) " +
                    "VALUES (1, '2026-10-05', 1000000, 0, 24, 2000000, 500000, 1, 1, 0, NULL)",
            )
            execSQL("INSERT INTO sections (id, name, kind, sortOrder, createdAt, updatedAt) VALUES (2, 'Повседневные', 'expense', 1, 1, 1)")
            execSQL(
                "INSERT INTO categories (id, sectionId, name, parentId, icon, color, sortOrder, archived, createdAt, updatedAt) " +
                    "VALUES (104, 2, 'Непредвиденное', NULL, NULL, NULL, 0, 0, 1, 1)",
            )
            execSQL(
                "INSERT INTO rules (id, categoryId, amount, scheduleType, scheduleDay, scheduleWeekdays, scheduleEvery, scheduleMonth, start, " +
                    "endDate, endCount, lastAmount, weekendShift, title, note, createdAt, updatedAt) " +
                    "VALUES (5, 104, 50000, 'daily', NULL, NULL, NULL, NULL, '2026-10-05', NULL, NULL, NULL, 'none', '', '', 1, 1)",
            )
            close()
        }
        helper.runMigrationsAndValidate(dbName, 7, true, PlanovoDatabase.MIGRATION_6_7).close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, PlanovoDatabase::class.java, dbName)
            .addMigrations(*PlanovoDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val repository = BudgetRepository(db)
            val budget = assertNotNull(runBlocking { repository.load() })
            val rule = budget.rules.single()
            assertEquals(false, rule.reserve)
            runBlocking { repository.apply(budget.updateRule(rule, rule.copy(reserve = true), rule.start)) }
            val after = assertNotNull(runBlocking { repository.load() })
            assertTrue(after.rules.all { it.reserve })
        } finally {
            db.close()
        }
    }

    @Test
    fun everyVersionHasMigration() {
        // Переходы идут цепочкой 1 → 2 → … → VERSION без пропусков.
        val starts = PlanovoDatabase.MIGRATIONS.map { it.startVersion }.sorted()
        assertEquals((1 until PlanovoDatabase.VERSION).toList(), starts)
        PlanovoDatabase.MIGRATIONS.forEach { assertEquals(it.startVersion + 1, it.endVersion) }
    }
}
