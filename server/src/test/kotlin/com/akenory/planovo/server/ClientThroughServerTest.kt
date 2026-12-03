package com.akenory.planovo.server

import com.akenory.planovo.client.ApiError
import com.akenory.planovo.client.PlanovoApi
import com.akenory.planovo.client.Syncer
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import io.ktor.client.HttpClient
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Шаг 11.1 глазами приложения: настоящий клиент (`PlanovoApi`, модуль client) против настоящего сервера.
 * Дима входит по коду, создаёт семью из своих данных и приглашает Марину; Марина входит по приглашению
 * и собирает из журнала семьи тот же бюджет; дальше их правки доходят друг до друга.
 */
class ClientThroughServerTest {
    private val server = TestServer()
    private var time = 1_791_800_000_000L

    @AfterTest
    fun close() = server.close()

    private val dimaData = Budget(
        account = Account(LocalDate(2026, 10, 1), Money.rub(-171_593), Money.rub(180_000)),
        sections = listOf(Section(1, "Доходы", SectionKind.INCOME, 0), Section(2, "Повседневные", SectionKind.EXPENSE, 1)),
        categories = listOf(Category(10, 1, "Зарплата"), Category(20, 2, "Продукты"), Category(21, 2, "Кофе", parentId = 20)),
    )

    /** Вход по коду, как в приложении: код из письма (подставная почта сервера), имя при первом входе. */
    private suspend fun signIn(http: HttpClient, email: String, node: Long, name: String): Pair<PlanovoApi, Long> {
        var token: String? = null
        val api = PlanovoApi(http, "http://localhost", ANDROID) { token }
        val sent = api.requestCode(email)
        assertEquals(60, sent.retryAfter)
        val login = api.verify(email, server.mailer.code(email), node, name)
        token = login.token
        assertEquals(name, login.account.name)
        return api to login.account.id
    }

    @Test
    fun familyFromDimaDataReachesMarina() = server.withApp { _ ->
        val http = createClient { }
        val (dimaApi, dimaId) = signIn(http, "dima@example.ru", 101, "Дима")
        assertNull(dimaApi.account().family, "пока без семьи")

        // Дима: «Создать семью из своих данных» — семья на сервере, снимок бюджета — первой записью журнала.
        val family = dimaApi.createFamily()
        assertEquals(listOf(dimaId), family.members.map { it.id })
        assertTrue(family.members.single().owner)
        val dima = MemoryPhone(101, dimaData) { time }
        dima.startFamily()
        val first = Syncer(dimaApi, dima).sync()
        assertEquals(1, first.sent)
        assertEquals(1L, first.head)
        assertTrue(dima.outbox.isEmpty())

        val invite = dimaApi.invite(family.id)
        assertEquals(6, invite.code.length)
        assertTrue(invite.link.endsWith("/join/${invite.code}"))

        // Марина: вход, приглашение, бюджет семьи из журнала.
        val (marinaApi, marinaId) = signIn(http, "marina@example.ru", 201, "Марина")
        val joined = marinaApi.accept(invite.code.chunked(3).joinToString(" ")) // цифры с пробелом — как набирают
        assertEquals(family.id, joined.id)
        assertEquals(listOf("Дима", "Марина"), joined.members.map { it.name })
        assertEquals(family.id, marinaApi.account().family)
        val marina = MemoryPhone(201) { time + 5_000 }
        marina.join(Syncer(marinaApi, marina).journal())
        assertEquals(dimaData, marina.budget, "у Марины данные Димы")
        assertEquals(1L, marina.cursor)

        // Марина вносит трату — Дима её получает.
        time += 60_000
        marina.edit(marina.budget.addOneOff(LocalDate(2026, 10, 12), Money.rub(350), 21, "капучино", LocalDate(2026, 10, 12)))
        assertEquals(1, Syncer(marinaApi, marina).sync().sent)
        val got = Syncer(dimaApi, dima).sync()
        assertEquals(1, got.received)
        assertEquals(marina.budget, dima.budget)
        assertEquals("капучино", dima.budget.oneOffs.single().note)
        // Автор изменения в журнале — человек, а не телефон.
        assertEquals(marinaId, dimaApi.pull(1).changes.single().author)

        // Ещё раз — ничего нового.
        assertEquals(0, Syncer(dimaApi, dima).sync().received)
    }

    /** Шаг 12.4: Марина на iPhone входит с Apple — без письма; имя Apple даёт один раз, потом можно поменять. */
    @Test
    fun appleSignInThroughClient() = server.withApp { _ ->
        val http = createClient { }
        var token: String? = null
        val api = PlanovoApi(http, "http://localhost", "ios/0.1.0") { token }
        val first = api.apple(server.apple.token("apple-marina", email = "marina@privaterelay.appleid.com"), node = 301, name = "Марина")
        token = first.token
        assertTrue(first.account.apple)
        assertEquals("Марина", first.account.name)
        assertEquals(first.account, api.account())

        // Второй вход (другой телефон) — Apple имени уже не даёт, человек тот же, имя осталось.
        val again = api.apple(server.apple.token("apple-marina"), node = 302)
        assertEquals(first.account.id, again.account.id)
        assertEquals("Марина", again.account.name)

        // Вход без имени — подпись можно задать потом.
        val nameless = api.apple(server.apple.token("apple-new"), node = 303)
        token = nameless.token
        assertEquals("", nameless.account.name)
        assertEquals("Мариша", api.rename("Мариша").name)

        // Чужой токен (не от Apple) — понятная ошибка.
        val e = assertFailsWith<ApiError> { api.apple("не.токен.apple", node = 304) }
        assertEquals(401, e.status)
    }

