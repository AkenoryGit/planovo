package com.akenory.planovo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Цвета «Графита» (этап 22, `docs/decisions.md` → «Дизайн «Графит»»): фон, плитки, один яркий салатовый.
 * Имена полей остались от «Тетради» (уберём в 22.10): paper — фон, sheet — плитка, highlight — вторая плитка
 * и выбранное, ink — салатовый для текста и значков, accent — салатовая заливка. Весь текст — не ниже 4,5 : 1
 * к фону и плиткам (проверяет `ThemeContrastTest`). В экранах цвета напрямую не задаём — только отсюда.
 */
@Immutable
data class NotebookColors(
    /** Фон экранов. */
    val paper: Color,
    /** Плитка, поле ввода, шторка. */
    val sheet: Color,
    /** Тонкие линии между строками. */
    val grid: Color,
    /** Было — красная линия полей; в «Графите» её нет (прозрачная). */
    val margin: Color,
    /** Салатовый для текста и значков: выбранное, «прошло», ссылки. */
    val ink: Color,
    /** Обычный текст. */
    val text: Color,
    /** Второстепенный текст и подписи. */
    val pencil: Color,
    /** Вторая плитка (внутри плитки), выбранная строка, сегодня. */
    val highlight: Color,
    /** Текст на заливке [ink]. */
    val onInk: Color,
    /** Салатовая заливка — главная кнопка, «прошло», малый виджет; одинакова в обеих темах. */
    val accent: Color = Color(0xFFC6F36B),
    /** Текст на [accent]. */
    val onAccent: Color = Color(0xFF121410),
    /** Рамки, пустые полосы прогресса, контур отметки «план». */
    val border: Color,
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
    /**
     * Цвета групп статей (этап 22): значок статьи и полоса «куда уходят деньги» — по группе иконки
     * ([com.akenory.planovo.ui.components.CategoryIcons.groupOf]): деньги, дом, транспорт, семья, здоровье,
     * еда и покупки, отдых и подарки, вещи и прочее. Рисунок — этим цветом, подложка — им же, прозрачным.
     */
    val groupInk: List<Color> = emptyList(),
)

/** Все цвета обеих тем в одном месте — их же проверяет тест контраста. */
object Palette {
    private val CategoryPalette = listOf(
        Color(0xFF3F6FB5), Color(0xFF2E7F7B), Color(0xFF557F35), Color(0xFF7E6519),
        Color(0xFFA35A26), Color(0xFFA0445A), Color(0xFF8149A0), Color(0xFF5458C2),
        Color(0xFF2A7596), Color(0xFF667236), Color(0xFF8E5537), Color(0xFF5F6675),
    )

    /** Тот же оттенок, светлее: контраст к тёмному фону ≥ 3 : 1. */
    private val CategoryPencilsDark = listOf(
        Color(0xFF6991CB), Color(0xFF399D98), Color(0xFF689C41), Color(0xFFAD8B22),
        Color(0xFFD17838), Color(0xFFC6788A), Color(0xFFAB7EC4), Color(0xFF8588D3),
        Color(0xFF3799C4), Color(0xFF859546), Color(0xFFC1805E), Color(0xFF888F9E),
    )

    val LightNotebook = NotebookColors(
        paper = Color(0xFFF1F2EE),
        sheet = Color(0xFFFFFFFF),
        grid = Color(0xFFE2E4DE),
        margin = Color.Transparent,
        ink = Color(0xFF3D6A00),
        text = Color(0xFF121410),
        pencil = Color(0xFF5B6168),
        highlight = Color(0xFFE7E9E3),
        onInk = Color(0xFFFFFFFF),
        border = Color(0xFFD3D6CE),
    )

