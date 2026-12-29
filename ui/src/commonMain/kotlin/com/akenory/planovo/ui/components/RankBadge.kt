package com.akenory.planovo.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Ranks
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Значок ранга «Медаль растёт» (этап 22, выбор Дмитрия 04.12; холст «Значки рангов», вариант А): векторный
 * рисунок в поле 120 × 120, одинаковый на Android и iPhone. С рангом медаль богатеет: круг (0–1) → шестигранник
 * (2–3) → восьмигранник (4–5) → звезда-розетка (6–7) → розетка с лаврами (8–9) → с лучами (10); металл с бликом,
 * сверху звёздочки (их число растёт), с 6-го ранга — свечение. Ещё не полученный ранг — тот же рисунок,
 * приглушённый: видно, к чему тянуться.
 */

/** Металл ранга словом и его цвет — для подписи под значком. */
object RankMetal {
    val NAMES = listOf("бумага", "чернила", "бронза", "бронза", "серебро", "серебро", "золото", "золото", "изумруд", "сапфир", "аметист")

    /** Что значит ранг — одной строкой для списка рангов. */
    val MEANING = listOf(
        "Ведёте бюджет, учитесь видеть деньги вперёд",
        "Подушка на полмесяца трат, без новых долгов",
        "Закрыты все кредиты и кредитные карты",
        "Подушка на 3–6 месяцев трат",
        "Копилки на отдых, 10 % дохода — в накопления",
        "Крупные вещи — без кредита",
        "Машина — без кредита",
        "Ипотека закрыта",
        "Накопления дают половину расходов",
        "Накопления покрывают все расходы",
        "Накопления покрывают расходы и мечты",
    )

    fun name(rank: Int): String = NAMES[rank.coerceIn(0, Ranks.MAX)]
}

/** Значок ранга [rank]; [locked] — ещё не получен: приглушённый. TalkBack читает «Значок ранга 1: Хозяин бюджета». */
@Composable
fun RankBadge(rank: Int, modifier: Modifier = Modifier, size: Dp = 64.dp, locked: Boolean = false, describe: Boolean = true) {
    val r = rank.coerceIn(0, Ranks.MAX)
    val art = remember(r) { MedalArt(r) }
    val label = "Значок ранга $r: ${Ranks.name(r)}" + if (locked) ", ещё не получен" else ""
    Canvas(
        modifier
            .size(size)
            .then(if (describe) Modifier.semantics { contentDescription = label } else Modifier),
    ) {
        val k = this.size.minDimension / 120f
        val alpha = if (locked) 0.45f else 1f
        scale(k, pivot = Offset.Zero) { translate(10f, 10f) { art.draw(this, alpha) } }
    }
}

private fun c(hex: Long) = Color(0xFF000000 or hex)

