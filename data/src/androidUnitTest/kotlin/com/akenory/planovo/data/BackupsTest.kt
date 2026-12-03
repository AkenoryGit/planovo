package com.akenory.planovo.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calendar.RussianCalendar
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.io.PlanovoFileException
import com.akenory.planovo.core.model.Defaults
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.data.backup.Backups
import com.akenory.planovo.core.io.CopyReason
import com.akenory.planovo.data.backup.DatabaseBackup
import com.akenory.planovo.data.backup.SafetyCopies
import com.akenory.planovo.data.db.PlanovoDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Импорт, резервные копии, восстановление и копия перед миграцией. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BackupsTest {
    private lateinit var context: Context
    private lateinit var db: PlanovoDatabase
    private lateinit var repo: BudgetRepository
    private lateinit var backups: Backups
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, PlanovoDatabase::class.java).allowMainThreadQueries().build()
        repo = BudgetRepository(db)
        backups = Backups(context, repo, "Planovo тест")
        dir = File(context.cacheDir, "test-files").apply { deleteRecursively(); mkdirs() }
        File(context.filesDir, "backups").deleteRecursively()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun file(name: String, text: String): Uri = Uri.fromFile(File(dir, name).apply { writeText(text) })

    @Test
    fun importAddsBuiltInCalendarAndNoCopyWhenEmpty() = runBlocking {
        val picked = backups.read(file("demo.planovo.json", TestFiles.resource("golden/demo.planovo.json")))
        assertEquals("Демо-семья (выдуманные данные)", picked.document.source)
        assertTrue(picked.document.budget.calendar.isEmpty())
        val copy = backups.replaceWith(picked.document.budget, CopyReason.LOAD_FILE)
        assertNull(copy, "Данных не было — копировать нечего")
        val loaded = assertNotNull(repo.load())
        assertEquals(RussianCalendar.days, loaded.calendar)
        assertEquals(picked.document.budget.withBuiltInCalendar(), loaded)
    }

    @Test
    fun replacingSavesCurrentDataFirst() = runBlocking {
        val before = PlanovoFile.decode(TestFiles.everything)
        repo.replaceAll(before)
        val fresh = Defaults.newBudget(LocalDate.parse("2026-10-08"), Money.rub(-100), Money.ZERO)
        val copy = assertNotNull(backups.replaceWith(fresh, CopyReason.START_OVER))
        assertEquals(CopyReason.START_OVER, copy.reason)
        assertEquals(fresh, repo.load())
        // Из копии возвращаются прежние данные.
        val restored = backups.read(copy)
        assertEquals("Planovo тест", restored.document.source)
        assertEquals(before, restored.document.budget)
        backups.replaceWith(restored.document.budget, CopyReason.RESTORE_COPY)
        assertEquals(before, repo.load())
        assertEquals(2, backups.safetyCopies.list().size)
    }

    @Test
    fun savedCopyRestoresEverything() = runBlocking {
        val before = PlanovoFile.decode(TestFiles.everything)
        repo.replaceAll(before)
        val target = File(dir, backups.suggestedName())
        backups.writeCopy(FileOutputStream(target))
        repo.replaceAll(Defaults.newBudget(LocalDate.parse("2026-10-08"), Money.ZERO, Money.ZERO))
        val picked = backups.read(Uri.fromFile(target))
        assertNotNull(picked.document.createdAt)
        backups.replaceWith(picked.document.budget, CopyReason.RESTORE_COPY)
        assertEquals(before, repo.load())
    }

    @Test
    fun clearErrorForWrongFile() = runBlocking {
        val e = assertFailsWith<PlanovoFileException> { backups.read(file("notes.txt", "просто текст")) }
        assertTrue(e.message.orEmpty().startsWith("Файл не похож на файл Planovo"), e.message)
        // Файл с меткой BOM (так сохраняет Блокнот) читается.
        val withBom = "﻿" + TestFiles.everything
        assertEquals(PlanovoFile.decode(TestFiles.everything), backups.read(file("bom.planovo.json", withBom)).document.budget)
    }

    @Test
    fun safetyCopiesKeepLastTen() {
        val copies = SafetyCopies(File(dir, "copies"), keep = 10)
        val start = LocalDateTime.of(2026, 10, 8, 17, 0, 0)
        repeat(12) { i -> copies.write("{}", CopyReason.LOAD_FILE, start.plusMinutes(i.toLong())) }
        copies.write("{}", CopyReason.LOAD_FILE, start.plusMinutes(11)) // та же секунда — своё имя
        var list = copies.list()
        assertEquals(10, list.size)
        assertEquals(2, list.count { it.createdAt == start.plusMinutes(11) })
        assertEquals(start.plusMinutes(3), list.last().createdAt)
        copies.write("{}", CopyReason.RESTORE_COPY, start.plusMinutes(12))
        list = copies.list()
        assertEquals(10, list.size)
        assertEquals(CopyReason.RESTORE_COPY, list.first().reason)
        assertEquals(start.plusMinutes(4), list.last().createdAt)
    }

    @Test
    fun databaseCopiedBeforeMigration() {
        val dbFile = File(dir, "old.db")
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { old ->
            old.execSQL("CREATE TABLE t (x INTEGER)")
            old.execSQL("INSERT INTO t VALUES (42)")
            old.version = 1
        }
        val backupsDir = File(dir, "db-backups")
        assertNull(DatabaseBackup.beforeMigration(dbFile, backupsDir, targetVersion = 1), "Та же версия — копия не нужна")
        assertNull(DatabaseBackup.beforeMigration(File(dir, "missing.db"), backupsDir, targetVersion = 2))
        val copy = assertNotNull(DatabaseBackup.beforeMigration(dbFile, backupsDir, targetVersion = 2))
        assertTrue(copy.name.endsWith("before-migration-v1.db"))
        SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { c ->
            c.rawQuery("SELECT x FROM t", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(42, cursor.getInt(0))
            }
        }
    }
}