    val DarkNotebook = NotebookColors(
        paper = Color(0xFF0E0F11),
        sheet = Color(0xFF1A1C20),
        grid = Color(0xFF26292E),
        margin = Color.Transparent,
        ink = Color(0xFFC6F36B),
        text = Color(0xFFF2F3F5),
        pencil = Color(0xFF9AA0A8),
        highlight = Color(0xFF2A2D33),
        onInk = Color(0xFF121410),
        border = Color(0xFF3A3E45),
    )

    val LightSemantic = SemanticColors(
        good = Color(0xFF176A46),
        warning = Color(0xFF9A4D00),
        critical = Color(0xFFB71C1C),
        warningContainer = Color(0xFFFBEBDA),
        criticalContainer = Color(0xFFFBE3E3),
        categories = CategoryPalette,
        categoryPencils = CategoryPalette,
        groupInk = listOf(
            Color(0xFF3D6A00), Color(0xFF5E35B1), Color(0xFF1A5FB4), Color(0xFFA0522D),
            Color(0xFF1D7A52), Color(0xFFB45A00), Color(0xFFAD1457), Color(0xFF4A5563),
        ),
    )

    val DarkSemantic = SemanticColors(
        good = Color(0xFF5FD3A0),
        warning = Color(0xFFF4A259),
        critical = Color(0xFFFF7A7A),
        warningContainer = Color(0xFF33261A),
        criticalContainer = Color(0xFF3A1E1E),
        categories = CategoryPalette,
        categoryPencils = CategoryPencilsDark,
        groupInk = listOf(
            Color(0xFFC6F36B), Color(0xFFB39DDB), Color(0xFF8AB4F8), Color(0xFFF6B88A),
            Color(0xFF5FD3A0), Color(0xFFF4A259), Color(0xFFF48FB1), Color(0xFFA9B4C2),
        ),
    )

    /**
     * Схема Material на цветах «Графита»: фон — [NotebookColors.paper], поверхности — плитки,
     * главный цвет — салатовый [NotebookColors.ink] (переключатели и системные окна выбора даты).
     */
    val LightScheme: ColorScheme = scheme(LightNotebook, LightSemantic, dark = false)
    val DarkScheme: ColorScheme = scheme(DarkNotebook, DarkSemantic, dark = true)

    private fun scheme(n: NotebookColors, s: SemanticColors, dark: Boolean): ColorScheme {
        val onHighlight = n.text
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
            surfaceVariant = n.highlight,
            onSurfaceVariant = n.pencil,
            surfaceTint = n.paper,
            inverseSurface = n.text,
            inverseOnSurface = n.paper,
            error = s.critical,
            onError = n.paper,
            errorContainer = s.criticalContainer,
            onErrorContainer = s.critical,
            outline = Color(0xFF7A808A),
            outlineVariant = n.border,
            scrim = Color(0xFF000000),
            surfaceBright = n.highlight,
            surfaceDim = n.paper,
            surfaceContainerLowest = n.paper,
            surfaceContainerLow = n.sheet,
            surfaceContainer = n.sheet,
            surfaceContainerHigh = n.sheet,
            surfaceContainerHighest = n.highlight,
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
            surfaceVariant = n.highlight,
            onSurfaceVariant = n.pencil,
            surfaceTint = n.paper,
            inverseSurface = n.text,
            inverseOnSurface = n.paper,
            error = s.critical,
            onError = n.sheet,
            errorContainer = s.criticalContainer,
            onErrorContainer = s.critical,
            outline = Color(0xFF7A808A),
            outlineVariant = n.border,
            scrim = Color(0xFF000000),
            surfaceBright = n.sheet,
            surfaceDim = n.highlight,
            surfaceContainerLowest = n.sheet,
            surfaceContainerLow = n.sheet,
            surfaceContainer = n.sheet,
            surfaceContainerHigh = n.sheet,
            surfaceContainerHighest = n.highlight,
        )
    }
}

val LocalNotebook = staticCompositionLocalOf { Palette.LightNotebook }

val LocalSemanticColors = staticCompositionLocalOf { Palette.LightSemantic }
