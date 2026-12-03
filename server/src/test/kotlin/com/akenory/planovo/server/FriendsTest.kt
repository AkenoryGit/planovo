package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Друзья (этап 21) на выдуманных семьях: Паша с Аней и Коля с Олей дружат по приглашению, видят только ранги
 * и шаги; вызов месяца — «держится» или «сорвался»; карточку можно спрятать; без семьи друзей нет.
 */
class FriendsTest {
    private val server = TestServer()

    @AfterTest
    fun close() = server.close()

    private suspend fun HttpClient.card(token: String, card: FriendCardRequest): HttpResponse = put("/friends/card") {
        auth(token)
        contentType(ContentType.Application.Json)
        setBody(card)
    }

    private suspend fun HttpClient.friends(token: String, month: String? = null): FriendsInfo =
        getAuthed("/friends" + (month?.let { "?month=$it" } ?: ""), token).body()

    @Test
    fun familiesBecomeFriendsAndSeeOnlyRanks() {
        server.withApp { client ->
            val pasha = server.family(people = 2)
            val kolya = server.family(people = 2)
            val a = pasha.tokens[0]
            val b = kolya.tokens[0]

            client.card(a, FriendCardRequest("Паша и Аня", 1, 4, 17, "2026-12", 2))
            client.card(b, FriendCardRequest("Коля и Оля", 3, 1, 10, "2026-12", 1))
            // Пока не друзья — видна только своя карточка.
            assertEquals(listOf("Паша и Аня"), client.friends(a).cards.map { it.name })

            val invite = client.postEmpty("/friends/invites", a).body<InviteInfo>()
            assertEquals("https://planovo-app.ru/friend/${invite.code}", invite.link)
            // Своё приглашение себе не подходит.
            assertEquals("bad_request", client.postEmpty("/friends/invites/${invite.code}/accept", pasha.tokens[1]).body<ErrorBody>().error)
            val joined = client.postEmpty("/friends/invites/${invite.code}/accept", b).body<FriendsInfo>()
            assertEquals(listOf("Коля и Оля", "Паша и Аня"), joined.cards.map { it.name }, "по рангу")
            assertTrue(joined.cards.single { it.name == "Коля и Оля" }.me)
            // Второй раз код не подходит.
            assertEquals("invite_not_found", client.postEmpty("/friends/invites/${invite.code}/accept", b).body<ErrorBody>().error)

            // Аня видит то же, что Паша: дружит семья.
            val anya = client.friends(pasha.tokens[1])
            assertEquals(2, anya.cards.size)
            assertTrue(anya.sharing)

            // Спрятались — друзья нас не видят, но дружба остаётся.
            client.deleteAuthed("/friends/card", b)
            assertEquals(listOf("Паша и Аня"), client.friends(a).cards.map { it.name })
            assertFalse(client.friends(b).sharing)
            client.card(b, FriendCardRequest("Коля и Оля", 3, 2, 10, "2026-12", 2))
            assertEquals(2, client.friends(a).cards.size)

            // Убрали из друзей.
            client.deleteAuthed("/friends/${kolya.id}", a)
            assertEquals(1, client.friends(a).cards.size)
        }
    }

    @Test
    fun challengeShowsOnlyHoldingOrFailed() {
        server.withApp { client ->
            val pasha = server.family(people = 1)
            val kolya = server.family(people = 1)
            val stranger = server.family(people = 1)
            val a = pasha.tokens[0]
            val b = kolya.tokens[0]
            client.card(a, FriendCardRequest("Паша и Аня", 1, 4, 17, "2026-12", 2))
            client.card(b, FriendCardRequest("Коля и Оля", 3, 1, 10, "2026-12", 1))
            val code = client.postEmpty("/friends/invites", a).body<InviteInfo>().code
            client.postEmpty("/friends/invites/$code/accept", b)

            val ch = client.postJson("/challenges", a, ChallengeRequest("Декабрь без доставки еды", "2026-12")).body<ChallengeInfo>()
            assertTrue(ch.mine)
            assertEquals(listOf(ChallengeMember(pasha.id, "Паша и Аня", false)), ch.members)

            client.postEmpty("/challenges/${ch.id}/join", b)
            client.postJson("/challenges/${ch.id}/state", b, ChallengeStateRequest(failed = true))
            val seen = client.friends(a, "2026-12").challenges.single()
            assertEquals(listOf(false, true), seen.members.map { it.failed })
            assertFalse(client.friends(b, "2026-12").challenges.single().mine)
            // Другой месяц — вызовов нет.
            assertTrue(client.friends(a, "2027-01").challenges.isEmpty())
            // Чужой семье вызов не виден.
            assertEquals("challenge_not_found", client.postEmpty("/challenges/${ch.id}/join", stranger.tokens[0]).body<ErrorBody>().error)
        }
    }

    @Test
    fun withoutFamilyNoFriends() {
        server.withApp { client ->
            val token = server.loner()
            assertEquals("no_family", client.getAuthed("/friends", token).body<ErrorBody>().error)
        }
    }
}
