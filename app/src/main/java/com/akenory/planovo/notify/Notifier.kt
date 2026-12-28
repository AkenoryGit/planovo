package com.akenory.planovo.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.akenory.planovo.MainActivity
import com.akenory.planovo.R
import com.akenory.planovo.core.calc.Reminder
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.sync.PartnerNotice
import com.akenory.planovo.ui.OpenRequest
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.openRequest
import com.akenory.planovo.widget.encodeRef

/**
 * Показ уведомлений (ТЗ 8). У каждого вида — свой канал: его можно выключить и в настройках Android.
 * Касание открывает нужный экран: быстрое добавление, ленту на дату, «Разбор», сверку. Про вчерашние платежи
 * можно ответить, не открывая Planovo: кнопка «Прошло» ([PassedReceiver], этап 25).
 */
object Notifier {
    private fun channelId(kind: ReminderKind) = "reminder_" + kind.name.lowercase()

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        for (kind in ReminderKind.entries) {
            val importance = if (kind == ReminderKind.THREAT) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT
            manager.createNotificationChannel(
                NotificationChannel(channelId(kind), kind.title, importance).apply { description = kind.hint.replaceFirstChar { it.uppercaseChar() } },
            )
        }
        manager.createNotificationChannel(
            NotificationChannel(PARTNER_CHANNEL, "Траты партнёра", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Крупные траты другого участника семьи (включаются в настройках Planovo)"
            },
        )
    }

    /** Можно ли показывать уведомления: разрешение (Android 13+) и общий переключатель приложения. */
    fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Куда ведёт касание уведомления. */
    fun target(r: Reminder): OpenRequest = r.openRequest()

    /** Интент открыть приложение на экране [open] (для уведомлений и виджетов). */
    fun openIntent(context: Context, open: OpenRequest, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(OpenRequest.EXTRA, open.encode())
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun post(context: Context, r: Reminder) {
        if (!allowed(context)) return
        val id = REMINDER_ID_BASE + r.kind.ordinal
        val intent = openIntent(context, target(r), id)
        // На заблокированном экране — без сумм: только заголовок.
        val public = NotificationCompat.Builder(context, channelId(r.kind))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Planovo")
            .setContentText(r.title)
            .setContentIntent(intent)
            .build()
        val notification = NotificationCompat.Builder(context, channelId(r.kind))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(r.title)
            .setContentText(r.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.text))
            .setContentIntent(intent)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
            .apply { if (r.done.isNotEmpty()) addAction(0, r.doneText, passedIntent(context, r, id)) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            // Разрешение отозвали между проверкой и показом — молча пропускаем.
        }
    }

    /** «Прошло» в уведомлении: какие платежи отметить и какое уведомление убрать. */
    private fun passedIntent(context: Context, r: Reminder, id: Int): PendingIntent {
        val intent = Intent(context, PassedReceiver::class.java).apply {
            putExtra(PassedReceiver.REFS, r.done.map { encodeRef(OpRef.of(it)) }.toTypedArray())
            putExtra(PassedReceiver.ID, id)
        }
        return PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * «Марина: −12 000 ₽» / «Ремонт» — крупная трата другого участника семьи; касание — лента на её дату.
     * На заблокированном экране — без сумм и имён. [id] — у разных трат свои уведомления.
     */
    fun post(context: Context, notice: PartnerNotice, id: Int) {
        if (!allowed(context)) return
        val intent = openIntent(context, OpenRequest.Feed(notice.date), PARTNER_ID_BASE + id)
        val public = NotificationCompat.Builder(context, PARTNER_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Planovo")
            .setContentText(notice.publicText)
            .setContentIntent(intent)
            .build()
        val notification = NotificationCompat.Builder(context, PARTNER_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(notice.title)
            .setContentText(notice.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
            .setContentIntent(intent)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(PARTNER_ID_BASE + id, notification)
        } catch (e: SecurityException) {
            // Разрешение отозвали между проверкой и показом — молча пропускаем.
        }
    }

    private const val REMINDER_ID_BASE = 100
    private const val PARTNER_CHANNEL = "partner_spends"
    private const val PARTNER_ID_BASE = 1_000
}
