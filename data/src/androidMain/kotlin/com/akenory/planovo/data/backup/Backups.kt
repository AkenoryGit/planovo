package com.akenory.planovo.data.backup

import com.akenory.planovo.core.io.CopyReason
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.akenory.planovo.core.io.PlanovoDocument
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.io.PlanovoFileException
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.data.BudgetRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDateTime

/** Файл, выбранный в системном окне: имя (если система его дала) и что в нём. */
data class PickedFile(val name: String?, val document: PlanovoDocument)

/**
 * Импорт, резервные копии и восстановление (ТЗ 9). Файлы — через системный выбор файла:
 * в память телефона или в облако (Google Диск, Яндекс Диск), без доступа ко всей памяти.
 * Формат — файл Planovo ([PlanovoFile]), тот же, что делает конвертер из Excel.
 */
class Backups(
    context: Context,
    private val repository: BudgetRepository,
    /** «Planovo 0.1.0» — пишется в копию как источник. */
    private val appName: String,
) {
    private val resolver = context.applicationContext.contentResolver
    val safetyCopies = SafetyCopies(File(context.filesDir, "backups"))

    /** Читает и проверяет файл Planovo; ошибка — [PlanovoFileException] с понятным текстом. */
    suspend fun read(uri: Uri): PickedFile = withContext(Dispatchers.IO) {
        val text = try {
            resolver.openInputStream(uri)?.use(::readLimited) ?: throw PlanovoFileException("Не удалось открыть файл")
        } catch (e: IOException) {
            throw PlanovoFileException("Не удалось прочитать файл: ${e.message}", e)
        } catch (e: SecurityException) {
            throw PlanovoFileException("Нет доступа к файлу — выберите его ещё раз", e)
        }
        PickedFile(displayName(uri), PlanovoFile.read(text))
    }

    /** Читает копию, сделанную перед заменой данных. */
    suspend fun read(copy: SafetyCopy): PickedFile = withContext(Dispatchers.IO) {
        PickedFile(copy.file.name, PlanovoFile.read(copy.file.readText()))
    }

    /** «Сохранить копию»: текущие данные — в файл, выбранный человеком. */
    suspend fun saveCopy(uri: Uri) = withContext(Dispatchers.IO) {
        val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("Не удалось создать файл")
        writeCopy(out)
    }

    /** Записать текст (выгрузка CSV) в файл, выбранный человеком. */
    suspend fun writeText(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("Не удалось создать файл")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /** Пишет текущие данные в [out] и закрывает его. */
    internal suspend fun writeCopy(out: OutputStream) = withContext(Dispatchers.IO) {
        out.use { stream ->
            val budget = repository.load() ?: throw IllegalStateException("Сохранять пока нечего — данных нет")
            stream.write(encode(budget).toByteArray(Charsets.UTF_8))
        }
    }

    /**
     * Заменить все данные на [budget] (импорт, восстановление, «Начать с нуля»).
     * Сначала текущие данные (если есть) сохраняются в копию во внутренней памяти — её и возвращаем.
     * Если в новых данных нет производственного календаря — подставляется встроенный календарь РФ.
     */
    suspend fun replaceWith(budget: Budget, reason: CopyReason): SafetyCopy? = withContext(Dispatchers.IO) {
        val current = repository.load()
        val copy = current?.let { safetyCopies.write(encode(it), reason) }
        repository.replaceAll(budget.withBuiltInCalendar())
        copy?.let { file -> safetyCopies.list().firstOrNull { it.file == file } }
    }

    /**
     * Копия текущих данных во внутренней памяти — перед семьёй (ТЗ «Planovo для двоих»: «Ничего не теряется»):
     * перед созданием семьи и перед тем, как данные телефона заменятся данными семьи. Данных нет — null.
     */
    suspend fun safetyCopy(reason: CopyReason): SafetyCopy? = withContext(Dispatchers.IO) {
        val current = repository.load() ?: return@withContext null
        val file = safetyCopies.write(encode(current), reason)
        safetyCopies.list().firstOrNull { it.file == file }
    }

    /** Имя файла для «Сохранить копию»: Planovo-2026-10-08.planovo.json. */
    fun suggestedName(at: LocalDateTime = LocalDateTime.now()): String =
        "Planovo-${at.toLocalDate()}${SafetyCopies.EXT}"

    private fun encode(budget: Budget): String =
        PlanovoFile.encode(budget, createdAt = LocalDateTime.now().withNano(0).toString(), source = appName)

    private fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    private fun readLimited(input: InputStream): String {
        val bytes = input.readBytes()
        if (bytes.size > MAX_BYTES) throw PlanovoFileException("Файл слишком большой для файла Planovo (${bytes.size / 1_048_576} МБ)")
        return bytes.toString(Charsets.UTF_8).removePrefix("﻿")
    }

    companion object {
        private const val MAX_BYTES = 32 * 1024 * 1024
    }
}
