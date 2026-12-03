package com.akenory.planovo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.akenory.planovo.client.ApiError
import com.akenory.planovo.client.PlanovoApi
import com.akenory.planovo.core.io.Crashes
import com.akenory.planovo.core.wire.CrashReport
import com.akenory.planovo.core.wire.Wire
import com.akenory.planovo.sync.TextFile
import com.akenory.planovo.ui.components.NoteDialog
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/**
 * Отчёты о сбоях (этап 14.5): что даёт платформа. Обработчик сбоя (Android — `Thread`, iPhone —
 * `setUnhandledExceptionHook`) кладёт отчёт ([com.akenory.planovo.core.io.Crashes.report]) в файл; при следующем
 * запуске приложение спрашивает, отправить ли его.
 */
interface CrashStore {
    /** Отчёт о прошлом сбое, о котором ещё не спросили; null — сбоя не было. */
    fun pending(): CrashReport?

    /** Спросили — файл больше не нужен. */
    fun clearPending()

    /** Отчёт, который согласились отправить, но он ещё не ушёл (нет сети); null — нет. */
    fun queued(): CrashReport?

    /** Положить в очередь на отправку; null — очередь пуста (ушёл). */
    fun queue(report: CrashReport?)

    /** Отправить на сервер (`POST /crash`); ошибки — [ApiError]. */
    suspend fun send(report: CrashReport)
}

/** Откуда отчёт: платформа (`android`, `ios`), версия и номер сборки, модель телефона и система. */
data class CrashDevice(val platform: String, val version: String, val build: Int, val device: String, val os: String)

/**
 * Отчёты в файлах телефона (как вход в семью — без копии в облако): [pendingFile] — последний сбой, о котором ещё
 * не спросили; [queuedFile] — согласились отправить, но ещё не ушёл. Отправка — [api] (без входа).
 */
class FileCrashStore(
    private val pendingFile: TextFile,
    private val queuedFile: TextFile,
    private val device: CrashDevice,
    private val now: () -> Instant = { Clock.System.now() },
    // Последним — чтобы лямбдой после скобок: FileCrashStore(…) { api }.
    private val api: () -> PlanovoApi,
) : CrashStore {
    /** Из обработчика сбоя (приложение сейчас закроется): отчёт — в файл. Сам ничего не бросает. */
    fun record(error: Throwable) {
        runCatching {
            val d = device
            val report = Crashes.report(error, d.platform, d.version, d.build, d.device, d.os, now())
            pendingFile.write(Wire.json.encodeToString(CrashReport.serializer(), report))
        }
    }

    override fun pending(): CrashReport? = read(pendingFile)

    override fun clearPending() = pendingFile.delete()

    override fun queued(): CrashReport? = read(queuedFile)

    override fun queue(report: CrashReport?) {
        if (report == null) queuedFile.delete() else queuedFile.write(Wire.json.encodeToString(CrashReport.serializer(), report))
    }

    override suspend fun send(report: CrashReport) {
        api().crash(report)
    }

    /** Файл не читается (сбой посреди записи, старая версия) — как будто его нет, и он больше не нужен. */
    private fun read(file: TextFile): CrashReport? {
        val text = file.read() ?: return null
        return runCatching { Wire.json.decodeFromString(CrashReport.serializer(), text) }.getOrElse {
            file.delete()
            null
        }
    }
}

/**
 * Вопрос «Отправить отчёт?» и отправка. [start] — при запуске: отчёт в очереди — отправить, новый сбой — спросить.
 * «Отправить» — в очередь и сразу на сервер; нет связи — уйдёт при следующем открытии. «Не надо» — забыть.
 */
class CrashReporter(
    private val scope: CoroutineScope,
    private val store: CrashStore?,
    private val message: (String) -> Unit = {},
) {
    private val _asking = MutableStateFlow<CrashReport?>(null)

    /** Отчёт, о котором спрашиваем; null — вопроса нет. */
    val asking: StateFlow<CrashReport?> = _asking.asStateFlow()

    fun start() {
        val s = store ?: return
        runCatching { s.queued() }.getOrNull()?.let { deliver(it, quiet = true) }
        _asking.value = runCatching { s.pending() }.getOrNull()
    }

    fun send() {
        val report = _asking.value ?: return
        _asking.value = null
        store?.run {
            queue(report)
            clearPending()
        }
        deliver(report, quiet = false)
    }

    fun dismiss() {
        _asking.value = null
        store?.clearPending()
    }

    private fun deliver(report: CrashReport, quiet: Boolean) {
        val s = store ?: return
        scope.launch {
            try {
                s.send(report)
                s.queue(null)
                if (!quiet) message("Отчёт отправлен — спасибо")
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                // Сервер отказал по сути (не связь и не «слишком часто») — повторять незачем.
                if (!e.offline && e.status in 400..499 && e.status != 429) s.queue(null)
                if (!quiet) message("Нет связи — отчёт отправится при следующем открытии")
            } catch (e: Exception) {
                if (!quiet) message("Нет связи — отчёт отправится при следующем открытии")
            }
        }
    }
}

/**
 * «В прошлый раз Planovo закрылся с ошибкой» (этап 14.5): «Отправить» / «Не надо»; «Что в отчёте» — сам текст
 * (без сумм и названий: числа — «#», текст в кавычках убран).
 */
@Composable
fun CrashAsk(report: CrashReport, onSend: () -> Unit, onDismiss: () -> Unit) {
    var details by rememberSaveable { mutableStateOf(false) }
    val n = LocalNotebook.current
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text("Planovo закрылся с ошибкой") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("В прошлый раз Planovo закрылся с ошибкой. Отправить отчёт, чтобы её исправили? В нём нет сумм, названий и заметок — только версия, телефон и место ошибки в коде.")
                PenButton(onClick = { details = !details }) { Text(if (details) "Скрыть отчёт" else "Что в отчёте") }
                if (details) {
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                        Text(
                            reportText(report),
                            style = MoneyText.caption.copy(fontWeight = FontWeight.Normal),
                            color = n.pencil,
                        )
                    }
                }
            }
        },
        confirmButton = { PenButton(onClick = onSend) { Text("Отправить") } },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Не надо") } },
    )
}

/** Отчёт глазами человека — ровно то, что уйдёт на сервер. */
fun reportText(report: CrashReport): String = buildString {
    appendLine("Planovo ${report.version} (${report.build}), ${report.platform}")
    appendLine("${report.device} · ${report.os}")
    appendLine(report.at)
    appendLine()
    append(report.stack)
}