    @Test
    fun humanErrors() = server.withApp { _ ->
        val http = createClient { }
        val api = PlanovoApi(http, "http://localhost", ANDROID)
        api.requestCode("dima@example.ru")
        val wrong = assertFailsWith<ApiError> { api.verify("dima@example.ru", "000000", 101) }
        assertTrue(wrong.code == "wrong_code" || wrong.code == "code_expired", wrong.code)
        assertTrue(wrong.message.isNotBlank())

        val again = assertFailsWith<ApiError> { api.requestCode("dima@example.ru") }
        assertEquals("too_many", again.code)
        assertNotNull(again.retryAfter)

        val noToken = assertFailsWith<ApiError> { api.account() }
        assertTrue(noToken.signedOut)

        val (dimaApi, _) = signIn(http, "dima2@example.ru", 102, "Дима")
        val notInFamily = assertFailsWith<ApiError> { dimaApi.pull(0) }
        assertEquals("no_family", notInFamily.code)
        val badInvite = assertFailsWith<ApiError> { dimaApi.accept("999999") }
        assertEquals("invite_not_found", badInvite.code)
        assertEquals("Код не подошёл: проверьте цифры или попросите новый", badInvite.message)

        val old = PlanovoApi(http, "http://localhost", "android/0.9.0")
        val update = assertFailsWith<ApiError> { old.requestCode("x@example.ru") }
        assertEquals("update_required", update.code)

        assertEquals("ok", api.health().status)
    }

    /** Шаг 11.2: «есть новое» по WebSocket глазами приложения — номер при подключении и после каждой чужой правки. */
    @Test
    fun liveTellsAboutNewChanges() = server.withApp { _ ->
        val http = createClient { }
        val (dimaApi, _) = signIn(http, "dima@example.ru", 101, "Дима")
        val family = dimaApi.createFamily()
        val dima = MemoryPhone(101, dimaData) { time }
        dima.startFamily()
        Syncer(dimaApi, dima).sync()
        val (marinaApi, _) = signIn(http, "marina@example.ru", 201, "Марина")
        marinaApi.accept(dimaApi.invite(family.id).code)
        val marina = MemoryPhone(201) { time + 5_000 }
        marina.join(Syncer(marinaApi, marina).journal())

        val heads = MutableStateFlow(0L)
        coroutineScope {
            val listening = launch { marinaApi.live { heads.value = it } }
            withTimeout(5_000) { heads.first { it == 1L } } // сразу при подключении — последний номер
            time += 60_000
            dima.edit(dima.budget.addOneOff(LocalDate(2026, 10, 12), Money.rub(1_200), 20, "продукты", LocalDate(2026, 10, 12)))
            Syncer(dimaApi, dima).sync()
            withTimeout(5_000) { heads.first { it == 2L } }
            // Марина забирает по сигналу — и видит трату Димы.
            assertEquals(1, Syncer(marinaApi, marina).sync().received)
            assertEquals(dima.budget, marina.budget)
            listening.cancel()
        }
    }

    @Test
    fun liveExplainsWhyItClosed() = server.withApp { _ ->
        val http = createClient { }
        val stranger = PlanovoApi(http, "http://localhost", ANDROID) { "pv1_" + "x".repeat(43) }
        val signedOut = assertFailsWith<ApiError> { withTimeout(5_000) { stranger.live { } } }
        assertEquals(401, signedOut.status)
        assertTrue(signedOut.signedOut)
        assertEquals("Вход устарел — войдите снова", signedOut.message)

        val (lonely, _) = signIn(http, "lonely@example.ru", 301, "Один")
        val noFamily = assertFailsWith<ApiError> { withTimeout(5_000) { lonely.live { } } }
        assertEquals(403, noFamily.status)
        assertEquals("no_family", noFamily.code)
        assertEquals("Этот телефон больше не в семье", noFamily.message)
    }

    /** Шаг 11.3: убрать участника, выйти самому, удалить семью и аккаунт — глазами приложения. */
    @Test
    fun leaveRemoveAndDelete() = server.withApp { _ ->
        val http = createClient { }
        val (dimaApi, dimaId) = signIn(http, "dima@example.ru", 101, "Дима")
        val family = dimaApi.createFamily()
        val (marinaApi, marinaId) = signIn(http, "marina@example.ru", 201, "Марина")
        marinaApi.accept(dimaApi.invite(family.id).code)

        // Владелец убирает Марину — её телефон узнаёт об этом при следующем обмене.
        dimaApi.removeMember(family.id, marinaId)
        assertEquals(listOf(dimaId), dimaApi.family(family.id).members.map { it.id })
        val gone = assertFailsWith<ApiError> { marinaApi.pull(0) }
        assertEquals(403, gone.status)
        assertEquals("no_family", gone.code)
        assertNull(marinaApi.account().family)

        // Снова по приглашению — и выходит сама.
        marinaApi.accept(dimaApi.invite(family.id).code)
        marinaApi.removeMember(family.id, marinaId)
        assertNull(marinaApi.account().family)
        // Не владелец не может убрать другого.
        marinaApi.accept(dimaApi.invite(family.id).code)
        assertEquals("not_owner", assertFailsWith<ApiError> { marinaApi.removeMember(family.id, dimaId) }.code)
        assertEquals("not_owner", assertFailsWith<ApiError> { marinaApi.deleteFamily(family.id) }.code)

        // Владелец удаляет семью — у всех «нет семьи».
        dimaApi.deleteFamily(family.id)
        assertEquals("no_family", assertFailsWith<ApiError> { marinaApi.pull(0) }.code)
        assertNull(dimaApi.account().family)

        // Удаление аккаунта: токен этого телефона больше не действует.
        marinaApi.deleteAccount()
        assertTrue(assertFailsWith<ApiError> { marinaApi.account() }.signedOut)
    }
}
