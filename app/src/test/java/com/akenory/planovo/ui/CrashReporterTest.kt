package com.akenory.planovo.ui

import com.akenory.planovo.client.ApiError
import com.akenory.planovo.core.wire.CrashReport
import com.akenory.planovo.sync.TextFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Отчёты о сбоях (этап 14.5): вопрос при запуске, «Отправить» — в очередь и на сервер, «Не надо» — забыть. */
class CrashReporterTest {
    private val report = CrashReport(
        "android", "0.13.0", 1300, "Pixel 9", "Android 15", "2026-12-03T10:00:00Z", "java.lang.IllegalStateException",
        "java.lang.IllegalStateException: Пусто\n\tat com.akenory.planovo.A.b(A.kt:1)", "0123456789abcdef",
    )

    private class FakeStore(var pendingReport: CrashReport? = null, var queuedReport: CrashReport? = null) : CrashStore {
        val sent = mutableListOf<CrashReport>()
        var failWith: Exception? = null
        override fun pending() = pendingReport
        override fun clearPending() {
            pendingReport = null
        }
        override fun queued() = queuedReport
        override fun queue(report: CrashReport?) {
            queuedReport = report
        }
        override suspend fun send(report: CrashReport) {
            failWith?.let { throw it }
            sent += report
        }
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val messages = mutableListOf<String>()

    @Test
    fun asksAfterCrashAndSends() {
        val store = FakeStore(pendingReport = report)
        val reporter = CrashReporter(scope, store) { messages += it }
        reporter.start()
        assertEquals(report, reporter.asking.value)
        reporter.send()
        assertNull(reporter.asking.value)
        assertEquals(listOf(report), store.sent)
        assertNull(store.pendingReport)
        assertNull(store.queuedReport)
        assertEquals(listOf("Отчёт отправлен — спасибо"), messages)
    }

    @Test
    fun offlineWaitsForNextStart() {
        val store = FakeStore(pendingReport = report).apply { failWith = ApiError(0, ApiError.OFFLINE, "Нет связи") }
        CrashReporter(scope, store) { messages += it }.apply {
            start()
            send()
        }
        assertEquals(report, store.queuedReport)
        assertEquals(listOf("Нет связи — отчёт отправится при следующем открытии"), messages)
        // Следующий запуск: связь есть — уходит молча, вопроса нет.
        store.failWith = null
        val next = CrashReporter(scope, store) { messages += it }
        next.start()
        assertNull(next.asking.value)
        assertEquals(listOf(report), store.sent)
        assertNull(store.queuedReport)
        assertEquals(1, messages.size)
    }

    @Test
    fun serverRefusalIsNotRepeated() {
        val store = FakeStore(queuedReport = report).apply { failWith = ApiError(400, "bad_request", "Неверный запрос") }
        CrashReporter(scope, store).start()
        assertNull(store.queuedReport)
        val busy = FakeStore(queuedReport = report).apply { failWith = ApiError(429, "too_many", "Слишком часто") }
        CrashReporter(scope, busy).start()
        assertEquals(report, busy.queuedReport)
    }

    @Test
    fun dismissForgets() {
        val store = FakeStore(pendingReport = report)
        val reporter = CrashReporter(scope, store)
        reporter.start()
        reporter.dismiss()
        assertNull(reporter.asking.value)
        assertNull(store.pendingReport)
        assertTrue(store.sent.isEmpty())
    }

    private class MemoryFile(var text: String? = null) : TextFile {
        override fun read() = text
        override fun write(text: String) {
            this.text = text
        }
        override fun append(text: String) {
            this.text = this.text.orEmpty() + text
        }
        override fun size() = text?.length?.toLong() ?: 0L
        override fun delete() {
            text = null
        }
    }

    @Test
    fun fileStoreRecordsWithoutData() {
        val pending = MemoryFile()
        val queued = MemoryFile()
        val store = FileCrashStore(
            pending, queued, CrashDevice("android", "0.13.0", 1300, "Samsung SM-F956B", "Android 15 (API 35)"),
            api = { error("сеть в тесте не нужна") },
            now = { Instant.parse("2026-12-03T10:00:00Z") },
        )
        store.record(IllegalStateException("Нет статьи «Еда домой» на 1200 ₽"))
        val got = store.pending()
        assertNotNull(got)
        assertEquals("android", got!!.platform)
        assertEquals(1300, got.build)
        assertEquals("2026-12-03T10:00:00Z", got.at)
        assertTrue(got.stack.startsWith("java.lang.IllegalStateException: Нет статьи «…» на # ₽"))
        assertFalse("Еда" in pending.text!!)
        assertFalse("1200" in pending.text!!)
        store.queue(got)
        assertEquals(got, store.queued())
        store.queue(null)
        assertNull(queued.text)
        // Испорченный файл — как будто его нет.
        pending.text = "{не json"
        assertNull(store.pending())
        assertNull(pending.text)
    }
}
