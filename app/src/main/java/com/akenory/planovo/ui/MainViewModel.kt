package com.akenory.planovo.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.akenory.planovo.core.io.CopyReason
import com.akenory.planovo.core.io.PlanovoDocument
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.data.PlanovoData
import com.akenory.planovo.data.backup.Backups
import com.akenory.planovo.data.backup.SafetyCopy
import com.akenory.planovo.ui.more.FamilyBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDateTime

/**
 * Оболочка Android вокруг общей модели экрана ([PlanovoModel], модуль ui): живёт, пока живёт экран
 * (переживает поворот и складывание Fold), и добавляет то, что есть только на Android, — файлы,
 * выбранные в системном окне (Uri), выгрузку CSV, папку автокопий.
 */
class MainViewModel(
    private val data: PlanovoData,
    private val prefs: UiPrefs,
    effects: AppEffects = AppEffects.None,
    familyBackend: FamilyBackend? = null,
    /** «Есть новая версия» по релизам GitHub (этап 14.3); null — без проверки (тесты). */
    updates: UpdateSource? = null,
    /** Отчёты о сбоях (этап 14.5); null — без них (тесты). */
    crashes: CrashStore? = null,
) : ViewModel() {
    /** Всё, что показывают и правят общие экраны. */
    val model = PlanovoModel(
        viewModelScope, data.repository, prefs, AndroidCopies(data.backups), effects, familyBackend,
        updates = updates, crashes = crashes,
    )

    /** Папка автокопий выбрана (доступ к ней уже запомнен); сразу делаем первую копию. */
    fun setBackupFolder(uri: String?) {
        prefs.setBackupFolder(uri)
        model.refreshDevice()
        if (uri != null) model.backupNow()
    }

    /** CSV, который ждёт, пока выберут файл (ТЗ 9: экспорт). Хранится здесь — переживает складывание Fold. */
    private var pendingExport: String? = null

    fun startExport(text: String) {
        pendingExport = text
    }

    fun finishExport(uri: Uri?) {
        if (uri == null) {
            pendingExport = null
            return
        }
        val text = pendingExport
        if (text == null) {
            // Пока был открыт выбор файла, Android закрыл приложение — текста выгрузки уже нет.
            model.notice("Не удалось сохранить — выгрузите ещё раз")
            return
        }
        pendingExport = null
        model.work {
            data.backups.writeText(uri, text)
            model.notice("Файл сохранён")
        }
    }

    /** Выбран файл в системном окне — читаем и показываем, что в нём. */
    fun onFilePicked(uri: Uri) = model.work {
        val picked = data.backups.read(uri)
        model.offerLoad(picked.name ?: "выбранный файл", picked.document, CopyReason.LOAD_FILE)
    }

    /**
     * Файл выписки банка (этап 16): из «Поделиться», «Открыть с помощью» или системного выбора файла.
     * Читаем байты (не больше 20 МБ) вне главного потока и отдаём разбору.
     */
    fun onStatementPicked(resolver: ContentResolver, uri: Uri) {
        val statements = model.statements
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: uri.lastPathSegment ?: "выписка"
                    val bytes = resolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            out.write(buf, 0, read)
                            if (out.size() > MAX_STATEMENT) throw IllegalStateException("файл больше 20 МБ — это не похоже на выписку")
                        }
                        out.toByteArray()
                    } ?: throw IllegalStateException("файл не открылся")
                    name to bytes
                }
            }
            result.fold(
                onSuccess = { (name, bytes) -> statements.add(name, bytes) },
                onFailure = { statements.failed(uri.lastPathSegment ?: "выписка", it.message ?: "не удалось прочитать файл") },
            )
        }
    }

    /** «Сохранить копию» в файл, который выбрал человек. */
    fun saveCopy(uri: Uri) = model.work {
        data.backups.saveCopy(uri)
        model.notice("Копия сохранена")
    }

    fun suggestedCopyName(): String = data.backups.suggestedName()

    private companion object {
        const val MAX_STATEMENT = 20 * 1024 * 1024
    }
}

/** Копии перед заменой данных — файлы во внутренней памяти ([Backups]); ключ копии — путь к файлу. */
private class AndroidCopies(private val backups: Backups) : CopyStore {
    override suspend fun list(): List<CopyItem> = withContext(Dispatchers.IO) { backups.safetyCopies.list().map { it.item() } }

    override suspend fun read(item: CopyItem): PlanovoDocument = withContext(Dispatchers.IO) {
        val copy = backups.safetyCopies.list().firstOrNull { it.file.path == item.key }
            ?: throw IllegalStateException("Копии уже нет")
        backups.read(copy).document
    }

    override suspend fun replaceWith(budget: Budget, reason: CopyReason): CopyItem? = backups.replaceWith(budget, reason)?.item()

    private fun SafetyCopy.item() = CopyItem(file.path, createdAt.toKotlinLocalDateTime(), reason)
}
