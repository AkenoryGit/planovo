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
import com.akenory.planovo.ui.openRequest

/**
 * Показ уведомлений (ТЗ 8). У каждого вида — свой канал: его можно выключить и в настройках Android.
 * Касание открывает нужный экран: быстрое добавление, ленту на дату, «Не отмечено», корректировку.
 */
object Notifier {
    fun title(kind: ReminderKind): String = when (kind) {
        ReminderKind.ENTER_SPENDING -> "Внести траты"
        ReminderKind.BIG_DAY -> "Крупный день"
        ReminderKind.UNCHECKED -> "Не отмечено"
        ReminderKind.THREAT -> "Угроза"
        ReminderKind.CHECK_BANK -> "Пора сверить"
        ReminderKind.WEEK_REVIEW -> "Неделя позади"
        ReminderKind.MONTH_RESULTS -> "Итоги месяца"
    }

    fun description(kind: ReminderKind): String = when (kind) {
        ReminderKind.ENTER_SPENDING -> "Вечером, если за день ничего не внесено и не отмечено"
        ReminderKind.BIG_DAY -> "Накануне, если завтра есть крупные операции"
        ReminderKind.UNCHECKED -> "Утром, если вчерашний план не отмечен"
        ReminderKind.THREAT -> "Когда прогноз впервые уходит ниже «минус лимит» в ближайшие 30 дней"
        ReminderKind.CHECK_BANK -> "Если сверки с банком не было 7 дней"
        ReminderKind.WEEK_REVIEW -> "Раз в неделю: что прошло как в плане, что проверить, сверка с банком"
        ReminderKind.MONTH_RESULTS -> "1-го числа: как прошёл прошлый месяц"
    }

    private fun channelId(kind: ReminderKind) = "reminder_" + kind.name.lowercase()

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        for (kind in ReminderKind.entries) {
            val importance = if (kind == ReminderKind.THREAT) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT
            manager.createNotificationChannel(
                NotificationChannel(channelId(kind), title(kind), importance).apply { description = description(kind) },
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
        val intent = openIntent(context, target(r), 100 + r.kind.ordinal)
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
            .build()
        try {
            NotificationManagerCompat.from(context).notify(100 + r.kind.ordinal, notification)
        } catch (e: SecurityException) {
            // Разрешение отозвали между проверкой и показом — молча пропускаем.
        }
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

    private const val PARTNER_CHANNEL = "partner_spends"
    private const val PARTNER_ID_BASE = 1_000
}
