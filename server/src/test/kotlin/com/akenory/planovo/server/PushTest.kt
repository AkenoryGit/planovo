package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.delay
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Тихие пуши «есть новое» (шаг 11.2): после изменений семьи — её телефонам с токеном, пачкой не чаще
 * раза в интервал (на сервере 30 с, здесь 400 мс), кроме телефона, который сам всё прислал.
 */
class PushTest {
    private val server = TestServer(pushInterval = INTERVAL)
    private val pusher get() = server.pusher

    @AfterTest
    fun close() = server.close()

    private suspend fun HttpClient.pushToken(token: String, push: String?) {
        val response = post("/devices") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(PushTokenRequest(push))
        }
        assertEquals(HttpStatusCode.OK, response.status)
    }

    /** Подождать, пока [ok], — не дольше 5 с. */
    private suspend fun waitUntil(what: String, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!ok()) {
            check(System.currentTimeMillis() < until) { "не дождались: $what; пуши: ${pusher.sent}" }
            delay(20)
        }
    }

    private fun sync(head: Long) = mapOf("type" to "sync", "head" to head.toString())

    @Test
    fun partnerWakesUpButNotTheAuthor() = server.withApp { client ->
        val family = server.family(people = 2)
        val (dima, marina) = family.tokens
        client.pushToken(dima, "fcm-dima")
        client.pushToken(marina, "fcm-marina")

        client.pushed(dima, change(1))
        waitUntil("пуш Марине") { pusher.to("fcm-marina").isNotEmpty() }
        assertEquals(listOf(sync(1)), pusher.to("fcm-marina"))
        delay(INTERVAL * 2)
        assertEquals(listOf(sync(1)), pusher.to("fcm-marina"), "один пуш на одно изменение")
        assertTrue(pusher.to("fcm-dima").isEmpty(), "автора не будим — он сам прислал")
    }

    @Test
    fun changesWithinIntervalGoInOnePush() = server.withApp { client ->
        val family = server.family(people = 2)
        val (dima, marina) = family.tokens
        client.pushToken(dima, "fcm-dima")

        client.pushed(marina, change(1))
        waitUntil("первый пуш") { pusher.to("fcm-dima").size == 1 }
        val first = System.currentTimeMillis()
        // Ещё три изменения подряд — один пуш с последним номером, не раньше чем через интервал после первого.
        client.pushed(marina, change(2))
        client.pushed(marina, change(3), change(4))
        waitUntil("второй пуш") { pusher.to("fcm-dima").size == 2 }
        assertTrue(System.currentTimeMillis() - first >= INTERVAL / 2, "не чаще раза в интервал")
        assertEquals(listOf(sync(1), sync(4)), pusher.to("fcm-dima"))
        delay(INTERVAL * 2)
        assertEquals(2, pusher.to("fcm-dima").size, "лишних пушей нет")
    }

    @Test
    fun severalAuthorsInOneBatchWakeEveryone() = server.withApp { client ->
        val family = server.family(people = 2)
        val (dima, marina) = family.tokens
        client.pushToken(dima, "fcm-dima")
        client.pushToken(marina, "fcm-marina")

        client.pushed(dima, change(1))
        waitUntil("пуш Марине") { pusher.to("fcm-marina").size == 1 }
        // В следующей пачке правили оба — каждому есть чужое.
        client.pushed(dima, change(2))
        client.pushed(marina, change(3))
        waitUntil("пуши обоим") { pusher.to("fcm-marina").size == 2 && pusher.to("fcm-dima").size == 1 }
        assertEquals(sync(3), pusher.to("fcm-marina").last())
        assertEquals(sync(3), pusher.to("fcm-dima").last())
    }

    @Test
    fun secondPhoneOfTheSamePersonWakesToo() = server.withApp { client ->
        val family = server.family(people = 1, phones = 2)
        val (fold, tablet) = family.tokens
        client.pushToken(fold, "fcm-fold")
        client.pushToken(tablet, "fcm-tablet")
        client.pushed(fold, change(1))
        waitUntil("пуш второму телефону") { pusher.to("fcm-tablet").isNotEmpty() }
        assertTrue(pusher.to("fcm-fold").isEmpty())
    }

    @Test
    fun deadTokenIsForgotten() = server.withApp { client ->
        val family = server.family(people = 2)
        val (dima, marina) = family.tokens
        client.pushToken(marina, "fcm-old")
        pusher.gone += "fcm-old"
        client.pushed(dima, change(1))
        waitUntil("токен забыт") {
            server.query("SELECT push_token FROM devices WHERE user_id = ?", family.users[1]) { it.getString(1) }.single() == null
        }
        // Новый токен (телефон получил его от Google) — снова будим.
        client.pushToken(marina, "fcm-new")
        delay(INTERVAL)
        client.pushed(dima, change(2))
        waitUntil("пуш на новый токен") { pusher.to("fcm-new").isNotEmpty() }
    }

    @Test
    fun onlyThisFamilyAndEachPhoneByItsService() = server.withApp { client ->
        val family = server.family(people = 2)
        val other = server.family(people = 1)
        val (dima, marina) = family.tokens
        client.pushToken(other.tokens[0], "fcm-stranger")
        // iPhone Марины (шаг 12.4) — через APNs, Android — через FCM; каждый токен — только своей службе.
        val iphone = server.db.tx { server.services.accounts.addDevice(it, family.users[1], 777, Platform.IOS) }
        client.pushToken(iphone, "apns-iphone")
        client.pushToken(marina, "fcm-marina")
        client.pushed(dima, change(1))
        waitUntil("пуш Марине") { pusher.to("fcm-marina").isNotEmpty() && server.apns.to("apns-iphone").isNotEmpty() }
        delay(INTERVAL)
        assertEquals(listOf(sync(1)), server.apns.to("apns-iphone"))
        assertTrue(pusher.to("apns-iphone").isEmpty(), "токен iPhone в FCM не уходит")
        assertTrue(server.apns.to("fcm-marina").isEmpty(), "токен Android в APNs не уходит")
        assertTrue(pusher.to("fcm-stranger").isEmpty(), "чужая семья не узнаёт о наших изменениях")
    }

    @Test
    fun clearedTokenMeansNoPushes() = server.withApp { client ->
        val family = server.family(people = 2)
        val (dima, marina) = family.tokens
        client.pushToken(marina, "fcm-marina")
        client.pushToken(marina, null)
        assertNull(server.query("SELECT push_token FROM devices WHERE user_id = ?", family.users[1]) { it.getString(1) }.single())
        client.pushed(dima, change(1))
        delay(INTERVAL * 2)
        assertTrue(pusher.sent.isEmpty())
    }

    private companion object {
        const val INTERVAL = 400L
    }
}
