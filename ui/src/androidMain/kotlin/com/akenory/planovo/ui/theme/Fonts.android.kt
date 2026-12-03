package com.akenory.planovo.ui.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.akenory.planovo.ui.R

/** Шрифты тетради на Android — ресурсы `res/font` модуля ui (пересобрать: `bash tools/fonts/subset.sh`). */
internal actual val platformFonts: FontSet = FontSet(
    text = FontFamily(
        Font(R.font.golos_regular, FontWeight.Normal),
        Font(R.font.golos_medium, FontWeight.Medium),
        Font(R.font.golos_semibold, FontWeight.SemiBold),
    ),
    money = FontFamily(
        Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold),
        Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
    ),
    hand = FontFamily(
        Font(R.font.caveat_medium, FontWeight.Medium),
        Font(R.font.caveat_bold, FontWeight.Bold),
    ),
)
