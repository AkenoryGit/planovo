package com.akenory.planovo.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.client.PlanovoApi
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.wire.AccountInfo
import com.akenory.planovo.core.wire.Accepted
import com.akenory.planovo.core.wire.Done
import com.akenory.planovo.core.wire.FamilyInfo
import com.akenory.planovo.core.wire.Member
import com.akenory.planovo.core.wire.PullResponse
import com.akenory.planovo.core.wire.PushRequest
import com.akenory.planovo.core.wire.PushResponse
import com.akenory.planovo.core.wire.PushTokenRequest
import com.akenory.planovo.core.wire.StoredChange
import com.akenory.planovo.core.wire.Wire
import com.akenory.planovo.data.PlanovoData
import com.akenory.planovo.data.Received
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Шаг 11.2 на телефоне: обмен по тихому пушу, регистрация токена пушей, что приходит после чужих правок
 * (для виджетов, «Угрозы» и уведомления о трате партнёра). Настоящая база Room, сервер — подставной
 * (настоящий — в сборке «Сервер», `ClientThroughServerTest`).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FamilySyncTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val today = LocalDate(2026, 10, 12)
    private val dima = 42L
    private val marina = 43L

    private val budget = Budget(
        account = Account(LocalDate(2026, 10, 1), Money.rub(-171_593), Money.rub(180_000)),
        sections = listOf(Section(1, "Доходы", SectionKind.INCOME, 0), Section(2, "Повседневные", SectionKind.EXPENSE, 1)),
        categories = listOf(Category(10, 1, "Зарплата"), Category(20, 2, "Ремонт")),
    )

    /** Сервер семьи 7: журнал по порядку, токены пушей, сколько раз спрашивали журнал. */
    private class Server {
        val log = CopyOnWriteArrayList<StoredChange>()
        val pushTokens = CopyOnWriteArrayList<String?>()
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var pulls = 0

        /** Дима в семье 7; false — убрали (или вышел на другом телефоне): обмен отвечает 403 `no_family`. */
        @Volatile var inFamily = true

        fun handle(scope: MockRequestHandleScope, method: String, path: String, query: Map<String, String>, body: String) = with(scope) {
            fun ok(text: String) = respond(text, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            val done = Wire.json.encodeToString(Done.serializer(), Done())
            calls += "$method $path"
            if (path.startsWith("/sync/") && !inFamily) {
                return@with respond(
                    """{"error":"no_family","message":"Вы пока не в семье"}""",
                    HttpStatusCode.Forbidden,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
            when (path) {
                "/account" -> if (method == "DELETE") {
                    inFamily = false
                    ok(done)
                } else {
                    ok(Wire.json.encodeToString(AccountInfo.serializer(), AccountInfo(42, "dima@example.ru", "Дима", apple = false, family = 7L.takeIf { inFamily })))
                }
                "/families/7/members/42" -> {
                    inFamily = false
                    ok(done)
                }
                "/sync/push" -> {
                    val request = Wire.json.decodeFromString(PushRequest.serializer(), body)
                    val accepted = request.changes.map { c ->
                        val stored = log.firstOrNull { it.id == c.id }
                            ?: StoredChange(log.size + 1L, c.id, c.hlc, c.keys, c.payload, author = 42, at = "").also { log += it }
                        Accepted(c.id, stored.seq)
                    }
                    ok(Wire.json.encodeToString(PushResponse.serializer(), PushResponse(accepted, log.size.toLong())))
                }
                "/sync/pull" -> {
                    pulls++
                    val since = query.getValue("since").toLong()
                    val page = log.filter { it.seq > since }
                    ok(Wire.json.encodeToString(PullResponse.serializer(), PullResponse(page, log.size.toLong(), more = false)))
                }
                "/devices" -> {
                    pushTokens += Wire.json.decodeFromString(PushTokenRequest.serializer(), body).pushToken
                    ok(Wire.json.encodeToString(Done.serializer(), Done()))
                }
                "/families/7" -> if (method == "DELETE") {
                    inFamily = false
                    ok(done)
                } else ok(
                    Wire.json.encodeToString(
                        FamilyInfo.serializer(),
                        FamilyInfo(7, log.size.toLong(), listOf(Member(42, "Дима", owner = true), Member(43, "Марина", owner = false))),
                    ),
                )
                else -> respond("""{"error":"not_found","message":"нет"}""", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
    }

    private val server = Server()
    @Volatile private var forgotPushes = false
    private var pushToken = "fcm-1"
    private val received = CopyOnWriteArrayList<Pair<Received, FamilyInfo?>>()

    private val data = PlanovoData(context, "Planovo test")

    private fun family(): FamilySync {
        val vault = object : TokenVault {
            override fun seal(token: String) = token
            override fun open(sealed: String) = sealed
        }
        val accounts = AccountStore(File(context.noBackupFilesDir, "planovo-account.json"), vault)
        accounts.save(SignedIn("pv1_dima", AccountInfo(dima, "dima@example.ru", "Дима", apple = false, family = 7)))
        val http = HttpClient(MockEngine { req ->
            val body = req.body.toByteArray().decodeToString()
            server.handle(this, req.method.value, req.url.encodedPath, req.url.parameters.names().associateWith { req.url.parameters[it]!! }, body)
        })
        return FamilySync(
            repository = data.repository,
            safetyCopy = { data.backups.safetyCopy(it) },
            accounts = accounts,
            api = PlanovoApi(http, "https://planovo-app.ru", "android/0.10.0") { accounts.load()?.token },
            node = { 101 },
            scope = scope,
            pushes = object : PushTokens {
                override suspend fun token() = pushToken
                override suspend fun forget() {
                    forgotPushes = true
                }
            },
            onReceived = { got, family -> received += got to family },
        )
    }

    @After
    fun tearDown() = scope.cancel()

    /** Правка Марины на сервере — как её прислал бы её телефон. */
    private fun marinaAdds(rubles: Long, note: String): Long {
        val change = budget.addOneOff(today, Money.rub(rubles), 20, note, today)
        val id = change.oneOffs.keys.single()
        val seq = server.log.size + 1L
        server.log += StoredChange(
            seq, 9_000_000_000L + seq, Hlc(1_791_900_000_000 + seq, 0, 202).encode(), listOf(RecordKey.oneOff(id)),
            ChangeCodec.encode(change), author = marina, at = "",
        )
        return seq
    }

    @Test
    fun pushTokenIsRegisteredOnceAndAgainWhenItChanges() = runBlocking {
        data.repository.replaceAll(budget)
        val sync = family()
        data.repository.startFamily(7, dima)
        sync.syncNow()
        assertEquals(1, server.log.size, "снимок бюджета ушёл")
        assertEquals(listOf<String?>("fcm-1"), server.pushTokens)
        sync.syncNow()
        assertEquals(listOf<String?>("fcm-1"), server.pushTokens, "сервер уже знает токен — второй раз не шлём")

        // Firebase выдал новый токен — при следующем обмене он уходит на сервер.
        pushToken = "fcm-2"
        sync.onNewPushToken()
        sync.syncNow()
        assertEquals(listOf<String?>("fcm-1", "fcm-2"), server.pushTokens)
    }

    @Test
    fun quietPushBringsPartnerSpend() = runBlocking {
        data.repository.replaceAll(budget)
        val sync = family()
        data.repository.startFamily(7, dima)
        sync.syncNow()
        // Свои правки уходят ещё и сами, через 2 с после последней, — дождаться, чтобы счёт запросов был точным.
        delay(2_500)
        received.clear()

        val head = marinaAdds(12_000, "плитка")
        marinaAdds(300, "саморезы")
        assertTrue(sync.syncForPush(head + 1))
        val notes = data.repository.load()!!.oneOffs.map { it.note }.toSet()
        assertEquals(setOf("плитка", "саморезы"), notes, "правки Марины в базе")
        val (got, family) = received.single()
        assertEquals(2, got.changes)
        val spend = got.spends.single()
        assertEquals(marina, spend.author)
        assertEquals("Ремонт", spend.category)
        assertEquals("Марина", family?.members?.first { it.id == marina }?.name, "имена — для текста уведомления")

        // Пуш о том, что уже забрано, — сервер не спрашиваем.
        val pulls = server.pulls
        assertTrue(sync.syncForPush(head))
        assertEquals(pulls, server.pulls)
        assertEquals(1, received.size, "ничего нового — ни виджетов, ни уведомлений")
    }

    @Test
    fun withoutFamilyPushDoesNothing() = runBlocking {
        data.repository.replaceAll(budget)
        val sync = family()
        assertTrue(sync.syncForPush(5))
        assertEquals(0, server.pulls)
        assertTrue(server.pushTokens.isEmpty(), "без семьи токен не регистрируем")
    }
    // ——— Шаг 11.3: выход, удаление, «Сообщить о проблеме» ———

    @Test
    fun leaveFamilySendsWhatIsLeftAndKeepsData() = runBlocking {
        data.repository.replaceAll(budget)
        val sync = family()
        data.repository.startFamily(7, dima)
        sync.syncNow()
        delay(2_500)
        // Правка, которая ещё не ушла, — уходит перед выходом.
        val b = data.repository.load()!!
        data.repository.apply(b.addOneOff(today, Money.rub(900), 20, "перед выходом", today))
        sync.leaveFamily()
        assertTrue(server.log.any { it.payload.contains("перед выходом") }, "своё ушло в семью")
        assertTrue("DELETE /families/7/members/42" in server.calls)
        assertEquals(null, data.repository.family())
        assertEquals(null, sync.account.value?.family)
        assertTrue(data.repository.pending(10).isEmpty())
        assertEquals("перед выходом", data.repository.load()!!.oneOffs.single().note, "данные на месте")
        // Дальше — без обмена: правки остаются на телефоне.
        val pulls = server.pulls
        data.repository.apply(data.repository.load()!!.addOneOff(today, Money.rub(100), 20, "без семьи", today))
        sync.syncNow()
        assertEquals(pulls, server.pulls)
        assertTrue(data.repository.pending(10).isEmpty())
    }

    @Test
    fun removedFromFamilyIsNoticedOnSync() = runBlocking {
        data.repository.replaceAll(budget)
        val sync = family()
        data.repository.startFamily(7, dima)
        sync.syncNow()
        delay(2_500)
        val before = data.repository.load()
        server.inFamily = false // создатель убрал этот телефон / семью удалили
        sync.syncNow()
        assertEquals(null, data.repository.family(), "телефон вышел из семьи сам")
        assertEquals(null, sync.account.value?.family)
        assertTrue(sync.status.value.problem!!.contains("больше не в семье"))
        assertEquals(before, data.repository.load())
    }

    @Test
    fun deleteAccountSignsOutAndStopsPushes() = runBlocking {
        data.repository.replaceAll(budget)
        val sync = family()
        data.repository.startFamily(7, dima)
        sync.syncNow()
        delay(2_500)
        sync.deleteAccount()
        assertTrue("DELETE /account" in server.calls)
        assertEquals(null, sync.account.value)
        assertEquals(null, data.repository.family())
        assertTrue(forgotPushes, "пуши выключены")
        assertTrue(sync.people.value.isMe(dima), "свои правки в «Истории» остаются своими")
    }

    @Test
    fun problemReportHasNoSums() = runBlocking {
        data.repository.replaceAll(budget)
        val sync = family()
        data.repository.startFamily(7, dima)
        sync.syncNow()
        marinaAdds(12_345, "секретная трата")
        sync.syncForPush(null)
        val report = sync.problemReport()
        assertTrue(report.contains("обмен: отдано"), report)
        assertTrue(report.contains("семья на сервере 7"), report)
        assertTrue(!report.contains("12345") && !report.contains("12 345"), "сумм нет: $report")
        assertTrue(!report.contains("секретная"), "записей нет")
        assertTrue(!report.contains("pv1_dima"), "токена нет")
        assertEquals("Марина", sync.people.value.name(marina), "имена участников запомнились")
    }
}
