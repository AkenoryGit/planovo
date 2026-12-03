package com.akenory.planovo.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.akenory.planovo.ui.PlanovoScreens
import com.akenory.planovo.ui.PlatformUi
import com.akenory.planovo.ui.ThemeMode
import com.akenory.planovo.ui.components.BackGestures
import com.akenory.planovo.ui.components.LocalBackGestures
import com.akenory.planovo.ui.components.edgeSwipeBack
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.PlanovoTheme
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.UIKit.UIViewController

/**
 * Planovo на iPhone: общие экраны и общая модель ([IosApp]) в окне UIKit (шаг 12.2); файлы, уведомления,
 * «Поделиться» — через системные окна iPhone (шаг 12.3). Вызывается из Swift —
 * `MainViewControllerKt.MainViewController()` в `iosApp/iosApp/ContentView.swift`.
 */
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController = ComposeUIViewController {
    val model = remember { IosApp.model }
    val device by model.device.collectAsStateWithLifecycle()
    val notificationsAllowed by IosNotifications.allowed.collectAsStateWithLifecycle()
    val dark = when (device.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val gestures = remember { BackGestures() }
    PlanovoTheme(dark = dark, grid = device.grid) {
        BoxWithConstraints(Modifier.fillMaxSize().background(LocalNotebook.current.paper).edgeSwipeBack(gestures)) {
            CompositionLocalProvider(LocalBackGestures provides gestures) {
                PlanovoScreens(
                    model = model,
                    platform = PlatformUi(
                        files = IosApp.files(notificationsAllowed),
                        widthDp = maxWidth.value.toInt(),
                        versionName = Bundle.version,
                        versionCode = Bundle.build,
                        backupFolderName = remember(device.backupFolder) { IosApp.folderName() },
                        shareInvite = { invite ->
                            val code = invite.code.chunked(3).joinToString(" ")
                            shareText(
                                "Приглашение в общий бюджет Planovo: код $code (действует сутки). " +
                                    "Поставьте Planovo, войдите по почте и введите код в «Ещё» → «Семья».\n${invite.link}",
                            )
                        },
                        shareReport = ::shareText,
                        sharePicture = ::sharePicture,
                        shareText = ::shareText,
                    ),
                )
            }
        }
    }
}

/** При запуске приложения (Swift, `iOSApp.init`): уведомления — до первого экрана, чтобы касание открыло нужный. */
@Suppress("unused")
fun startPlanovo() = IosApp.start()

/** iPhone выдал токен тихих пушей (Swift, `AppDelegate`); null — не вышло. */
@Suppress("unused")
fun onPushToken(token: NSData?) = IosPushTokens.received(token)

/**
 * Тихий пуш «в семье есть новое» (Swift, `AppDelegate`): забрать изменения; [done] — получили ли данные
 * (iPhone ждёт ответа не дольше 30 секунд).
 */
@Suppress("unused")
fun onRemotePush(userInfo: Map<Any?, *>, done: (Boolean) -> Unit) {
    val head = when (val value = userInfo["head"]) {
        is String -> value.toLongOrNull()
        is NSNumber -> value.longLongValue
        else -> null
    }
    IosApp.onRemotePush(head, done)
}

/** Как перерисовать виджеты (Swift: `WidgetCenter.shared.reloadAllTimelines()`), — при запуске. */
@Suppress("unused")
fun setWidgetReloader(reload: () -> Unit) {
    IosWidgets.reload = reload
}

/** Ссылка `planovo://…` (касание виджета) — открыть нужный экран. */
@Suppress("unused")
fun openUrl(url: String) = IosApp.openUrl(url)
