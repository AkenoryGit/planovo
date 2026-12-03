package com.akenory.planovo.ui

import com.akenory.planovo.core.io.UpdateCheck
import com.akenory.planovo.core.io.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Есть новая версия» (этап 14.3): сама — раз в сутки, по кнопке — сразу; «Позже» — до следующей версии. */
class UpdateCheckerTest {
    private class FakeSource(var response: String?) : UpdateSource {
        var calls = 0
        override val currentCode = 1200
        override suspend fun latestRelease(): String? {
            calls++
            return response
        }
        override var lastCheckMillis = 0L
        override var laterCode = 0
    }

    private fun release(tag: String) = """{"tag_name":"$tag","assets":[{"name":"Planovo.apk","browser_download_url":"https://x/a.apk"}]}"""

    private var now = 10 * Updates.DAY_MILLIS
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun autoOncePerDayAndCard() {
        val source = FakeSource(release("v0.13.0"))
        val checker = UpdateChecker(scope, source) { now }
        checker.auto()
        assertEquals("0.13.0", checker.state.value.card?.version)
        assertEquals("https://x/a.apk", checker.state.value.card?.apkUrl)
        assertEquals(now, source.lastCheckMillis)
        checker.auto()
        assertEquals(1, source.calls)
        now += Updates.DAY_MILLIS
        checker.auto()
        assertEquals(2, source.calls)
    }

    @Test
    fun laterHidesUntilNextVersion() {
        val source = FakeSource(release("v0.13.0"))
        val checker = UpdateChecker(scope, source) { now }
        checker.auto()
        checker.later()
        assertNull(checker.state.value.card)
        assertEquals(1300, source.laterCode)
        assertEquals("Есть Planovo 0.13.0", checker.state.value.status)
        now += Updates.DAY_MILLIS
        checker.auto()
        assertNull(checker.state.value.card)
        // По кнопке — показываем и отложенную.
        checker.manual()
        assertEquals("0.13.0", checker.state.value.card?.version)
        source.response = release("v0.13.1")
        now += Updates.DAY_MILLIS
        checker.later()
        checker.auto()
        assertEquals("0.13.1", checker.state.value.card?.version)
    }

    @Test
    fun freshAndFailed() {
        val source = FakeSource(release("v0.12.0"))
        val checker = UpdateChecker(scope, source) { now }
        checker.manual()
        assertEquals(UpdateCheck.Fresh, checker.state.value.result)
        assertEquals("Стоит последняя версия", checker.state.value.status)
        assertFalse(checker.state.value.checking)
        source.response = null
        now += Updates.DAY_MILLIS
        checker.auto()
        // Сама не смогла — прежний итог остаётся, срок не сдвигается.
        assertEquals(UpdateCheck.Fresh, checker.state.value.result)
        assertEquals(10 * Updates.DAY_MILLIS, source.lastCheckMillis)
        checker.manual()
        assertEquals(UpdateCheck.Failed, checker.state.value.result)
        assertTrue(checker.state.value.status!!.startsWith("Не удалось проверить"))
    }

    @Test
    fun offWithoutSource() {
        val checker = UpdateChecker(scope, null) { now }
        checker.auto()
        checker.manual()
        assertFalse(checker.state.value.enabled)
        assertNull(checker.state.value.result)
    }
}