/** Рисунок медали в поле 100 × 100 (центр — 50, 50; лучи и лавры выходят на 10 за край). */
private class MedalArt(val rank: Int) {
    private val metal = METALS[METAL_OF[rank]]
    private val light = metal[0]
    private val mid = metal[1]
    private val dark = metal[2]
    private val frame: Path? = when {
        rank <= 1 -> null
        rank <= 3 -> polygon(6, 42f, null)
        rank <= 5 -> polygon(8, 43f, 38f)
        rank <= 7 -> polygon(12, 44f, 37f)
        else -> polygon(16, 44f, 38f)
    }
    private val glyph = PathParser().parsePathString(GLYPHS[rank]).toPath()
    private val stars = listOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5)[rank]
    private val star = polygon(5, 5f, 2.2f, cx = 0f, cy = 0f)

    fun draw(scope: DrawScope, alpha: Float) = with(scope) {
        fun a(col: Color) = col.copy(alpha = col.alpha * alpha)
        val center = Offset(50f, 50f)
        if (rank >= 6) {
            drawCircle(
                Brush.radialGradient(0.4f to a(mid.copy(alpha = 0.55f)), 1f to mid.copy(alpha = 0f), center = center, radius = 62f),
                radius = 62f,
                center = center,
            )
        }
        if (rank >= 8) {
            for (side in listOf(-1, 1)) {
                for (k in 0 until 6) {
                    val deg = if (side < 0) 110f + k * 22f else 70f - k * 22f
                    val rad = deg * PI.toFloat() / 180f
                    val x = 50f + 52f * cos(rad)
                    val y = 50f + 52f * sin(rad)
                    rotate(deg + 90f, pivot = Offset(x, y)) {
                        drawOval(a(mid), topLeft = Offset(x - 3.2f, y - 7f), size = Size(6.4f, 14f))
                    }
                }
            }
        }
        if (rank == 10) {
            for (k in 0 until 16) {
                val rad = k * PI.toFloat() / 8f
                drawLine(
                    a(light.copy(alpha = 0.7f)),
                    Offset(50f + 50f * cos(rad), 50f + 50f * sin(rad)),
                    Offset(50f + 60f * cos(rad), 50f + 60f * sin(rad)),
                    strokeWidth = 2.5f,
                    cap = StrokeCap.Round,
                )
            }
        }
        val metalBrush = Brush.linearGradient(0f to a(light), 0.5f to a(mid), 1f to a(dark), start = Offset(8f, 8f), end = Offset(92f, 92f))
        if (frame == null) drawCircle(metalBrush, 38f, center) else drawPath(frame, metalBrush)
        drawCircle(
            Brush.linearGradient(0f to a(dark), 0.5f to a(mid), 1f to a(dark), start = Offset(23f, 77f), end = Offset(77f, 23f)),
            27f,
            center,
        )
        drawArc(
            a(Color.White.copy(alpha = 0.5f)),
            startAngle = 222f,
            sweepAngle = 68f,
            useCenter = false,
            topLeft = Offset(22f, 22f),
            size = Size(56f, 56f),
            style = Stroke(3f, cap = StrokeCap.Round),
        )
        translate(32f, 32f) {
            scale(1.5f, pivot = Offset.Zero) {
                drawPath(glyph, a(light), style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        for (k in 0 until stars) {
            val x = 50f + (k - (stars - 1) / 2f) * 11f
            translate(x, -3f) { drawPath(star, a(light)) }
        }
    }

    companion object {
        /** Металл ранга: 0 бумага, 1 чернила, 2 бронза, 3 серебро, 4 золото, 5 изумруд, 6 сапфир, 7 аметист. */
        val METAL_OF = listOf(0, 1, 2, 2, 3, 3, 4, 4, 5, 6, 7)

        /** Металл: светлый (блик и рисунок), средний, тёмный край. */
        val METALS = listOf(
            listOf(0xE9ECEF, 0xB8BEC6, 0x6F7781),
            listOf(0xB4C2FF, 0x5C74F0, 0x26338F),
            listOf(0xF6CDA6, 0xC67B3E, 0x6E3B14),
            listOf(0xF7FAFC, 0xB9C3CF, 0x5F6B79),
            listOf(0xFFF2B0, 0xE8B830, 0x8C5E00),
            listOf(0xBFF7DB, 0x2FBF85, 0x085C3C),
            listOf(0xC2CFFF, 0x4766F0, 0x152585),
            listOf(0xEFD2FF, 0xA35CE0, 0x4E1D80),
        ).map { row -> row.map { c(it.toLong()) } }

        /** Рисунок внутри (поле 24 × 24): ручка, кошелёк, замок, зонт, солнце, подарок, машина, дом, росток, компас, звезда. */
        val GLYPHS = listOf(
            "M4 20l4-1 11-11-3-3L5 16zM14 6l3 3",
            "M6 6h12a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V9a3 3 0 0 1 3-3zM16 12.5h2M3 9h15",
            "M7 11h10a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2zM8 11V8a4 4 0 0 1 7.5-2",
            "M3 12a9 9 0 0 1 18 0zM12 12v6a2 2 0 0 0 4 0",
            "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M5 19l2-2M17 7l2-2",
            "M6 9h12a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2zM12 9v11M3 9h18M12 9c-2-4-6-4-6-1s6 1 6 1 6 2 6-1-4-3-6 1",
            "M5 16h14v-3l-2-5H7l-2 5zM8 16a1.6 1.6 0 1 0 0 .01M16 16a1.6 1.6 0 1 0 0 .01",
            "M4 11l8-6 8 6v9H4zM10 20v-5h4v5",
            "M12 20v-8M12 12c0-4 3-6 7-6 0 4-3 6-7 6zM12 14c0-3-2-5-6-5 0 3 2 5 6 5z",
            "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM15.5 8.5l-2 5-5 2 2-5z",
            "M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z",
        )

        /** Многоугольник: [n] вершин радиуса [outer]; с [inner] — звезда (зубцы между вершинами). */
        fun polygon(n: Int, outer: Float, inner: Float?, cx: Float = 50f, cy: Float = 50f): Path = Path().apply {
            val count = if (inner != null) n * 2 else n
            for (j in 0 until count) {
                val r = if (inner == null || j % 2 == 0) outer else inner
                val a = (-90f + 360f * j / count) * PI.toFloat() / 180f
                val x = cx + r * cos(a)
                val y = cy + r * sin(a)
                if (j == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
    }
}
