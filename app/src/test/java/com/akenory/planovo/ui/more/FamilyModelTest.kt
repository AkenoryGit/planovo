package com.akenory.planovo.ui.more

import com.akenory.planovo.client.ApiError
import com.akenory.planovo.core.wire.AccountInfo
import com.akenory.planovo.core.wire.CodeSent
import com.akenory.planovo.core.wire.FamilyInfo
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.core.wire.Member
import com.akenory.planovo.core.sync.FamilyLink
import com.akenory.planovo.sync.AccountStore
import com.akenory.planovo.sync.SignedIn
import com.akenory.planovo.sync.TokenVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** «Семья» без сервера и без Android: этапы, черновик входа, ошибки по-русски; хранение входа. */
class FamilyModelTest {
    private class FakeBackend : FamilyBackend {
        override val account = MutableStateFlow<AccountInfo?>(null)
        override val link = MutableStateFlow<FamilyLink?>(null)
        override val family = MutableStateFlow<FamilyInfo?>(null)
        override val status = MutableStateFlow(SyncStatus())
        override val pending = MutableStateFlow(0)
        var fail: ApiError? = null
        val calls = mutableListOf<String>()

        private fun call(name: String) {
            calls += name
            fail?.let { throw it }
        }

        override suspend fun requestCode(email: String): CodeSent {
            call("code:$email")
            return CodeSent(60)
        }

        override suspend fun signIn(email: String, code: String, name: String?) {
            call("signIn:$email:$code:$name")
            account.value = AccountInfo(1, email, name ?: "", apple = false)
        }

        override suspend fun signInWithApple(identityToken: String, name: String?) {
            call("apple:$identityToken:$name")
            account.value = AccountInfo(2, null, name ?: "", apple = true)
        }

        override suspend fun rename(name: String) {
            call("rename:$name")
            account.value = account.value!!.copy(name = name)
        }

        override suspend fun createFamily() {
            call("create")
            account.value = account.value!!.copy(family = 7)
            link.value = FamilyLink(7, 1)
            family.value = FamilyInfo(7, 1, listOf(Member(1, "Дима", owner = true)))
        }

        override suspend fun joinByInvite(code: String) = call("join:$code")
        override suspend fun loadFamilyData() = call("load")
        override suspend fun invite(): InviteInfo {
            call("invite")
            return InviteInfo("123456", "https://planovo-app.ru/join/123456", "2026-10-13T12:00:00Z")
        }
        override suspend fun refresh() = call("refresh")
        override suspend fun syncNow() = call("sync")
    }

    private val backend = FakeBackend()
    private val messages = mutableListOf<String>()
    private val model = FamilyModel(CoroutineScope(Dispatchers.Unconfined), backend) { messages += it }

    @Test
    fun signInThenCreateFamily() {
        assertEquals(FamilyPhase.SIGNED_OUT, model.ui.value.phase)
        model.setEmail(" dima@example.ru ")
        assertTrue(model.ui.value.draft.emailLooksValid)
        model.requestCode()
        assertTrue(model.ui.value.draft.codeSent)
        assertEquals("Код отправлен на dima@example.ru", messages.last())

        model.setCode("12-34 56 7")
        assertEquals("123456", model.ui.value.draft.code, "только цифры, не больше шести")
        model.setName(" Дима ")
        model.signIn()
        assertEquals("signIn:dima@example.ru:123456:Дима", backend.calls.last())
        assertEquals(SignInDraft(), model.ui.value.draft, "черновик входа очищен")
        assertEquals(FamilyPhase.NO_FAMILY, model.ui.value.phase)

        model.createFamily()
        assertEquals(FamilyPhase.IN_FAMILY, model.ui.value.phase)
        assertEquals("В семье: Дима", model.ui.value.hint)

        model.invite()
        assertEquals("123456", model.ui.value.invite?.code)
        assertFalse(model.ui.value.busy)
    }

    @Test
    fun appleSignInKeepsNameAppleGaveOnce() {
        val answers = ArrayDeque(listOf(AppleCredential("tok-1", "Марина"), AppleCredential("tok-2", null), null))
        val apple = FamilyModel(CoroutineScope(Dispatchers.Unconfined), backend, AppleSignIn { answers.removeFirst() }) { messages += it }
        assertTrue(apple.canUseApple)
        assertFalse(model.canUseApple, "на Android кнопки Apple нет")

        // Первый раз Apple дал имя, а сервер не ответил — имя не теряется, следующая попытка отдаёт его серверу.
        backend.fail = ApiError(0, "offline", "Нет связи")
        apple.signInWithApple()
        assertEquals("apple:tok-1:Марина", backend.calls.last())
        assertEquals("Нет связи", apple.ui.value.error)
        backend.fail = null
        apple.signInWithApple()
        assertEquals("apple:tok-2:Марина", backend.calls.last())
        assertEquals("Вы вошли", messages.last())
        assertEquals(SignInDraft(), apple.ui.value.draft)

        // Окно Apple закрыли — ничего не происходит.
        val before = backend.calls.size
        apple.signInWithApple()
        assertEquals(before, backend.calls.size)
        assertNull(apple.ui.value.error)
    }

