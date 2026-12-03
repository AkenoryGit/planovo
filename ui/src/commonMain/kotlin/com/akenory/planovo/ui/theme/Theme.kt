package com.akenory.planovo.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity

/** «Клетка на фоне» (настройка телефона, ТЗ дизайна 7): выключена — чистая бумага, поля остаются. */
val LocalPaperGrid = staticCompositionLocalOf { true }

/**
 * Тема «Тетрадь» (ТЗ дизайна): днём — белая бумага и синие чернила, ночью — тёмно-синяя бумага
 * и светлые чернила. Динамические цвета Android (под обои) не используем: тетрадь всегда сине-белая.
 * Цвета — [Palette], шрифты — [Fonts], [MoneyText], [HandText]; [grid] — рисовать ли клетку.
 */
@Composable
fun PlanovoTheme(dark: Boolean = isSystemInDarkTheme(), grid: Boolean = true, content: @Composable () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val typography = remember(fontScale) { notebookTypography(fontScale) }
    CompositionLocalProvider(
        LocalSemanticColors provides if (dark) Palette.DarkSemantic else Palette.LightSemantic,
        LocalNotebook provides if (dark) Palette.DarkNotebook else Palette.LightNotebook,
        LocalPaperGrid provides grid,
    ) {
        MaterialTheme(
            colorScheme = if (dark) Palette.DarkScheme else Palette.LightScheme,
            typography = typography,
            content = content,
        )
    }
}
