package com.akenory.planovo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Цвета тетради (ТЗ дизайна, раздел 3): бумага, клетка, поля и ручки.
 * Клетка и поля — украшение и нарочно бледные; весь текст — не ниже 4,5 : 1 к бумаге и листочку
 * (проверяет `ThemeContrastTest`). В экранах цвета напрямую не задаём — только отсюда и из схемы Material.
 */
@Immutable
data class NotebookColors(
    /** Фон экранов. */
    val paper: Color,
    /** Листочек, поле ввода, шторка поверх бумаги. */
    val sheet: Color,
    /** Линии клетки. */
    val grid: Color,
    /** Красная линия полей — бледная, не путать с тревожным красным. */
    val margin: Color,
    /** Синие чернила: заголовки, выбранное, кнопки. */
    val ink: Color,
    /** Обычный текст. */
    val text: Color,
    /** «Карандаш»: подписи и второстепенное. */
    val pencil: Color,
    /** Выделение маркером: сегодня, выбранный день, выбранные строки. */
    val highlight: Color,
    /** Текст на заливке чернилами (основная кнопка, выбранный чип). */
    val onInk: Color,
)

/**
 * Смысловые цвета (ТЗ, раздел 7). Фиксированные, не зависят от обоев телефона:
 * зелёный — доходы и плюс; оранжевый — ниже минимума (долг по кредиткам);
 * красный — ниже «минус лимит» и удаление. Обычные расходы красным не красим.
 */
@Immutable
data class SemanticColors(
    val good: Color,
    val warning: Color,
    val critical: Color,
    /** Подложки плашек и выделений под те же смыслы. */
    val warningContainer: Color,
    val criticalContainer: Color,
    /** Палитра статей — 12 спокойных оттенков (ТЗ 7), белая буква или значок поверх. */
    val categories: List<Color>,
    /**
     * Те же 12 статей «цветным карандашом» по бумаге (ТЗ дизайна 3): контур значка статьи.
     * В тёмной теме осветлены, чтобы читались на тёмной бумаге (≥ 3 : 1).
     */
    val categoryPencils: List<Color>,
)

/** Все цвета обеих тем в одном месте — их же проверяет тест контраста. */
object Palette {
    private val CategoryPalette = listOf(
        Color(0xFF3F6FB5), Color(0xFF2E7F7B), Color(0xFF557F35), Color(0xFF7E6519),
        Color(0xFFA35A26), Color(0xFFA0445A), Color(0xFF8149A0), Color(0xFF5458C2),
        Color(0xFF2A7596), Color(0xFF667236), Color(0xFF8E5537), Color(0xFF5F6675),
    )

    /** Тот же оттенок, светлее: контраст к тёмной бумаге ≈ 5,5 : 1. */
    private val CategoryPencilsDark = listOf(
        Color(0xFF6991CB), Color(0xFF399D98), Color(0xFF689C41), Color(0xFFAD8B22),
        Color(0xFFD17838), Color(0xFFC6788A), Color(0xFFAB7EC4), Color(0xFF8588D3),
        Color(0xFF3799C4), Color(0xFF859546), Color(0xFFC1805E), Color(0xFF888F9E),
    )

    val LightNotebook = NotebookColors(
        paper = Color(0xFFFCFCFA),
        sheet = Color(0xFFFFFFFF),
        grid = Color(0xFFDCE6F4),
        margin = Color(0xFFE9A3A3),
        ink = Color(0xFF1D3C8F),
        text = Color(0xFF1F2430),
        pencil = Color(0xFF5D6475),
        highlight = Color(0xFFEAF0FB),
        onInk = Color(0xFFFFFFFF),
    )

    val DarkNotebook = NotebookColors(
        paper = Color(0xFF13161D),
        sheet = Color(0xFF1B2029),
        grid = Color(0xFF1F2633),
        margin = Color(0xFF5A2E33),
        ink = Color(0xFF8FB0FF),
        text = Color(0xFFE6E8EE),
        pencil = Color(0xFFA0A7B5),
        highlight = Color(0xFF1C2640),
        onInk = Color(0xFF0F1A33),
    )

    val LightSemantic = SemanticColors(
        good = Color(0xFF217A44),
        warning = Color(0xFFA65300),
        critical = Color(0xFFBA2B2A),
        warningContainer = Color(0xFFFFF1E0),
        criticalContainer = Color(0xFFFBE6E5),
        categories = CategoryPalette,
        categoryPencils = CategoryPalette,
    )