    @Test
    fun nameCanBeSetAfterSignIn() {
        backend.account.value = AccountInfo(2, null, "", apple = true)
        model.setName(" Марина ")
        model.saveName()
        assertEquals("rename:Марина", backend.calls.last())
        assertEquals("Марина", backend.account.value?.name)
        assertEquals("", model.ui.value.draft.name)
        assertEquals("Имя сохранено", messages.last())
    }

    @Test
    fun serverErrorIsShownAsText() {
        model.setEmail("dima@example.ru")
        backend.fail = ApiError(429, "too_many", "Слишком часто — попробуйте через 40 секунд", retryAfter = 40)
        model.requestCode()
        assertEquals("Слишком часто — попробуйте через 40 секунд", model.ui.value.error)
        assertFalse(model.ui.value.draft.codeSent)
        assertFalse(model.ui.value.busy)
        // Новый ввод убирает ошибку.
        model.setEmail("dima@example.org")
        assertNull(model.ui.value.error)
    }

    @Test
    fun phases() {
        val dima = AccountInfo(1, "d@e.ru", "Дима", apple = false)
        assertEquals(FamilyPhase.SIGNED_OUT, FamilyUi(link = FamilyLink(7, 1)).phase)
        assertEquals(FamilyPhase.NO_FAMILY, FamilyUi(account = dima).phase)
        assertEquals(FamilyPhase.FAMILY_ELSEWHERE, FamilyUi(account = dima.copy(family = 7)).phase, "в семье, а данных на телефоне нет")
        assertEquals(FamilyPhase.FAMILY_ELSEWHERE, FamilyUi(account = dima.copy(family = 8), link = FamilyLink(7, 1)).phase, "телефон в другой семье")
        assertEquals(FamilyPhase.IN_FAMILY, FamilyUi(account = dima.copy(family = 7), link = FamilyLink(7, 1)).phase)
        assertEquals("Вход устарел — войдите снова, правки подождут", FamilyUi(link = FamilyLink(7, 1)).hint)
        // Шаг 11.3: состояние обмена видно в оглавлении «Ещё».
        val inFamily = FamilyUi(
            account = dima.copy(family = 7),
            link = FamilyLink(7, 1),
            family = FamilyInfo(7, 3, listOf(Member(1, "Дима", owner = true), Member(2, "Марина", owner = false))),
        )
        assertEquals("В семье: Дима, Марина", inFamily.hint)
        assertEquals(
            "В семье: Дима, Марина · нет связи, ждут отправки: 3",
            inFamily.copy(status = SyncStatus(problem = "Нет связи", offline = true), pending = 3).hint,
        )
        assertEquals("В семье: Дима, Марина · ошибка обмена", inFamily.copy(status = SyncStatus(problem = "Обновите Planovo")).hint)
    }

    @Test
    fun peopleNames() {
        val people = People(names = mapOf(2L to "Марина", 3L to " "), me = setOf(1L, 101L))
        assertEquals("Вы", people.name(1))
        assertEquals("Вы", people.name(101), "правки этого телефона до входа в семью — тоже свои")
        assertEquals("Марина", people.name(2))
        assertEquals("участник семьи", people.name(3), "имени нет — без пустоты")
        assertEquals("участник семьи", people.name(99))
        assertEquals("удалённый участник", people.name(0))
    }

    @Test
    fun accountStoreKeepsTokenSealed() {
        val dir = Files.createTempDirectory("planovo-account").toFile()
        val vault = object : TokenVault {
            override fun seal(token: String) = token.reversed()
            override fun open(sealed: String) = sealed.reversed().takeIf { it.startsWith("tok") }
        }
        val file = java.io.File(dir, "planovo-account.json")
        val store = AccountStore(file, vault)
        assertNull(store.load())
        val account = AccountInfo(5, "m@e.ru", "Марина", apple = false, family = 7)
        store.save(SignedIn("tok-секрет", account))
        assertFalse(file.readText().contains("tok-секрет"), "токен в файле — не открытым текстом")
        assertEquals(SignedIn("tok-секрет", account), AccountStore(file, vault).load(), "после перезапуска")

        store.update(account.copy(name = "Мариша"))
        assertEquals("Мариша", AccountStore(file, vault).load()?.account?.name)

        // Ключ другой (копия файла на другом телефоне) — входа нет, без падения.
        val other = object : TokenVault {
            override fun seal(token: String) = token
            override fun open(sealed: String): String? = null
        }
        assertNull(AccountStore(file, other).load())
        file.writeText("испорчено")
        assertNull(AccountStore(file, vault).load())
        store.clear()
        assertFalse(file.exists())
        assertNull(store.load())
    }
}
