package com.akenory.planovo.notify

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.akenory.planovo.PlanovoApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Автокопия (ТЗ 9): раз в неделю — файл Planovo в папку, которую выбрали в настройках
 * (телефон или облако через системный выбор). Хранятся последние 8 автокопий, старые удаляются;
 * копии, сохранённые вручную, не трогаются.
 */
object AutoBackup {
    const val PREFIX = "Planovo-auto-"
    private const val EXT = ".planovo.json"
    private const val KEEP = 8
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
    private const val SLACK_MS = 2L * 60 * 60 * 1000

    /** Пора ли: папка выбрана и с прошлой копии прошла неделя (с запасом в пару часов). */
    suspend fun runIfDue(app: PlanovoApplication) {
        val prefs = app.uiPrefs.device()
        if (prefs.backupFolder == null) return
        if (System.currentTimeMillis() - prefs.lastAutoBackup < WEEK_MS - SLACK_MS) return
        run(app)
    }

    /** Сделать копию сейчас. Возвращает ошибку понятным текстом или null. */
    suspend fun run(app: PlanovoApplication): String? = withContext(Dispatchers.IO) {
        val folderUri = app.uiPrefs.device().backupFolder ?: return@withContext "Папка для копий не выбрана"
        val error = try {
            val folder = DocumentFile.fromTreeUri(app, Uri.parse(folderUri))
            if (folder == null || !folder.canWrite()) {
                "Нет доступа к папке — выберите её снова"
            } else {
                val name = "$PREFIX${LocalDate.now()}$EXT"
                val existing = folder.findFile(name)
                val file = existing ?: folder.createFile("application/json", name)
                if (file == null) {
                    "Не удалось создать файл в папке"
                } else {
                    try {
                        app.data.backups.saveCopy(file.uri)
                    } catch (e: Exception) {
                        // Новый файл не дописался — не оставляем пустышку среди копий.
                        if (existing == null) runCatching { file.delete() }
                        throw e
                    }
                    // Последние 8 непустых автокопий; пустые (обрыв записи) — убираем.
                    val autos = folder.listFiles().filter { f -> f.name?.let { it.startsWith(PREFIX) && it.endsWith(EXT) } == true }
                    autos.filter { it.length() == 0L }.forEach { runCatching { it.delete() } }
                    autos.filter { it.length() > 0L }
                        .sortedByDescending { it.name }
                        .drop(KEEP)
                        .forEach { runCatching { it.delete() } }
                    null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: e::class.simpleName ?: "Ошибка"
        }
        app.uiPrefs.setAutoBackupResult(System.currentTimeMillis(), error)
        error
    }

    /** Запомнить папку: постоянный доступ к ней (переживает перезапуск телефона); к прежней — отпустить. */
    fun rememberFolder(context: Context, uri: Uri, previous: String?) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        if (previous != null && previous != uri.toString()) {
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(previous), flags) }
        }
    }

    /** Имя папки для показа; null — не удалось узнать. */
    fun folderName(context: Context, uri: String?): String? =
        uri?.let { runCatching { DocumentFile.fromTreeUri(context, Uri.parse(it))?.name }.getOrNull() }
}
