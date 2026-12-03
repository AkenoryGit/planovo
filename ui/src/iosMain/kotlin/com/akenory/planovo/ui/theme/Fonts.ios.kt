package com.akenory.planovo.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import com.akenory.planovo.ui.ios.Bundle

/**
 * Шрифты тетради на iPhone — те же файлы, что на Android (`ui/src/androidMain/res/font`): Xcode кладёт папку
 * `font` в пакет приложения. Нет файла (ошибка сборки) — системный шрифт, приложение не падает.
 */
internal actual val platformFonts: FontSet = FontSet(
    text = family(FontFamily.Default, "golos_regular" to FontWeight.Normal, "golos_medium" to FontWeight.Medium, "golos_semibold" to FontWeight.SemiBold),
    money = family(FontFamily.Monospace, "jetbrains_mono_semibold" to FontWeight.SemiBold, "jetbrains_mono_bold" to FontWeight.Bold),
    hand = family(FontFamily.Cursive, "caveat_medium" to FontWeight.Medium, "caveat_bold" to FontWeight.Bold),
)

private fun family(fallback: FontFamily, vararg files: Pair<String, FontWeight>): FontFamily {
    val fonts = files.mapNotNull { (name, weight) -> Bundle.bytes(name, "ttf", "font")?.let { Font(name, it, weight) } }
    return if (fonts.size == files.size) FontFamily(fonts) else fallback
}
