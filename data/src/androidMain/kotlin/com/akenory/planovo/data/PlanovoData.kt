package com.akenory.planovo.data

import android.content.Context
import com.akenory.planovo.data.backup.Backups
import com.akenory.planovo.data.backup.DatabaseBackup
import com.akenory.planovo.data.db.PlanovoDatabase
import com.akenory.planovo.data.db.open
import java.io.File

/**
 * Всё хранение Planovo в одном месте: база, репозиторий, копии.
 * Создаётся один раз на приложение (PlanovoApplication).
 */
class PlanovoData(context: Context, appName: String) {
    private val appContext = context.applicationContext

    internal val database: PlanovoDatabase by lazy {
        // Перед переходом базы на новую схему — копия файла базы. Не вышло — базу всё равно открываем.
        runCatching {
            DatabaseBackup.beforeMigration(
                dbFile = appContext.getDatabasePath(PlanovoDatabase.NAME),
                backupsDir = File(appContext.filesDir, "backups"),
                targetVersion = PlanovoDatabase.VERSION,
            )
        }
        PlanovoDatabase.open(appContext)
    }

    /** Номер этого телефона — автор правок в журнале изменений. */
    private val device: Long by lazy { DeviceId.load(appContext.noBackupFilesDir) }

    val repository: BudgetRepository by lazy { BudgetRepository(database, device = { device }) }

    val backups: Backups by lazy { Backups(appContext, repository, appName) }
}
