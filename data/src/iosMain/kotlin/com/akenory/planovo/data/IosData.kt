@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.akenory.planovo.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.akenory.planovo.data.db.IOS_MIGRATIONS
import com.akenory.planovo.data.db.PlanovoDatabase
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import kotlin.random.Random

/**
 * Хранение Planovo на iPhone (шаг 12.2): та же база Room, что на Android, — SQLite в составе приложения
 * (BundledSQLiteDriver), файл в папке Application Support (копия iPhone в iCloud его сохраняет).
 * Номер телефона — рядом, но без копии: у iPhone, восстановленного из копии, будет свой номер.
 */
class IosData(private val dir: String = applicationSupport()) {
    val database: PlanovoDatabase by lazy {
        Room.databaseBuilder<PlanovoDatabase>(name = "$dir/${PlanovoDatabase.NAME}")
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*PlanovoDatabase.IOS_MIGRATIONS)
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    }

    private val device: Long by lazy { deviceId(dir) }

    val repository: BudgetRepository by lazy { BudgetRepository(database, device = { device }) }

    /** Номер этого телефона — автор правок в журнале изменений. */
    fun deviceId(): Long = device
}

/** Папка Application Support приложения (создаётся при первом обращении). */
fun applicationSupport(): String {
    val dir = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    return dir
}

/** Номер телефона: случайный при первом запуске, дальше — тот же (файл без копии в iCloud). */
private fun deviceId(dir: String): Long {
    val path = "$dir/planovo-device-id"
    NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.let { return it }
    val id = Random.nextLong(1, Long.MAX_VALUE)
    NSString.create(string = id.toString()).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    NSURL.fileURLWithPath(path).setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)
    return id
}
