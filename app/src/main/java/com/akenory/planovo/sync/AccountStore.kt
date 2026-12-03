package com.akenory.planovo.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Файл телефона для общих хранилищ (вход, имена, журнал обменов) — в noBackupFilesDir: автокопия Android его
 * не переносит, на новом телефоне входят заново (токен выдан этому телефону).
 */
class FileText(private val file: File) : TextFile {
    override fun read(): String? = file.takeIf { it.exists() }?.readText()

    override fun write(text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        check(tmp.renameTo(file)) { "Не удалось сохранить ${file.name}" }
    }

    override fun append(text: String) {
        file.parentFile?.mkdirs()
        file.appendText(text)
    }

    override fun size(): Long = file.length()

    override fun delete() {
        file.delete()
    }
}

/** Вход на этом телефоне — файл [file] (см. [AccountStore]). */
fun AccountStore(file: File, vault: TokenVault): AccountStore = AccountStore(FileText(file), vault)

/** Имена участников — файл [file]; null — только в памяти (тесты). */
fun PeopleStore(file: File?): PeopleStore = PeopleStore(file?.let(::FileText))

/** Журнал обменов — файл [file]; null — только в памяти (тесты). */
fun SyncLog(file: File?, keep: Int = 300, now: () -> Long = System::currentTimeMillis): SyncLog =
    SyncLog(file?.let(::FileText), keep, now)

/** Токен шифруется ключом AES в Android Keystore: ключ не покидает телефон, копия файла без него бесполезна. */
class KeystoreVault : TokenVault {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun seal(token: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        return b64(cipher.iv) + ":" + b64(data)
    }

    override fun open(sealed: String): String? = runCatching {
        val (iv, data) = sealed.split(':').also { require(it.size == 2) }.map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    }.getOrNull()

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "planovo-token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
