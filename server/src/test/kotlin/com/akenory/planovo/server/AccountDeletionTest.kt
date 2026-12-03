package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Удаление аккаунта (требование Apple, шаг 10.2): все телефоны выходят, человек уходит из семьи,
 * данные семьи остаются у остальных. 30 дней вход тем же способом возвращает аккаунт и семью;
 * потом аккаунт стирается, в истории изменений — «удалённый участник».
 */
class AccountDeletionTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    @Test
    fun partnerKeepsFamilyAndHistory() {
        server.withApp { client ->
            val dima = client.login(server, "dima@example.com", node = 101, name = "Дима")
            val marina = client.login(server, "marina@example.com", node = 201, name = "Марина")
            val family = client.postEmpty("/families", dima.token).body<FamilyInfo>()
            val code = client.postEmpty("/families/${family.id}/invites", dima.token).body<InviteInfo>().code
            client.postEmpty("/invites/$code/accept", marina.token)
            client.pushed(dima.token, change(1))

            assertEquals(HttpStatusCode.OK, client.deleteAuthed("/account", dima.token).status)
            // Телефоны Димы вышли; Марина — владелец, журнал на месте, автор пока известен.
            assertEquals(HttpStatusCode.Unauthorized, client.pull(dima.token).status)
            val left = client.getAuthed("/families/${family.id}", marina.token).body<FamilyInfo>()
            assertEquals(listOf(Member(marina.account.id, "Марина", owner = true)), left.members)
            assertEquals(dima.account.id, client.pulled(marina.token).changes.single().author)

            // Через 30 дней аккаунт стёрт: в истории автор пустой, изменение осталось.
            server.sql("UPDATE users SET deleted_at = now() - interval '31 days' WHERE id = ?", dima.account.id)
            assertEquals(1 to 0, server.db.tx { server.services.accounts.purge(it) })
            val after = client.pulled(marina.token).changes.single()
            assertNull(after.author)
            assertEquals(1, after.id)
            // Тот же адрес — уже новый человек без семьи.
            val again = client.login(server, "dima@example.com", node = 102)
            assertTrue(again.account.id != dima.account.id)
            assertNull(again.account.family)
        }
    }

    @Test
    fun loginWithin30DaysRestores() {
        server.withApp { client ->
            val dima = client.login(server, "dima@example.com", node = 101, name = "Дима")
            val family = client.postEmpty("/families", dima.token).body<FamilyInfo>()
            client.pushed(dima.token, change(1))
            client.deleteAuthed("/account", dima.token)
            // Последний участник ушёл — семья ждёт 30 дней.
            assertEquals(1, server.query("SELECT count(*) FROM families WHERE empty_since IS NOT NULL") { it.getInt(1) }.single())

            server.sql("UPDATE users SET deleted_at = now() - interval '20 days'")
            val back = client.login(server, "dima@example.com", node = 101)
            assertTrue(back.restored)
            assertEquals(dima.account.id, back.account.id)
            assertEquals(family.id, back.account.family)
            assertEquals("Дима", back.account.name)
            val info = client.getAuthed("/families/${family.id}", back.token).body<FamilyInfo>()
            assertEquals(listOf(Member(dima.account.id, "Дима", owner = true)), info.members)
            assertEquals(1, client.pulled(back.token).changes.size)
            assertEquals(0, server.query("SELECT count(*) FROM families WHERE empty_since IS NOT NULL") { it.getInt(1) }.single())
            // Чистка теперь ничего не трогает.
            assertEquals(0 to 0, server.db.tx { server.services.accounts.purge(it) })
        }
    }

    @Test
    fun appleAccountRestoresToo() {
        server.withApp { client ->
            suspend fun apple() = client.post("/auth/apple") {
                header(CLIENT_HEADER, "ios/0.1.0")
                contentType(ContentType.Application.Json)
                setBody(AppleRequest(server.apple.token("sub-m"), 201))
            }.body<LoginResponse>()
            val first = apple()
            client.deleteAuthed("/account", first.token)
            assertEquals(HttpStatusCode.Unauthorized, client.getAuthed("/account", first.token).status)
            val back = apple()
            assertTrue(back.restored)
            assertEquals(first.account.id, back.account.id)
        }
    }
}
