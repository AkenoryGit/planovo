package com.akenory.planovo.data

import java.io.File
import kotlin.random.Random

/**
 * Номер этого телефона (установки приложения): узел гибридных часов и автор правок до входа в семью.
 * Лежит в noBackupFilesDir: автокопия Android на новый телефон его не переносит, у нового телефона —
 * свой номер, даже если база приехала из копии.
 */
internal object DeviceId {
    private const val FILE = "planovo-device-id"

    fun load(dir: File, random: Random = Random.Default): Long {
        val file = File(dir, FILE)
        file.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.let { return it }
        val id = random.nextLong(1, Long.MAX_VALUE)
        dir.mkdirs()
        file.writeText(id.toString())
        return id
    }
}
