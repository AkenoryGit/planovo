package com.akenory.planovo.data.backup

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Копия файла базы перед миграцией (ТЗ 9: «перед каждым переходом — автоматическая копия»). */
object DatabaseBackup {
    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

    /**
     * Если база [dbFile] на диске старее [targetVersion] (её будут переводить на новую схему),
     * копирует её в [backupsDir] и возвращает копию; иначе null.
     * Вызывать до открытия базы через Room.
     */
    fun beforeMigration(
        dbFile: File,
        backupsDir: File,
        targetVersion: Int,
        at: LocalDateTime = LocalDateTime.now(),
    ): File? {
        if (!dbFile.exists()) return null
        val version = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            // Переносим журнал WAL в основной файл, чтобы копия была полной.
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.version
        }
        if (version <= 0 || version >= targetVersion) return null
        backupsDir.mkdirs()
        val copy = File(backupsDir, "${at.format(STAMP)}-before-migration-v$version.db")
        dbFile.copyTo(copy, overwrite = true)
        return copy
    }
}
