package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Семья (шаг 10.2): Дима создаёт семью, приглашает Марину кодом, она входит; права владельца,
 * выход, удаление семьи, защита кодов приглашений от перебора.
 */
class FamilyTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    private suspend fun HttpClient.createFamily(token: String): HttpResponse = postEmpty("/families", token)

    private suspend fun HttpClient.invite(token: String, family: Long): HttpResponse = postEmpty("/families/$family/invites", token)

    private suspend fun HttpClient.accept(token: String, code: String): HttpResponse = postEmpty("/invites/$code/accept", token)

    @Test
    fun dimaInvitesMarina() {
        server.withApp { client ->
            val dima = client.login(server, "dima@example.com", node = 101, name = "Дима")
            val marina = client.login(server, "marina@example.com", node = 201, name = "Марина")

            val family = client.createFamily(dima.token).body<FamilyInfo>()
            assertEquals(listOf(Member(dima.account.id, "Дима", owner = true)), family.members)
            assertEquals(0, family.head)
            assertEquals(family.id, client.getAuthed("/account", dima.token).body<AccountInfo>().family)
            // Вторая семья тому же человеку — нельзя.
            assertEquals("already_in_family", client.createFamily(dima.token).body<ErrorBody>().error)

            val invite = client.invite(dima.token, family.id).body<InviteInfo>()
            assertTrue(Regex("""\d{6}""").matches(invite.code), invite.code)
            assertEquals("https://planovo-app.ru/join/${invite.code}", invite.link)
            assertTrue(invite.expiresAt.endsWith("Z"))

            // До приглашения обмен Марине недоступен.
            assertEquals("no_family", client.pull(marina.token).body<ErrorBody>().error)
            val joined = client.accept(marina.token, invite.code).body<FamilyInfo>()
            assertEquals(
                listOf(Member(dima.account.id, "Дима", owner = true), Member(marina.account.id, "Марина", owner = false)),
                joined.members,
            )
            assertEquals(joined, client.getAuthed("/families/${family.id}", marina.token).body<FamilyInfo>())

            // Теперь у них общий журнал.
            client.pushed(dima.token, change(1))
            val pulled = client.pulled(marina.token)
            assertEquals(listOf(1L), pulled.changes.map { it.id })
            assertEquals(dima.account.id, pulled.changes.single().author)

            // Приглашение — один раз.
            val third = client.login(server, "guest@example.com", node = 301)
            assertEquals("invite_not_found", client.accept(third.token, invite.code).body<ErrorBody>().error)
            // Чужую семью не видно и не пригласить в неё.
            assertEquals(HttpStatusCode.NotFound, client.getAuthed("/families/${family.id}", third.token).status)
            assertEquals(HttpStatusCode.NotFound, client.invite(third.token, family.id).status)
            assertEquals(HttpStatusCode.NotFound, client.getAuthed("/families/999999", dima.token).status)
        }
    }

    @Test
    fun inviteRules() {
        server.withApp { client ->
            val dima = client.login(server, "dima@example.com", node = 101)
            val family = client.createFamily(dima.token).body<FamilyInfo>()
            // Сам себе: уже в этой семье — ответ «вы здесь», приглашение остаётся для другого.
            val own = client.invite(dima.token, family.id).body<InviteInfo>()
            assertEquals(family.id, client.accept(dima.token, own.code).body<FamilyInfo>().id)
            val marina = client.login(server, "marina@example.com", node = 201)
            assertEquals(HttpStatusCode.OK, client.accept(marina.token, own.code).status)

            // Просроченное — не подходит.
            val old = client.invite(dima.token, family.id).body<InviteInfo>()
            server.sql("UPDATE invites SET expires_at = now() - interval '1 minute' WHERE code = ?", old.code)
            val late = client.login(server, "late@example.com", node = 301)
            assertEquals("invite_not_found", client.accept(late.token, old.code).body<ErrorBody>().error)

            // Человек из другой семьи — сначала выйти.
            val other = client.login(server, "other@example.com", node = 401)
            client.createFamily(other.token)
            val fresh = client.invite(dima.token, family.id).body<InviteInfo>()
            assertEquals("already_in_family", client.accept(other.token, fresh.code).body<ErrorBody>().error)

            // Действующих приглашений — не больше пяти (одно уже есть — fresh).
            repeat(4) { assertEquals(HttpStatusCode.OK, client.invite(dima.token, family.id).status) }
            val sixth = client.invite(dima.token, family.id)
            assertEquals(HttpStatusCode.TooManyRequests, sixth.status)
            assertEquals("too_many_invites", sixth.body<ErrorBody>().error)
        }
    }

    @Test
    fun guessingCodesIsLimited() {
        server.withApp { client ->
            val dima = client.login(server, "dima@example.com", node = 101)
            val family = client.createFamily(dima.token).body<FamilyInfo>()
            val invite = client.invite(dima.token, family.id).body<InviteInfo>()
            val guesser = client.login(server, "guesser@example.com", node = 501)
            var tried = 0
            var n = 0
            while (tried < Families.MAX_FAILURES_USER) {
                val code = n.toString().padStart(6, '0').also { n++ }
                if (code == invite.code) continue
                assertEquals("invite_not_found", client.accept(guesser.token, code).body<ErrorBody>().error)
                tried++
            }
            // Дальше — «слишком часто», даже с верным кодом.
            val blocked = client.accept(guesser.token, invite.code)
            assertEquals(HttpStatusCode.TooManyRequests, blocked.status)
            // Через час — снова можно.
            server.sql("UPDATE invite_failures SET failed_at = failed_at - interval '61 minutes'")
            assertEquals(HttpStatusCode.OK, client.accept(guesser.token, invite.code).status)
            // Не цифры — тоже неудачная попытка, а не ошибка сервера.
            val other = client.login(server, "other@example.com", node = 601)
            assertEquals("invite_not_found", client.accept(other.token, "abc").body<ErrorBody>().error)
        }
    }

    @Test
    fun ownerAndMembers() {
        server.withApp { client ->
            val dima = client.login(server, "dima@example.com", node = 101, name = "Дима")
            val marina = client.login(server, "marina@example.com", node = 201, name = "Марина")
            val son = client.login(server, "son@example.com", node = 301, name = "Сын")
            val family = client.createFamily(dima.token).body<FamilyInfo>()
            for (who in listOf(marina, son)) client.accept(who.token, client.invite(dima.token, family.id).body<InviteInfo>().code)

            // Не владелец не убирает других и не удаляет семью.
            assertEquals("not_owner", client.deleteAuthed("/families/${family.id}/members/${son.account.id}", marina.token).body<ErrorBody>().error)
            assertEquals("not_owner", client.deleteAuthed("/families/${family.id}", marina.token).body<ErrorBody>().error)
            // Владелец убирает участника: аккаунт остаётся, обмен — нет.
            assertEquals(HttpStatusCode.OK, client.deleteAuthed("/families/${family.id}/members/${son.account.id}", dima.token).status)
            assertEquals("no_family", client.pull(son.token).body<ErrorBody>().error)
            assertEquals(null, client.getAuthed("/account", son.token).body<AccountInfo>().family)
            assertEquals("member_not_found", client.deleteAuthed("/families/${family.id}/members/${son.account.id}", dima.token).body<ErrorBody>().error)

            // Владелец вышел сам — владелец тот, кто в семье дольше.
            assertEquals(HttpStatusCode.OK, client.deleteAuthed("/families/${family.id}/members/${dima.account.id}", dima.token).status)
            val left = client.getAuthed("/families/${family.id}", marina.token).body<FamilyInfo>()
            assertEquals(listOf(Member(marina.account.id, "Марина", owner = true)), left.members)

            // Новый владелец удаляет семью со всем журналом.
            client.pushed(marina.token, change(1))
            assertEquals(HttpStatusCode.OK, client.deleteAuthed("/families/${family.id}", marina.token).status)
            assertEquals("no_family", client.pull(marina.token).body<ErrorBody>().error)
            assertEquals(0, server.query("SELECT count(*) FROM changes") { it.getInt(1) }.single())
            // Можно начать новую.
            assertEquals(HttpStatusCode.OK, client.createFamily(marina.token).status)
        }
    }

    @Test
    fun lastMemberLeavesFamilyIsPurgedLater() {
        server.withApp { client ->
            val dima = client.login(server, "dima@example.com", node = 101)
            val family = client.createFamily(dima.token).body<FamilyInfo>()
            client.pushed(dima.token, change(1))
            client.deleteAuthed("/families/${family.id}/members/${dima.account.id}", dima.token)
            // Пока не прошло 30 дней — семья и журнал на месте (ночные копии и т. п.).
            server.db.tx { server.services.accounts.purge(it) }
            assertEquals(1, server.query("SELECT count(*) FROM changes") { it.getInt(1) }.single())
            server.sql("UPDATE families SET empty_since = now() - interval '31 days'")
            assertEquals(0 to 1, server.db.tx { server.services.accounts.purge(it) })
            assertEquals(0, server.query("SELECT count(*) FROM families") { it.getInt(1) }.single())
            assertEquals(0, server.query("SELECT count(*) FROM changes") { it.getInt(1) }.single())
        }
    }
}
