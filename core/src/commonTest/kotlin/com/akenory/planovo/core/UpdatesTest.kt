package com.akenory.planovo.core

import com.akenory.planovo.core.io.Release
import com.akenory.planovo.core.io.UpdateCheck
import com.akenory.planovo.core.io.Updates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** «Есть новая версия» по релизам GitHub (этап 14.3). */
class UpdatesTest {
    private val latest = """
        {"url":"https://api.github.com/repos/AkenoryGit/planovo/releases/1","tag_name":"v0.13.0","name":"Planovo 0.13.0",
         "draft":false,"prerelease":false,
         "assets":[{"name":"notes.txt","browser_download_url":"https://example.com/notes.txt"},
                   {"name":"Planovo-0.13.0.apk","browser_download_url":"https://github.com/AkenoryGit/planovo/releases/download/v0.13.0/Planovo-0.13.0.apk"}],
         "body":"# Planovo 0.13.0\n\n## Что нового\n- **Есть новая версия** — само\n- Отчёты о сбоях\n"}
    """.trimIndent()

    @Test
    fun versionCodeLikeGradle() {
        assertEquals(1300, Updates.versionCode("0.13.0"))
        assertEquals(1300, Updates.versionCode("v0.13.0"))
        assertEquals(10203, Updates.versionCode("1.2.3"))
        assertEquals(1201, Updates.versionCode(" v0.12.1 "))
        assertNull(Updates.versionCode("latest-build"))
        assertNull(Updates.versionCode("0.13"))
        assertNull(Updates.versionCode("0.100.0"))
    }

    @Test
    fun parsesRelease() {
        val release = Updates.parse(latest)!!
        assertEquals("0.13.0", release.version)
        assertEquals(1300, release.code)
        assertEquals("https://github.com/AkenoryGit/planovo/releases/download/v0.13.0/Planovo-0.13.0.apk", release.apkUrl)
        assertEquals("Есть новая версия — само\nОтчёты о сбоях", Updates.shortNotes(release.notes))
    }

    @Test
    fun noApkMeansPageLink() {
        val release = Updates.parse("""{"tag_name":"v0.13.1","assets":[]}""")!!
        assertNull(release.apkUrl)
        assertEquals("", release.notes)
    }

    @Test
    fun checkComparesWithOwnCode() {
        assertEquals(UpdateCheck.Available(Updates.parse(latest)!!), Updates.check(1200, latest))
        assertEquals(UpdateCheck.Fresh, Updates.check(1300, latest))
        assertEquals(UpdateCheck.Fresh, Updates.check(1400, latest))
        assertEquals(UpdateCheck.Failed, Updates.check(1200, null))
        assertEquals(UpdateCheck.Failed, Updates.check(1200, "<html>rate limit</html>"))
        assertEquals(UpdateCheck.Failed, Updates.check(1200, """{"message":"Not Found"}"""))
        assertEquals(UpdateCheck.Failed, Updates.check(1200, """{"tag_name":"latest-build"}"""))
    }

    @Test
    fun dueOncePerDay() {
        val day = Updates.DAY_MILLIS
        assertTrue(Updates.due(0, 5 * day))
        assertFalse(Updates.due(5 * day, 5 * day + day - 1))
        assertTrue(Updates.due(5 * day, 6 * day))
        assertTrue(Updates.due(6 * day, 5 * day)) // часы перевели назад
    }

    @Test
    fun releaseEquality() {
        assertEquals(Release("0.13.0", 1300, null, ""), Updates.parse("""{"tag_name":"v0.13.0"}"""))
    }
}
