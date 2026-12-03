package com.akenory.planovo.sync

/**
 * Небольшой текстовый файл телефона (вход, имена участников, журнал обменов) — у платформы свой: на Android —
 * файл в noBackupFilesDir, на iPhone — в папке приложения без копии в iCloud (шаг 12.4).
 */
interface TextFile {
    /** Весь текст; файла нет или не прочитался — null. */
    fun read(): String?

    /** Записать целиком — через временный файл: при сбое остаётся прежний. Не вышло — исключение. */
    fun write(text: String)

    /** Дописать в конец. */
    fun append(text: String)

    /** Размер в байтах (0 — файла нет). */
    fun size(): Long

    fun delete()
}
