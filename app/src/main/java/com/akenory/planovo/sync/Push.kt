package com.akenory.planovo.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.akenory.planovo.BuildConfig
import com.akenory.planovo.PlanovoApplication
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Тихие пуши через Firebase Cloud Messaging (шаг 11.2 ТЗ «Planovo для двоих»): сервер будит телефон,
 * когда в журнале семьи появилось новое, — телефон забирает изменения, обновляет виджеты и «Угрозу».
 *
 * Настройки Firebase — из `app/google-services.json` при сборке (в BuildConfig); файла нет — пушей нет,
 * телефон узнаёт о новом при открытии. Firebase запускается только у вошедшего в семью: без входа
 * Planovo в сеть не ходит (автозапуск Firebase в манифесте выключен).
 */
class FirebasePush(private val context: Context) : PushTokens {
    override suspend fun token(): String? {
        if (!start(context)) return null
        return suspendCancellableCoroutine { cont ->
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                cont.resume(if (task.isSuccessful) task.result?.takeIf { it.isNotBlank() } else null)
            }
        }
    }

    /** Аккаунт удалён: автотокен выключить и токен удалить — Google больше не будет будить телефон. */
    override suspend fun forget() {
        if (!configured || FirebaseApp.getApps(context).isEmpty()) return
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = false
        suspendCancellableCoroutine { cont -> messaging.deleteToken().addOnCompleteListener { cont.resume(Unit) } }
    }

    companion object {
        /** В этой сборке есть настройки Firebase. */
        val configured: Boolean get() = BuildConfig.FIREBASE_APP_ID.isNotEmpty()

        /** Запустить Firebase (один раз); нет настроек или Google Play — false. */
        @Synchronized
        fun start(context: Context): Boolean {
            if (!configured) return false
            return try {
                if (FirebaseApp.getApps(context).isEmpty()) {
                    val options = FirebaseOptions.Builder()
                        .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                        .setApiKey(BuildConfig.FIREBASE_API_KEY)
                        .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                        .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                        .build()
                    FirebaseApp.initializeApp(context.applicationContext, options)
                }
                FirebaseMessaging.getInstance().isAutoInitEnabled = true
                true
            } catch (e: Exception) {
                false
            }
        }
    }
}

/**
 * Приём тихих пушей. Пуш — только данные `{type: sync, head: N}`: сумм и содержимого в нём нет.
 * Обмен — сразу (у пуша есть около 10 секунд); не успели или нет связи — WorkManager, когда связь будет.
 */
class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] != "sync") return
        val app = application as PlanovoApplication
        val head = message.data["head"]?.toLongOrNull()
        val done = runBlocking { withTimeoutOrNull(INLINE_MS) { app.family.syncForPush(head) } } ?: false
        if (!done) SyncWorker.enqueue(app)
    }

    override fun onNewToken(token: String) {
        (application as PlanovoApplication).family.onNewPushToken()
    }

    private companion object {
        const val INLINE_MS = 8_000L
    }
}

/** Обмен с семьёй в фоне, когда будет связь (после пуша, который не успели обработать сразу). */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PlanovoApplication
        val ok = app.family.syncForPush(null)
        return if (ok || runAttemptCount >= MAX_ATTEMPTS) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "family-sync"
        private const val MAX_ATTEMPTS = 3

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
