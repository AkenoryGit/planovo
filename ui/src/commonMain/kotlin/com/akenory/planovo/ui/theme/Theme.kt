package com.akenory.planovo.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity

/**
 * Тема «Графит» (этап 22): днём — светло-серый фон и белые плитки, ночью — графит; один яркий цвет — салатовый.
 * Динамические цвета Android (под обои) не используем. Цвета — [Palette], шрифты — [Fonts], [MoneyText], [HandText].
 */
@Composable
fun PlanovoTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val typography = remember(fontScale) { notebookTypography(fontScale) }
    CompositionLocalProvider(
        LocalSemanticColors provides if (dark) Palette.DarkSemantic else Palette.LightSemantic,
        LocalNotebook provides if (dark) Palette.DarkNotebook else Palette.LightNotebook,
    ) {
        MaterialTheme(
            colorScheme = if (dark) Palette.DarkScheme else Palette.LightScheme,
            typography = typography,
            content = content,
        )
    }
}
