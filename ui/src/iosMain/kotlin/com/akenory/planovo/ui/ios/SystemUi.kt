@file:OptIn(ExperimentalForeignApi::class)

package com.akenory.planovo.ui.ios

import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Выполнить в главном потоке (UIKit — только там; ответы системы приходят в других потоках). */
internal fun onMain(block: () -> Unit) {
    dispatch_async(dispatch_get_main_queue(), block)
}

/** Главное окно приложения. */
internal fun keyWindow(): UIWindow? =
    UIApplication.sharedApplication.connectedScenes
        .mapNotNull { it as? UIWindowScene }
        .flatMap { scene -> scene.windows.mapNotNull { it as? UIWindow } }
        .let { windows -> windows.firstOrNull { it.keyWindow } ?: windows.firstOrNull() }

/** Верхний экран — от него показываются системные окна (выбор файла, «Поделиться»). */
internal fun topViewController(): UIViewController? {
    var top = keyWindow()?.rootViewController ?: return null
    while (true) top = top.presentedViewController ?: return top
}

/** Системное «Поделиться» с текстом (приглашение в семью, отчёт о проблеме). */
internal fun shareText(text: String) {
    val sheet = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
    topViewController()?.presentViewController(sheet, animated = true, completion = null)
}

/**
 * «Скрывать экран в переключателе» (ТЗ 11): пока Planovo не активен, поверх окна — чистый лист цвета бумаги
 * (в переключателе приложений сумм не видно). Снимки экрана iPhone запретить не даёт — только это.
 */
internal object SwitcherCover {
    private var cover: UIView? = null

    fun show(dark: Boolean) {
        val window = keyWindow() ?: return
        if (cover != null) return
        val view = UIView(frame = window.bounds)
        view.backgroundColor = if (dark) {
            UIColor(red = 0x13 / 255.0, green = 0x16 / 255.0, blue = 0x1D / 255.0, alpha = 1.0)
        } else {
            UIColor(red = 0xFC / 255.0, green = 0xFC / 255.0, blue = 0xFA / 255.0, alpha = 1.0)
        }
        window.addSubview(view)
        cover = view
    }

    fun hide() {
        cover?.removeFromSuperview()
        cover = null
    }
}
