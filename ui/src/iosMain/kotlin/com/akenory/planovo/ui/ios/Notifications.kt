@file:OptIn(ExperimentalForeignApi::class)

package com.akenory.planovo.ui.ios

import com.akenory.planovo.core.calc.PlannedReminder
import com.akenory.planovo.core.calc.Reminder
import com.akenory.planovo.core.sync.PartnerNotice
import com.akenory.planovo.ui.OpenRequest
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.openRequest
import com.akenory.planovo.widget.encodeRef
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.LocalDateTime
import platform.Foundation.NSDateComponents
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionNone
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionNone
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject

/**
 * Уведомления на iPhone (шаг 12.3). Приложение не просыпается само в 21:00, как WorkManager на Android, —
 * поэтому напоминания на полтора месяца ставятся заранее ([replace], список — `planReminders` ядра) и
 * пересоставляются при каждой правке и открытии. «Угроза» — сразу после правки ([post]). Касание открывает нужный
 * экран ([OpenRequest] в userInfo); кнопка «Прошло» отмечает вчерашние платежи, не открывая Planovo (этап 25).
 * Суммы на заблокированном экране iPhone по умолчанию скрывает сам («Показ миниатюр: без блокировки»).
 */
internal object IosNotifications {
    private const val PREFIX = "planovo.reminder."
    private const val OPEN = "open"
    private const val REFS = "refs"

    /** Кнопка «Прошло» и две надписи к ней: у iPhone надпись — часть категории уведомления. */
    private const val PASSED = "planovo.passed"
    private const val PASSED_ALL = "planovo.passed.all"

    private val center: UNUserNotificationCenter get() = UNUserNotificationCenter.currentNotificationCenter()

    private val _allowed = MutableStateFlow(true)

    /** Разрешены ли уведомления (для подсказки «Включить» в настройках). */
    val allowed: StateFlow<Boolean> = _allowed.asStateFlow()

    /** Касание уведомления — какой экран открыть. */
    var onOpen: (OpenRequest) -> Unit = {}

    /** «Прошло» в уведомлении: какие платежи отметить; `done` — iPhone ждёт, пока запишем. */
    var onPassed: (refs: List<String>, done: () -> Unit) -> Unit = { _, done -> done() }

    // Делегат хранится здесь: центр уведомлений держит его слабой ссылкой.
    private val delegate = Delegate()

    /** При запуске (до того, как iPhone передаст касание уведомления, открывшего приложение). */
    fun start() {
        center.delegate = delegate
        center.setNotificationCategories(setOf(passedCategory(PASSED, "Прошло"), passedCategory(PASSED_ALL, "Всё прошло")))
        refreshAllowed()
    }

    private fun passedCategory(id: String, title: String): UNNotificationCategory {
        val action = UNNotificationAction.actionWithIdentifier(PASSED, title = title, options = UNNotificationActionOptionNone)
        return UNNotificationCategory.categoryWithIdentifier(
            id, actions = listOf(action), intentIdentifiers = emptyList<String>(), options = UNNotificationCategoryOptionNone,
        )
    }

    fun refreshAllowed() {
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            _allowed.value = status == UNAuthorizationStatusAuthorized ||
                status == UNAuthorizationStatusProvisional ||
                status == UNAuthorizationStatusEphemeral
        }
    }

    /** Спросить один раз (системный вопрос); уже отказали — открыть настройки Planovo в iPhone. [granted] — после согласия. */
    fun ask(openSettingsIfDenied: Boolean, granted: () -> Unit = {}) {
        center.getNotificationSettingsWithCompletionHandler { settings ->
            if (settings?.authorizationStatus == UNAuthorizationStatusNotDetermined) {
                center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge) { ok, _ ->
                    refreshAllowed()
                    if (ok) onMain(granted)
                }
            } else if (openSettingsIfDenied) {
                onMain { openSettings() }
            }
        }
    }

    private fun openSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
    }

    /**
     * Поставить напоминания [plan] вместо прежних. Уже показанное сегодня (тот же вид и день — время перенесли
     * на позже) второй раз не ставим.
     */
    fun replace(plan: List<PlannedReminder>) {
        center.getDeliveredNotificationsWithCompletionHandler { delivered ->
            val shown = delivered.orEmpty().mapNotNull { (it as? UNNotification)?.request?.identifier }.toSet()
            center.getPendingNotificationRequestsWithCompletionHandler { pending ->
                val old = pending.orEmpty().mapNotNull { (it as? UNNotificationRequest)?.identifier }.filter { it.startsWith(PREFIX) }
                if (old.isNotEmpty()) center.removePendingNotificationRequestsWithIdentifiers(old)
                for (p in plan) {
                    val id = "$PREFIX${p.reminder.kind.name}.${p.at.date}"
                    if (id in shown) continue
                    center.addNotificationRequest(request(id, p.reminder, trigger(p.at)), withCompletionHandler = null)
                }
            }
        }
    }

    /** Показать сейчас («Угроза»). */
    fun post(reminder: Reminder) {
        center.addNotificationRequest(request("planovo.now.${reminder.kind.name}", reminder, null), withCompletionHandler = null)
    }

    /** Крупная трата другого участника семьи (шаг 12.4); касание — лента на её дату. [id] — у разных трат свои. */
    fun post(notice: PartnerNotice, id: Long) {
        val content = UNMutableNotificationContent().apply {
            setTitle(notice.title)
            setBody(notice.text)
            setSound(UNNotificationSound.defaultSound)
            setThreadIdentifier("partner")
            setUserInfo(mapOf<Any?, Any?>(OPEN to OpenRequest.Feed(notice.date).encode()))
        }
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier("planovo.partner.$id", content, null), withCompletionHandler = null)
    }

    private fun request(id: String, r: Reminder, trigger: UNNotificationTrigger?): UNNotificationRequest {
        val content = UNMutableNotificationContent().apply {
            setTitle(r.title)
            setBody(r.text)
            setSound(UNNotificationSound.defaultSound)
            setThreadIdentifier(r.kind.name)
            if (r.done.isNotEmpty()) setCategoryIdentifier(if (r.done.size > 1) PASSED_ALL else PASSED)
            setUserInfo(mapOf<Any?, Any?>(OPEN to r.openRequest().encode(), REFS to r.done.map { encodeRef(OpRef.of(it)) }))
        }
        return UNNotificationRequest.requestWithIdentifier(id, content, trigger)
    }

    private fun trigger(at: LocalDateTime): UNCalendarNotificationTrigger {
        val parts = NSDateComponents().apply {
            setYear(at.year.toLong())
            setMonth(at.monthNumber.toLong())
            setDay(at.dayOfMonth.toLong())
            setHour(at.hour.toLong())
            setMinute(at.minute.toLong())
        }
        return UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(parts, repeats = false)
    }

    private class Delegate : NSObject(), UNUserNotificationCenterDelegateProtocol {
        /** Planovo открыт — уведомление всё равно показать (как на Android). */
        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            willPresentNotification: UNNotification,
            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
        ) {
            withCompletionHandler(UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound)
        }

        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            didReceiveNotificationResponse: UNNotificationResponse,
            withCompletionHandler: () -> Unit,
        ) {
            val info = didReceiveNotificationResponse.notification.request.content.userInfo
            if (didReceiveNotificationResponse.actionIdentifier == PASSED) {
                val refs = (info[REFS] as? List<*>).orEmpty().mapNotNull { it as? String }
                onMain { onPassed(refs, withCompletionHandler) }
                return
            }
            OpenRequest.parse(info[OPEN] as? String)?.let { request -> onMain { onOpen(request) } }
            withCompletionHandler()
        }
    }
}
