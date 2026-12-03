package com.akenory.planovo.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import com.akenory.planovo.ui.ios.AppleButtonTap
import com.akenory.planovo.ui.ios.Bundle
import com.akenory.planovo.ui.ios.appleIdButton
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.Palette
import kotlin.math.abs

/**
 * На iPhone системной кнопки «Назад» нет — «назад» здесь жест от левого края экрана, как в приложениях iOS
 * ([edgeSwipeBack]): он вызывает последний включённый BackHandler, как кнопка «Назад» на Android.
 */
@Composable
actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
    val gestures = LocalBackGestures.current ?: return
    val entry = remember { BackGestures.Entry(enabled, onBack) }
    SideEffect {
        entry.enabled = enabled
        entry.onBack = onBack
    }
    DisposableEffect(gestures, entry) {
        gestures.add(entry)
        onDispose { gestures.remove(entry) }
    }
}

/** Кто сейчас ждёт «назад»: позже добавленный и включённый — первый (как на Android). */
class BackGestures {
    class Entry(var enabled: Boolean, var onBack: () -> Unit)

    private val entries = mutableListOf<Entry>()

    fun add(entry: Entry) {
        entries += entry
    }

    fun remove(entry: Entry) {
        entries -= entry
    }

    /** «Назад»; false — назад некуда. */
    fun back(): Boolean {
        val entry = entries.lastOrNull { it.enabled } ?: return false
        entry.onBack()
        return true
    }
}

val LocalBackGestures = staticCompositionLocalOf<BackGestures?> { null }

/**
 * Жест «назад»: палец лёг у левого края (до 24 dp) и ушёл вправо больше чем на 64 dp — заметно больше вбок,
 * чем вверх-вниз. Срабатывает, когда палец отпустили; касания экрану не мешает (смотрит, не перехватывая).
 */
fun Modifier.edgeSwipeBack(gestures: BackGestures): Modifier = pointerInput(gestures) {
    val edge = 24.dp.toPx()
    val distance = 64.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.x > edge) return@awaitEachGesture
        var last = down.position
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if (!change.pressed) break
            last = change.position
        }
        val dx = last.x - down.position.x
        val dy = last.y - down.position.y
        if (dx > distance && dx > 2 * abs(dy)) gestures.back()
    }
}

/** Лицензии — папка `licenses` в пакете приложения (те же файлы, что в assets на Android). */
@Composable
actual fun rememberFontLicenses(): String? = remember {
    Bundle.texts("txt", "licenses").takeIf { it.isNotEmpty() }?.joinToString("\n\n— — —\n\n") { it.second.trim() }
}

/** VoiceOver: «Расходы, выбрано, кнопка» — значение элемента (accessibilityValue). */
actual fun Modifier.selectedWords(selected: Boolean): Modifier =
    if (selected) semantics { stateDescription = "выбрано" } else this

/**
 * Системная кнопка Apple внутри экрана Compose (UIKitView): её вид, надпись «Вход с Apple» и чтение VoiceOver
 * задаёт Apple. Тема поменялась — кнопка пересоздаётся другого цвета.
 */
@Composable
actual fun AppleSignInButton(onClick: () -> Unit, enabled: Boolean, modifier: Modifier) {
    val dark = LocalNotebook.current == Palette.DarkNotebook
    val tap = remember { AppleButtonTap() }
    SideEffect { tap.action = onClick }
    key(dark) {
        UIKitView(
            factory = { appleIdButton(dark, tap) },
            modifier = modifier.height(48.dp),
            update = { button ->
                button.enabled = enabled
                button.alpha = if (enabled) 1.0 else 0.5
            },
            properties = UIKitInteropProperties(isInteractive = true, isNativeAccessibilityEnabled = true),
        )
    }
}
