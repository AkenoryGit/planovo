package com.akenory.planovo.sync

import com.akenory.planovo.core.wire.AccountInfo
import com.akenory.planovo.core.wire.Wire
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Вход на этом телефоне: токен (только для запросов к серверу) и аккаунт — каким его вернул сервер;
 * [pushToken] — токен тихих пушей, который сервер уже знает (сменился — отправить снова).
 */
data class SignedIn(val token: String, val account: AccountInfo, val pushToken: String? = null)

/**
 * Где прячется токен: на Android — шифруется ключом Android Keystore, на iPhone — лежит в связке ключей
 * (Keychain), в файле — только отметка; в тестах — как есть.
 */
interface TokenVault {
    fun seal(token: String): String

    /** Расшифровать; не вышло (другой телефон, сброшенный ключ) — null: войти заново. */
    fun open(sealed: String): String?

    /** Вход забыли — убрать и токен (Keychain). */
    fun clear() {}
}

/**
 * Вход на этом телефоне (шаг 11.1; общий для Android и iPhone с шага 12.4). Файл [file] — без копии в облако:
 * на новом телефоне входят заново (токен выдан этому телефону). Токен — через [vault]; аккаунт — открыто
 * (имя, почта, номер семьи — для экрана «Семья» без сети).
 */
class AccountStore(private val file: TextFile, private val vault: TokenVault) {
    private var loaded = false
    private var cached: SignedIn? = null

    @JvmSynchronized
    fun load(): SignedIn? {
        if (!loaded) {
            cached = runCatching { read() }.getOrNull()
            loaded = true
        }
        return cached
    }

    @JvmSynchronized
    fun save(signedIn: SignedIn) {
        val json = buildJsonObject {
            put("token", JsonPrimitive(vault.seal(signedIn.token)))
            put("account", Wire.json.encodeToJsonElement(AccountInfo.serializer(), signedIn.account))
            signedIn.pushToken?.let { put("pushToken", JsonPrimitive(it)) }
        }
        file.write(json.toString())
        cached = signedIn
        loaded = true
    }

    /** Аккаунт обновился (имя, семья) — токен прежний. */
    @JvmSynchronized
    fun update(account: AccountInfo) {
        load()?.let { save(it.copy(account = account)) }
    }

    /** Сервер знает токен пушей [token] (null — забыть: при следующем обмене отправить заново). */
    @JvmSynchronized
    fun setPushToken(token: String?) {
        load()?.let { if (it.pushToken != token) save(it.copy(pushToken = token)) }
    }

    /** Вход больше не действует — забыть. Данные бюджета и семья в базе не трогаются. */
    @JvmSynchronized
    fun clear() {
        file.delete()
        vault.clear()
        cached = null
        loaded = true
    }

    private fun read(): SignedIn? {
        val text = file.read() ?: return null
        val json = Wire.json.parseToJsonElement(text).jsonObject
        val token = vault.open(json.getValue("token").jsonPrimitive.content) ?: return null
        val account = Wire.json.decodeFromJsonElement(AccountInfo.serializer(), json.getValue("account"))
        return SignedIn(token, account, json["pushToken"]?.jsonPrimitive?.content)
    }
}
