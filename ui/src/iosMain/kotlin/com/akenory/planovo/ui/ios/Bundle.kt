@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.akenory.planovo.ui.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

/** Файлы приложения на iPhone: ресурсы в пакете (шрифты, лицензии) и папка «Документы» (данные). */
internal object Bundle {
    /** Байты файла из пакета приложения: `font/caveat_bold.ttf` → name = caveat_bold, ext = ttf, dir = font. */
    fun bytes(name: String, ext: String, dir: String): ByteArray? {
        val path = NSBundle.mainBundle.pathForResource(name, ext, dir) ?: return null
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val size = data.length.toInt()
        val out = ByteArray(size)
        if (size > 0) out.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return out
    }

    /** Тексты всех файлов [ext] из папки пакета [dir], по имени. */
    fun texts(ext: String, dir: String): List<Pair<String, String>> =
        NSBundle.mainBundle.pathsForResourcesOfType(ext, dir)
            .mapNotNull { it as? String }
            .sorted()
            .mapNotNull { path -> readText(path)?.let { path.substringAfterLast('/') to it } }

    /** Версия приложения из Info.plist: «0.1.0». */
    val version: String
        get() = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: ""

    /** Номер сборки из Info.plist. */
    val build: Int
        get() = (NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleVersion") as? String)?.toIntOrNull() ?: 0

    /** Путь к файлу в папке «Документы» приложения. */
    fun documents(name: String): String {
        val dir = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
        return "$dir/$name"
    }

    fun readText(path: String): String? = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)

    /** Записать текст целиком (через временный файл — при сбое остаётся прежний). */
    fun writeText(path: String, text: String): Boolean =
        NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
}
