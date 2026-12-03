@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.akenory.planovo.ui.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.posix.memcpy
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.writeToFile
import platform.Foundation.writeToURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeCommaSeparatedText
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.UniformTypeIdentifiers.UTTypePDF
import platform.UniformTypeIdentifiers.UTTypeSpreadsheet
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject

/**
 * Файлы на iPhone (шаг 12.3) — через системное окно «Файлы» (iPhone, iCloud Drive, Яндекс Диск и другие),
 * как системный выбор файла на Android: без доступа ко всей памяти (ТЗ 11).
 */
internal object IosFiles {
    /** Самый большой файл Planovo, который читаем (как на Android). */
    private const val MAX_BYTES = 32 * 1024 * 1024

    // Окно выбора держит делегата слабой ссылкой — храним его, пока окно открыто.
    private var delegate: PickerDelegate? = null

    /** «Загрузить из файла»: выбрали файл — его имя и текст; не прочитался — [onError]. */
    fun pickFile(onPicked: (name: String, text: String) -> Unit, onError: (String) -> Unit) {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeItem), asCopy = true)
        present(picker) { url ->
            val text = readText(url)
            if (text == null) onError("Не удалось прочитать файл") else onPicked(url.lastPathComponent ?: "выбранный файл", text)
        }
    }

    /** Файл выписки банка (этап 16): имя и байты; не прочитался — [onError]. */
    fun pickStatement(onPicked: (name: String, bytes: ByteArray) -> Unit, onError: (String) -> Unit) {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypePDF, UTTypeSpreadsheet, UTTypeCommaSeparatedText, UTTypeItem), asCopy = true)
        present(picker) { url ->
            val bytes = readBytes(url)
            if (bytes == null) onError("Не удалось прочитать файл") else onPicked(url.lastPathComponent ?: "выписка", bytes)
        }
    }

    /** Байты файла по ссылке (выписка из «Открыть в» или из окна «Файлы»); больше [MAX_BYTES] — null. */
    fun readBytes(url: NSURL): ByteArray? {
        val access = url.startAccessingSecurityScopedResource()
        try {
            val data = NSData.dataWithContentsOfURL(url) ?: return null
            val size = data.length.toInt()
            if (size > MAX_BYTES) return null
            val out = ByteArray(size)
            if (size > 0) out.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
            return out
        } finally {
            if (access) url.stopAccessingSecurityScopedResource()
        }
    }

    /** Сохранить файл [name] с текстом [text] туда, куда выберут («Сохранить копию», выгрузка CSV). */
    fun export(name: String, text: String, onSaved: () -> Unit, onError: (String) -> Unit) {
        val path = NSTemporaryDirectory() + name
        if (!NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)) {
            onError("Не удалось подготовить файл")
            return
        }
        val picker = UIDocumentPickerViewController(forExportingURLs = listOf(NSURL.fileURLWithPath(path)), asCopy = true)
        present(picker) { onSaved() }
    }

    /**
     * Папка для автокопий: выбрали — закладка на неё (base64; по ней доступ к папке и после перезапуска)
     * и её имя для показа.
     */
    fun pickFolder(onPicked: (bookmark: String, name: String) -> Unit, onError: (String) -> Unit) {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeFolder))
        present(picker) { url ->
            val access = url.startAccessingSecurityScopedResource()
            val data = url.bookmarkDataWithOptions(0u, includingResourceValuesForKeys = null, relativeToURL = null, error = null)
            if (access) url.stopAccessingSecurityScopedResource()
            if (data == null) onError("Нет доступа к папке — выберите другую") else onPicked(data.base64EncodedStringWithOptions(0u), url.lastPathComponent ?: "папка")
        }
    }

    /**
     * Записать автокопию [name] в папку по закладке [bookmark] и оставить последние [keep] автокопий
     * (имена с [prefix]); ошибка — понятным текстом, всё хорошо — null.
     */
    fun writeToFolder(bookmark: String, name: String, text: String, prefix: String, keep: Int): String? {
        val data = NSData.create(base64EncodedString = bookmark, options = 0u) ?: return "Нет доступа к папке — выберите её снова"
        val folder = NSURL.URLByResolvingBookmarkData(data, options = 0u, relativeToURL = null, bookmarkDataIsStale = null, error = null)
            ?: return "Нет доступа к папке — выберите её снова"
        val access = folder.startAccessingSecurityScopedResource()
        try {
            val file = folder.URLByAppendingPathComponent(name) ?: return "Не удалось создать файл в папке"
            val error = memScoped {
                val err = alloc<ObjCObjectVar<NSError?>>()
                val ok = NSString.create(string = text).writeToURL(file, atomically = true, encoding = NSUTF8StringEncoding, error = err.ptr)
                if (ok) null else err.value?.localizedDescription ?: "Не удалось записать файл"
            }
            if (error != null) return error
            val files = NSFileManager.defaultManager
            files.contentsOfDirectoryAtURL(folder, includingPropertiesForKeys = null, options = 0u, error = null).orEmpty()
                .mapNotNull { it as? NSURL }
                .filter { it.lastPathComponent?.startsWith(prefix) == true }
                .sortedByDescending { it.lastPathComponent }
                .drop(keep)
                .forEach { files.removeItemAtURL(it, error = null) }
            return null
        } finally {
            if (access) folder.stopAccessingSecurityScopedResource()
        }
    }

    /** Имя папки по закладке (для показа); null — не удалось. */
    fun folderName(bookmark: String): String? {
        val data = NSData.create(base64EncodedString = bookmark, options = 0u) ?: return null
        return NSURL.URLByResolvingBookmarkData(data, options = 0u, relativeToURL = null, bookmarkDataIsStale = null, error = null)
            ?.lastPathComponent
    }

    private fun readText(url: NSURL): String? {
        val access = url.startAccessingSecurityScopedResource()
        try {
            val data = NSData.dataWithContentsOfURL(url) ?: return null
            if (data.length.toLong() > MAX_BYTES) return null
            return (NSString.create(data = data, encoding = NSUTF8StringEncoding) as String?)?.removePrefix("﻿")
        } finally {
            if (access) url.stopAccessingSecurityScopedResource()
        }
    }

    private fun present(picker: UIDocumentPickerViewController, onPicked: (NSURL) -> Unit) {
        val d = PickerDelegate { url ->
            delegate = null
            if (url != null) onPicked(url)
        }
        delegate = d
        picker.delegate = d
        picker.allowsMultipleSelection = false
        topViewController()?.presentViewController(picker, animated = true, completion = null)
    }

    private class PickerDelegate(private val done: (NSURL?) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            done(didPickDocumentsAtURLs.firstOrNull() as? NSURL)
        }

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
            done(null)
        }
    }
}
