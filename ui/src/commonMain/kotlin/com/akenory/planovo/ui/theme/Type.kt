package com.akenory.planovo.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Шрифты «Графита» (этап 22), вшиты в приложение, лицензия SIL OFL 1.1: Inter — текст и заголовки
 * ([hand] — заголовки, имя осталось от «Тетради»), Space Grotesk — суммы (в нём нет кириллицы: буквы в суммах
 * телефон берёт из системного шрифта). Файлы — у платформы ([platformFonts]): на Android — `res/font` модуля ui.
 */
object Fonts {
    val text: FontFamily get() = platformFonts.text
    val money: FontFamily get() = platformFonts.money
    val hand: FontFamily get() = platformFonts.hand
}

/** Семейства шрифтов, собранные платформой из своих файлов. */
class FontSet(val text: FontFamily, val money: FontFamily, val hand: FontFamily)

/** Шрифты на этой платформе (Inter и Space Grotesk — те же файлы, что на Android). */
internal expect val platformFonts: FontSet

/** Цифры одинаковой ширины — суммы и даты в тексте стоят ровным столбиком (ТЗ 7). */
private const val TABULAR = "tnum"

/** Сжатие крупных сумм и заголовков — как на макете «Графит». */
private val TIGHT = (-0.02).em

/** Основа всех стилей — стиль Material (без отступов шрифта, строка по центру), чтобы вести себя как Material. */
private val Base = Typography().bodyLarge.copy(fontFeatureSettings = null)

private fun style(family: FontFamily, weight: FontWeight, size: Int, line: Int, spacing: TextUnit = 0.sp, tabular: Boolean = false) =
    Base.copy(
        fontFamily = family,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = line.sp,
        letterSpacing = spacing,
        fontFeatureSettings = if (tabular) TABULAR else null,
    )

/**
 * Суммы — Space Grotesk с цифрами одинаковой ширины: главная 40 / 48, крупная 22 / 28, в строке 16 / 24,
 * мелкая 13 / 20.
 */
object MoneyText {
    val hero = style(Fonts.money, FontWeight.Bold, 40, 48, spacing = TIGHT, tabular = true)
    val big = style(Fonts.money, FontWeight.SemiBold, 22, 28, spacing = TIGHT, tabular = true)
    val list = style(Fonts.money, FontWeight.Medium, 16, 24, tabular = true)
    val caption = style(Fonts.money, FontWeight.Medium, 13, 20, tabular = true)
}

/**
 * Заголовки — Inter (имя «HandText» осталось от «Тетради», уберём в 22.10): экран 28 / 34, раздел 18 / 24,
 * пометка 15 / 20, «ещё N» 14 / 20, дата 13 / 18, число дня 20 / 28, месяц 22 / 28, мелкая 13 / 18.
 */
object HandText {
    val screen = style(Fonts.hand, FontWeight.Bold, 28, 34, spacing = TIGHT)
    val section = style(Fonts.hand, FontWeight.SemiBold, 18, 24)
    val note = style(Fonts.hand, FontWeight.SemiBold, 15, 20)
    val more = style(Fonts.hand, FontWeight.SemiBold, 14, 20)
    /** Дата слева от строки («14.10»). */
    val margin = style(Fonts.hand, FontWeight.Medium, 13, 18, tabular = true)
    /** Число дня в ленте. */
    val dayNumber = style(Fonts.money, FontWeight.SemiBold, 20, 28, tabular = true)
    /** Месяц в шапке ленты. */
    val month = style(Fonts.hand, FontWeight.Bold, 22, 28, spacing = TIGHT)
    val small = style(Fonts.hand, FontWeight.Medium, 13, 18)
}

/** Заголовки растут со шрифтом телефона не больше чем до 160 %: они и так крупные. */
const val HAND_SCALE_MAX = 1.6f

/** [this], уменьшенный так, чтобы при шрифте телефона [fontScale] вырасти не больше чем в [max] раз. */
fun TextStyle.capScale(fontScale: Float, max: Float = HAND_SCALE_MAX): TextStyle {
    if (fontScale <= max) return this
    val k = max / fontScale
    return copy(
        fontSize = if (fontSize.isSp) fontSize * k else fontSize,
        lineHeight = if (lineHeight.isSp) lineHeight * k else lineHeight,
    )
}

/**
 * Стили Material на шрифтах «Графита»: крупные (display, headline, titleLarge) — заголовки Inter Bold,
 * displayLarge и displayMedium (цифры в системном выборе времени) — Space Grotesk, остальное — Inter:
 * текст 15 / 22, подпись 13 / 18, метки и кнопки — SemiBold 13–15 / 20; меньше 12 sp не бывает.
 */
internal fun notebookTypography(fontScale: Float) = Typography(
    displayLarge = style(Fonts.money, FontWeight.SemiBold, 57, 64, spacing = TIGHT),
    displayMedium = style(Fonts.money, FontWeight.SemiBold, 45, 52, spacing = TIGHT),
    displaySmall = style(Fonts.hand, FontWeight.Bold, 36, 44, spacing = TIGHT).capScale(fontScale),
    headlineLarge = HandText.screen.capScale(fontScale),
    headlineMedium = HandText.screen.capScale(fontScale),
    headlineSmall = style(Fonts.hand, FontWeight.Bold, 22, 28, spacing = TIGHT).capScale(fontScale),
    titleLarge = style(Fonts.hand, FontWeight.Bold, 22, 28, spacing = TIGHT).capScale(fontScale),
    titleMedium = style(Fonts.text, FontWeight.SemiBold, 16, 22, tabular = true),
    titleSmall = style(Fonts.text, FontWeight.SemiBold, 14, 20, tabular = true),
    bodyLarge = style(Fonts.text, FontWeight.Normal, 15, 22, tabular = true),
    bodyMedium = style(Fonts.text, FontWeight.Normal, 14, 20, tabular = true),
    bodySmall = style(Fonts.text, FontWeight.Normal, 13, 18, tabular = true),
    labelLarge = style(Fonts.text, FontWeight.SemiBold, 14, 20, tabular = true),
    labelMedium = style(Fonts.text, FontWeight.SemiBold, 13, 18, tabular = true),
    labelSmall = style(Fonts.text, FontWeight.Medium, 12, 16, tabular = true),
)
