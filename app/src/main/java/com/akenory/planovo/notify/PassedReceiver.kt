package com.akenory.planovo.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.akenory.planovo.PlanovoApplication

/**
 * «Прошло» прямо в уведомлении о вчерашних платежах (этап 25): отмечает их, не открывая Planovo, и убирает
 * уведомление. Не записалось — уведомление остаётся: ответ не должен пропасть молча.
 */
class PassedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val refs = intent.getStringArrayExtra(REFS)?.toList().orEmpty()
        val id = intent.getIntExtra(ID, 0)
        val app = context.applicationContext as PlanovoApplication
        val pending = goAsync()
        app.markPassed(refs) { saved ->
            if (saved) NotificationManagerCompat.from(context).cancel(id)
            pending.finish()
        }
    }

    companion object {
        const val REFS = "planovo.refs"
        const val ID = "planovo.id"
    }
}