    val DarkSemantic = SemanticColors(
        good = Color(0xFF6CD39A),
        warning = Color(0xFFFFB25C),
        critical = Color(0xFFFF7A70),
        warningContainer = Color(0xFF3A2A12),
        criticalContainer = Color(0xFF3D1C1C),
        categories = CategoryPalette,
        categoryPencils = CategoryPencilsDark,
    )

    /**
     * Схема Material, перенастроенная на тетрадь: фон и поверхности — бумага, главный цвет — чернила,
     * «контейнеры» — листочек и чуть затенённая бумага (пока на экранах остаются карточки Material).
     */
    val LightScheme: ColorScheme = scheme(LightNotebook, LightSemantic, dark = false)
    val DarkScheme: ColorScheme = scheme(DarkNotebook, DarkSemantic, dark = true)

    private fun scheme(n: NotebookColors, s: SemanticColors, dark: Boolean): ColorScheme {
        val onHighlight = if (dark) Color(0xFFDDE6FF) else n.ink
        return if (dark) darkColorScheme(
            primary = n.ink,
            onPrimary = n.onInk,
            primaryContainer = n.highlight,
            onPrimaryContainer = onHighlight,
            inversePrimary = LightNotebook.ink,
            secondary = n.ink,
            onSecondary = n.onInk,
            secondaryContainer = n.highlight,
            onSecondaryContainer = onHighlight,
            tertiary = n.ink,
            onTertiary = n.onInk,
            tertiaryContainer = n.highlight,
            onTertiaryContainer = onHighlight,
            background = n.paper,
            onBackground = n.text,
            surface = n.paper,
            onSurface = n.text,
            surfaceVariant = Color(0xFF2E3442),
            onSurfaceVariant = n.pencil,
            surfaceTint = n.paper,
            inverseSurface = n.text,
            inverseOnSurface = Color(0xFF1F2430),
            error = s.critical,
            onError = n.paper,
            errorContainer = s.criticalContainer,
            onErrorContainer = s.critical,
            outline = Color(0xFF7D8597),
            outlineVariant = Color(0xFF2F3644),
            scrim = Color(0xFF000000),
            surfaceBright = Color(0xFF262C38),
            surfaceDim = n.paper,
            surfaceContainerLowest = Color(0xFF0F1218),
            surfaceContainerLow = n.sheet,
            surfaceContainer = Color(0xFF1F2430),
            surfaceContainerHigh = Color(0xFF262C38),
            surfaceContainerHighest = Color(0xFF2E3442),
        ) else lightColorScheme(
            primary = n.ink,
            onPrimary = n.onInk,
            primaryContainer = n.highlight,
            onPrimaryContainer = onHighlight,
            inversePrimary = DarkNotebook.ink,
            secondary = n.ink,
            onSecondary = n.onInk,
            secondaryContainer = n.highlight,
            onSecondaryContainer = onHighlight,
            tertiary = n.ink,
            onTertiary = n.onInk,
            tertiaryContainer = n.highlight,
            onTertiaryContainer = onHighlight,
            background = n.paper,
            onBackground = n.text,
            surface = n.paper,
            onSurface = n.text,
            surfaceVariant = Color(0xFFEEF1F5),
            onSurfaceVariant = n.pencil,
            surfaceTint = n.paper,
            inverseSurface = n.text,
            inverseOnSurface = Color(0xFFF2F3F5),
            error = s.critical,
            onError = n.sheet,
            errorContainer = s.criticalContainer,
            onErrorContainer = s.critical,
            outline = Color(0xFF6E7486),
            outlineVariant = Color(0xFFD5DCE8),
            scrim = Color(0xFF000000),
            surfaceBright = n.sheet,
            surfaceDim = Color(0xFFE4E8EE),
            surfaceContainerLowest = n.sheet,
            surfaceContainerLow = Color(0xFFF8F9FB),
            surfaceContainer = Color(0xFFF4F5F8),
            surfaceContainerHigh = Color(0xFFF1F3F6),
            surfaceContainerHighest = Color(0xFFEEF1F5),
        )
    }
}

val LocalNotebook = staticCompositionLocalOf { Palette.LightNotebook }

val LocalSemanticColors = staticCompositionLocalOf { Palette.LightSemantic }
