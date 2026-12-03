package com.akenory.planovo.core

import com.akenory.planovo.core.io.Crashes
import com.akenory.planovo.core.wire.CrashReport
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Отчёты о сбоях (этап 14.5): без сумм, названий и заметок; одинаковые сбои — один отпечаток. */
class CrashesTest {
    private val android = """
        java.lang.IllegalStateException: Нет статьи «Еда домой» на 1 200 ₽, id=1733220000123
        	at com.akenory.planovo.core.calc.Forecast.build(Forecast.kt:123)
        	at com.akenory.planovo.core.calc.Forecast${'$'}lambda${'$'}3.invoke(Forecast.kt:88)
        	at com.akenory.planovo.ui.PlanovoModel.recalc(PlanovoModel.kt:301)
        	at androidx.compose.runtime.Recomposer.run(Recomposer.kt:1)
        Caused by: java.lang.NumberFormatException: For input string: "12345,67"
        	at java.lang.Integer.parseInt(Integer.java:615)
        	at com.akenory.planovo.core.text.AmountInput.parse(AmountInput.kt:40)
        	... 3 more
    """.trimIndent()

    @Test
    fun messagesLoseNumbersAndQuotedText() {
        assertEquals("Нет статьи «…» на # # ₽, id=#", Crashes.cleanMessage("Нет статьи «Еда домой» на 1 200 ₽, id=1733220000123"))
        assertEquals("For input string: «…»", Crashes.cleanMessage("For input string: \"12345,67\""))
        assertEquals("Key «…» is missing", Crashes.cleanMessage("Key 'name' is missing"))
        // Обрезанный текст с незакрытой кавычкой — дальше не берём.
        assertEquals("Unexpected JSON token at offset #: JSON input: {«…»:…", Crashes.cleanMessage("Unexpected JSON token at offset 12: JSON input: {\"name\":\"Еда до"))
        assertEquals("Письмо для …@… не ушло", Crashes.cleanMessage("Письмо для pasha@example.com не ушло"))
    }

    @Test
    fun stackKeepsCodePlacesAndCleansMessages() {
        val stack = Crashes.cleanStack(android)
        assertTrue(stack.startsWith("java.lang.IllegalStateException: Нет статьи «…» на # # ₽, id=#\n"))
        assertTrue("\tat com.akenory.planovo.core.calc.Forecast.build(Forecast.kt:123)" in stack)
        assertTrue("Caused by: java.lang.NumberFormatException: For input string: «…»" in stack)
        assertFalse("Еда" in stack)
        assertFalse("12345" in stack)
        assertFalse("1 200" in stack)
        assertEquals("java.lang.IllegalStateException", Crashes.errorClass(stack))
    }

    @Test
    fun longStackIsCut() {
        val long = "java.lang.StackOverflowError\n" + (1..400).joinToString("\n") { "\tat com.akenory.planovo.A.f(A.kt:$it)" }
        val stack = Crashes.cleanStack(long)
        assertEquals(Crashes.MAX_LINES + 1, stack.lines().size)
        assertTrue(stack.endsWith("… ещё строк: 251"))
        // Сервер чистит ещё раз — то же самое.
        assertEquals(stack, Crashes.cleanStack(stack))
    }

    @Test
    fun iPhoneFramesWithoutFolders() {
        val ios = """
            kotlin.IllegalStateException: Пусто
                at 0   iosApp   0x0000000104a3b2c4 kfun:kotlin.Throwable#<init>(kotlin.String?){} + 92 (/Users/runner/work/planovo/core/Throwable.kt:24:37)
                at 1   iosApp   0x0000000104a3c000 kfun:com.akenory.planovo.ui.ios.IosApp#start(){} + 120 (/Users/someone/Planovo/ui/src/iosMain/IosApp.kt:80:9)
        """.trimIndent()
        val stack = Crashes.cleanStack(ios)
        assertFalse("/Users/" in stack)
        assertTrue("(IosApp.kt:80:9)" in stack)
        assertEquals("com.akenory.planovo.ui.ios.IosApp#start", Crashes.frameKey(stack.lines()[2]))
    }

    @Test
    fun fingerprintIgnoresLineNumbersAndMessages() {
        val a = Crashes.fingerprint(Crashes.cleanStack(android))
        val moved = android.replace("Forecast.kt:123", "Forecast.kt:131").replace("lambda\$3", "lambda\$4").replace("Еда домой", "Кафе")
        assertEquals(a, Crashes.fingerprint(Crashes.cleanStack(moved)))
        assertEquals(16, a.length)
        val other = android.replace("Forecast.build", "Forecast.days")
        assertNotEquals(a, Crashes.fingerprint(Crashes.cleanStack(other)))
        assertEquals("com.akenory.planovo.core.calc.Forecast.build", Crashes.frameKey("\tat com.akenory.planovo.core.calc.Forecast.build(Forecast.kt:123)"))
    }

    @Test
    fun reportFromThrowable() {
        val error = IllegalStateException("Нет покупки с id=42", IllegalArgumentException("«Телевизор» за 50000"))
        val report = Crashes.report(error, "android", "0.13.0", 1300, "Samsung SM-F956B", "Android 15", Instant.parse("2026-12-03T10:00:00Z"))
        assertTrue(report.error.endsWith("IllegalStateException"), report.error)
        assertTrue(report.stack.startsWith(report.error + ": Нет покупки с id=#"))
        assertFalse("Телевизор" in report.stack)
        assertFalse("50000" in report.stack)
        assertEquals("2026-12-03T10:00:00Z", report.at)
        assertEquals(Crashes.fingerprint(report.stack), report.fingerprint)
    }

    @Test
    fun serverCleansAgain() {
        val raw = CrashReport("windows", "latest", -5, "Pixel \"Паша\"\n9", "Android 15", "2026-12-03T10:00:00Z", "x", android, "fake")
        val clean = Crashes.clean(raw)
        assertEquals("other", clean.platform)
        assertEquals("?", clean.version)
        assertEquals(0, clean.build)
        assertEquals("Pixel Паша9", clean.device)
        assertEquals("java.lang.IllegalStateException", clean.error)
        assertEquals(Crashes.fingerprint(Crashes.cleanStack(android)), clean.fingerprint)
        assertFalse("Еда" in clean.stack)
        assertEquals(clean, Crashes.clean(clean))
    }
}
