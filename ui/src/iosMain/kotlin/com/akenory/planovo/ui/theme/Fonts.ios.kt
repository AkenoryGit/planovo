package com.akenory.planovo.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import com.akenory.planovo.ui.ios.Bundle

/**
 * Шрифты «Графита» на iPhone — те же файлы, что на Android (`ui/src/androidMain/res/font`): Xcode кладёт папку
 * `font` в пакет приложения. Нет файла (ошибка сборки) — системный шрифт, приложение не падает.
 */
internal actual val platformFonts: FontSet = run {
    val inter = family(
        FontFamily.Default,
        "inter_regular" to FontWeight.Normal, "inter_medium" to FontWeight.Medium,
        "inter_semibold" to FontWeight.SemiBold, "inter_bold" to FontWeight.Bold,
    )
    val grotesk = family(
        FontFamily.Default,
        "space_grotesk_medium" to FontWeight.Medium, "space_grotesk_semibold" to FontWeight.SemiBold,
        "space_grotesk_bold" to FontWeight.Bold,
    )
    FontSet(text = inter, money = grotesk, hand = inter)
}

private fun family(fallback: FontFamily, vararg files: Pair<String, FontWeight>): FontFamily {
    val fonts = files.mapNotNull { (name, weight) -> Bundle.bytes(name, "ttf", "font")?.let { Font(name, it, weight) } }
    return if (fonts.size == files.size) FontFamily(fonts) else fallback
}
