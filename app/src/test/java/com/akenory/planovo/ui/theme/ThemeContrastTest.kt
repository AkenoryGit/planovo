package com.akenory.planovo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ТЗ дизайна 3: весь текст тетради читается — не меньше 4,5 : 1 (WCAG AA) к бумаге, листочку и выделению
 * в обеих темах; значки статей «цветным карандашом» — не меньше 3 : 1 к бумаге.
 */
class ThemeContrastTest {
    private class Theme(val name: String, val n: NotebookColors, val s: SemanticColors, val m: ColorScheme)

    private val themes = listOf(
        Theme("светлая", Palette.LightNotebook, Palette.LightSemantic, Palette.LightScheme),
        Theme("тёмная", Palette.DarkNotebook, Palette.DarkSemantic, Palette.DarkScheme),
    )

    @Test
    fun textOnPaper() = themes.forEach { t ->
        val inks = mapOf(
            "текст" to t.n.text, "карандаш" to t.n.pencil, "чернила" to t.n.ink,
            "доход" to t.s.good, "ниже минимума" to t.s.warning, "ниже лимита" to t.s.critical,
        )
        val papers = mapOf(
            "бумага" to t.n.paper, "листочек" to t.n.sheet, "выделение" to t.n.highlight,
            // Карточки Material, пока они остаются на экранах (уходят в шагах 3–10).
            "surfaceContainerLow" to t.m.surfaceContainerLow, "surfaceContainerHighest" to t.m.surfaceContainerHighest,
        )
        inks.forEach { (ink, fg) -> papers.forEach { (paper, bg) -> check(t, "$ink на «$paper»", fg, bg, 4.5) } }
    }

    @Test
    fun textOnFills() = themes.forEach { t ->
        check(t, "текст на заливке чернилами", t.n.onInk, t.n.ink, 4.5)
        check(t, "«ниже минимума» на своей плашке", t.s.warning, t.s.warningContainer, 4.5)
        check(t, "«ниже лимита» на своей плашке", t.s.critical, t.s.criticalContainer, 4.5)
        check(t, "текст на выделении", t.m.onPrimaryContainer, t.m.primaryContainer, 4.5)
        check(t, "onSurface", t.m.onSurface, t.m.surface, 4.5)
        check(t, "onSurfaceVariant", t.m.onSurfaceVariant, t.m.surface, 4.5)
        check(t, "onPrimary", t.m.onPrimary, t.m.primary, 4.5)
        check(t, "onError", t.m.onError, t.m.error, 4.5)
        check(t, "сообщение внизу", t.m.inverseOnSurface, t.m.inverseSurface, 4.5)
        check(t, "«Отменить» в сообщении", t.m.inversePrimary, t.m.inverseSurface, 4.5)
        check(t, "рамка поля ввода", t.m.outline, t.m.surface, 3.0)
    }

    @Test
    fun categoryColors() = themes.forEach { t ->
        t.s.categoryPencils.forEachIndexed { i, c -> check(t, "статья $i карандашом по бумаге", c, t.n.paper, 3.0) }
        t.s.categories.forEachIndexed { i, c -> check(t, "белый значок на статье $i", Color.White, c, 4.5) }
    }

    @Test
    fun decorationsStayPale() = themes.forEach { t ->
        // Клетка — украшение: заметна, но не спорит с текстом.
        val grid = contrast(t.n.grid, t.n.paper)
        assertTrue("${t.name}: клетка ${fmt(grid)} — слишком ярко", grid < 1.6)
    }

    private fun check(t: Theme, what: String, fg: Color, bg: Color, min: Double) {
        val c = contrast(fg, bg)
        assertTrue("${t.name}: $what — ${fmt(c)} : 1, нужно не меньше $min", c >= min)
    }

    private fun fmt(x: Double) = (kotlin.math.round(x * 100) / 100).toString()

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Относительная яркость по WCAG 2.1. */
    private fun luminance(c: Color): Double {
        fun lin(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }
}
