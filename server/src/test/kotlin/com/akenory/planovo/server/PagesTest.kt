package com.akenory.planovo.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Страницы сайта: ссылка-приглашение без приложения и коды в журнале сервера. */
class PagesTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    @Test
    fun invitePage() {
        server.withApp { client ->
            val page = client.get("/join/123456")
            assertEquals(HttpStatusCode.OK, page.status)
            assertEquals(ContentType.Text.Html, page.contentType()?.withoutParameters())
            val html = page.bodyAsText()
            assertTrue("123&nbsp;456" in html, html)
            assertTrue("noindex" in html)
            assertFalse("http://" in html || "https://" in html, "на странице нет внешних ссылок и шрифтов")
            assertEquals(HttpStatusCode.NotFound, client.get("/join/12345").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/join/abcdef").status)
            assertEquals(HttpStatusCode.OK, client.get("/").status)
        }
    }

    @Test
    fun codesAreMaskedInLog() {
        assertEquals("/invites/******/accept", maskCodes("/invites/123456/accept"))
        assertEquals("/join/******", maskCodes("/join/654321"))
        assertEquals("/sync/pull", maskCodes("/sync/pull"))
        assertEquals("/families/5/invites", maskCodes("/families/5/invites"))
    }
}
