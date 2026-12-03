package com.akenory.planovo.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Шрифты тетради (ТЗ дизайна, раздел 4), вшиты в приложение, лицензия SIL OFL 1.1:
 * Golos Text — весь текст, JetBrains Mono — суммы, Caveat — «от руки» (не меньше 18 sp и никогда для сумм).
 * Файлы шрифтов — у платформы ([platformFonts]): на Android — ресурсы `res/font` модуля ui.
 */
object Fonts {
    val text: FontFamily get() = platformFonts.text
    val money: FontFamily get() = platformFonts.money
    val hand: FontFamily get() = platformFonts.hand
}

/** Семейства шрифтов тетради, собранные платформой из своих файлов. */
class FontSet(val text: FontFamily, val money: FontFamily, val hand: FontFamily)

/** Шрифты тетради на этой платформе (Golos Text, JetBrains Mono, Caveat — те же файлы, что на Android). */
internal expect val platformFonts: FontSet

/** Цифры одинаковой ширины — суммы и даты в тексте стоят ровным столбиком (ТЗ 7). */
private const val TABULAR = "tnum"

/** Сжатие сумм — как на макете C. */
private val TIGHT = (-0.03).em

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
 * Суммы — JetBrains Mono (ТЗ дизайна 4): главная 38 / 48, крупная 20 / 24, в строке 15 / 24, мелкая 13 / 20.
 * Моноширинный шрифт сам ставит цифры столбиком; буквы чуть сжаты, как на макете, — иначе пробелы
 * между тысячами выглядят двойными.
 */
object MoneyText {
    val hero = style(Fonts.money, FontWeight.Bold, 38, 48, spacing = TIGHT)
    val big = style(Fonts.money, FontWeight.Bold, 20, 24, spacing = TIGHT)
    val list = style(Fonts.money, FontWeight.SemiBold, 15, 24, spacing = TIGHT)
    val caption = style(Fonts.money, FontWeight.SemiBold, 13, 20, spacing = TIGHT)
}

/**
 * «От руки» — Caveat (ТЗ дизайна 4): заголовок экрана 40 / 48, раздела 28 / 36, пометка 24 / 24
 * (вкладки, даты на полях), «ещё N» 21 / 24, мелкая пометка 18 / 20 — меньше 18 sp рукописный не делаем.
 */
object HandText {
    val screen = style(Fonts.hand, FontWeight.Bold, 40, 48)
    val section = style(Fonts.hand, FontWeight.Bold, 28, 36)
    val note = style(Fonts.hand, FontWeight.Bold, 24, 24)
    val more = style(Fonts.hand, FontWeight.Bold, 21, 24)
    /** Дата на полях: «14.10» занимает 2 em — 40 dp из 48 dp полей. */
    val margin = style(Fonts.hand, FontWeight.Medium, 20, 24)
    /** Число дня на полях ленты — 26 / 40, на строку дня. */
    val dayNumber = style(Fonts.hand, FontWeight.Bold, 26, 40)
    /** Месяц в шапке ленты — 34 / 40. */
    val month = style(Fonts.hand, FontWeight.Bold, 34, 40)
    val small = style(Fonts.hand, FontWeight.Medium, 18, 20)
}

/** Рукописное растёт со шрифтом телефона не больше чем до 130 % (ТЗ дизайна 9): оно и так крупное. */
const val HAND_SCALE_MAX = 1.3f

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
 * Стили Material на шрифтах тетради. Крупные (display, headline, titleLarge) — «от руки»:
 * заголовки экранов, шторок и диалогов. Только displayLarge и displayMedium — цифры часов
 * в системном выборе времени — моноширинные. Остальное — Golos Text по ТЗ 4:
 * текст 15 / 24, подпись 13 / 20, метки и кнопки — SemiBold 13–15 / 20; меньше 12 sp не бывает.
 * Рукописные стили не растут больше чем до 130 % ([capScale]).
 */
internal fun notebookTypography(fontScale: Float) = Typography(
    displayLarge = style(Fonts.money, FontWeight.SemiBold, 57, 64, spacing = (-0.02).em),
    displayMedium = style(Fonts.money, FontWeight.SemiBold, 45, 52, spacing = (-0.02).em),
    displaySmall = style(Fonts.hand, FontWeight.Bold, 44, 52).capScale(fontScale),
    headlineLarge = HandText.screen.capScale(fontScale),
    headlineMedium = HandText.screen.capScale(fontScale),
    headlineSmall = HandText.section.capScale(fontScale),
    titleLarge = HandText.section.capScale(fontScale),
    titleMedium = style(Fonts.text, FontWeight.SemiBold, 16, 24, tabular = true),
    titleSmall = style(Fonts.text, FontWeight.SemiBold, 14, 20, tabular = true),
    bodyLarge = style(Fonts.text, FontWeight.Normal, 15, 24, tabular = true),
    bodyMedium = style(Fonts.text, FontWeight.Normal, 14, 20, tabular = true),
    bodySmall = style(Fonts.text, FontWeight.Normal, 13, 20, tabular = true),
    labelLarge = style(Fonts.text, FontWeight.SemiBold, 14, 20, tabular = true),
    labelMedium = style(Fonts.text, FontWeight.SemiBold, 13, 20, tabular = true),
    labelSmall = style(Fonts.text, FontWeight.Medium, 12, 16, tabular = true),
)
