@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.akenory.planovo.ui.ios

import com.akenory.planovo.sync.PushTokens
import com.akenory.planovo.sync.TextFile
import com.akenory.planovo.sync.TokenVault
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import com.akenory.planovo.ui.more.AppleCredential
import com.akenory.planovo.ui.more.AppleSignIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.UIKit.UIApplication
import platform.UIKit.registerForRemoteNotifications
import platform.UIKit.unregisterForRemoteNotifications
import platform.posix.memcpy

/**
 * Файл телефона для общих хранилищ семьи (вход, имена, журнал обменов) — в папке приложения, без копии
 * в iCloud (на новом iPhone входят заново: токен выдан этому телефону), как noBackupFilesDir на Android.
 */
internal class IosTextFile(private val path: String) : TextFile {
    override fun read(): String? = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)

    override fun write(text: String) {
        val dir = path.substringBeforeLast('/')
        NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        check(NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)) {
            "Не удалось сохранить ${path.substringAfterLast('/')}"
        }
        NSURL.fileURLWithPath(path).setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)
    }

    override fun append(text: String) = write(read().orEmpty() + text)

    override fun size(): Long =
        (NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L

    override fun delete() {
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }
}

/**
 * Токен входа — в связке ключей iPhone (Keychain), только на этом телефоне и после первой разблокировки
 * (тихий пуш может разбудить Planovo при заблокированном экране). В файле — только отметка «в связке».
 * Связка недоступна (так бывает в симуляторе без подписи) — токен в файле, как запасной путь.
 */
internal object KeychainVault : TokenVault {
    private const val MARK = "keychain"
    private const val PLAIN = "plain:"
    private const val SERVICE = "com.akenory.planovo"
    private const val ACCOUNT = "token"

    override fun seal(token: String): String = if (write(token)) MARK else PLAIN + token

    override fun open(sealed: String): String? = when {
        sealed == MARK -> read()
        sealed.startsWith(PLAIN) -> sealed.removePrefix(PLAIN)
        else -> null
    }

    override fun clear() {
        withQuery { SecItemDelete(it) }
    }

    private fun write(token: String): Boolean {
        val data = NSString.create(string = token).dataUsingEncoding(NSUTF8StringEncoding) ?: return false
        withQuery { SecItemDelete(it) }
        return withQuery(
            kSecValueData to CFBridgingRetain(data),
            kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ) { SecItemAdd(it, null) } == errSecSuccess
    }

    private fun read(): String? = memScoped {
        val result = alloc<CFTypeRefVar>()
        val status = withQuery(kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne) {
            SecItemCopyMatching(it, result.ptr)
        }
        if (status != errSecSuccess) return@memScoped null
        val data = CFBridgingRelease(result.value) as? NSData ?: return@memScoped null
        NSString.create(data = data, encoding = NSUTF8StringEncoding) as String?
    }

    /** Запрос к связке: пароль Planovo (служба и имя) и [extra]; словарь освобождается после [block]. */
    private fun <T> withQuery(vararg extra: Pair<kotlinx.cinterop.CPointer<*>?, kotlinx.cinterop.CPointer<*>?>, block: (CFDictionaryRef?) -> T): T {
        val query = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        val service = CFBridgingRetain(SERVICE)
        val account = CFBridgingRetain(ACCOUNT)
        CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(query, kSecAttrService, service)
        CFDictionaryAddValue(query, kSecAttrAccount, account)
        extra.forEach { (k, v) -> CFDictionaryAddValue(query, k, v) }
        try {
            return block(query)
        } finally {
            CFRelease(query)
            CFRelease(service)
            CFRelease(account)
        }
    }
}

/**
 * Токен тихих пушей iPhone (APNs): iPhone выдаёт его приложению через `AppDelegate` (Swift), тот — сюда
 * ([received]). Разрешение на уведомления для тихих пушей не нужно.
 */
internal object IosPushTokens : PushTokens {
    private var waiting: CompletableDeferred<String?>? = null

    override suspend fun token(): String? {
        val wait = CompletableDeferred<String?>()
        waiting = wait
        onMain { UIApplication.sharedApplication.registerForRemoteNotifications() }
        return wait.await()
    }

    override suspend fun forget() {
        onMain { UIApplication.sharedApplication.unregisterForRemoteNotifications() }
    }

    /** iPhone выдал токен (null — не вышло: нет связи или подписи с пушами). */
    fun received(token: NSData?) {
        waiting?.complete(token?.hex())
        waiting = null
    }

    private fun NSData.hex(): String {
        val size = length.toInt()
        val bytes = ByteArray(size)
        if (size > 0) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
        return bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}

/** «Вход с Apple» для экрана «Семья» (шаг 12.4): системное окно Apple ([AppleIdRequest]) — на главном потоке. */
internal object IosAppleSignIn : AppleSignIn {
    override suspend fun request(): AppleCredential? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            AppleIdRequest { result -> if (cont.isActive) cont.resumeWith(result) }.start()
        }
    }
}
