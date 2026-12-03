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
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Ranks
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/*
 * Значок ранга (этап 15б, доски «Значок ранга» и «Ранги»): векторный рисунок в поле 120 × 120, одинаковый на Android
 * и iPhone, в светлой и тёмной теме. Форма растёт (жетон → щит → лавры → крылья → корона), металл богатеет,
 * звезда сверху — вторая ступень того же металла, номер — на ленте. Ещё не полученный ранг — серым силуэтом.
 */

/** Металл ранга словом и его цвет — для подписи под значком. */
object RankMetal {
    val NAMES = listOf("бумага", "чернила", "бронза", "бронза", "серебро", "серебро", "золото", "золото", "изумруд", "сапфир", "аметист")

    /** Что значит ранг — одной строкой для списка рангов. */
    val MEANING = listOf(
        "Ведёте бюджет, учитесь видеть деньги вперёд",
        "Подушка на месяц трат, без новых долгов",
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

/** Значок ранга [rank]; [locked] — ещё не получен: серый силуэт. TalkBack читает «Значок ранга 1: Хозяин бюджета». */
@Composable
fun RankBadge(rank: Int, modifier: Modifier = Modifier, size: Dp = 64.dp, locked: Boolean = false, describe: Boolean = true) {
    val r = rank.coerceIn(0, Ranks.MAX)
    val art = remember(r) { BadgeArt(r) }
    val measurer = rememberTextMeasurer()
    val label = "Значок ранга $r: ${Ranks.name(r)}" + if (locked) ", ещё не получен" else ""
    Canvas(
        modifier
            .size(size)
            .then(if (describe) Modifier.semantics { contentDescription = label } else Modifier),
    ) {
        val k = this.size.minDimension / 120f
        val tint: (Color) -> Color = if (locked) ::silhouette else { c -> c }
        scale(k, pivot = Offset.Zero) { art.draw(this, tint) }
        if (art.ribbon != null) {
            val text = measurer.measure(
                r.toString(),
                TextStyle(color = tint(Color.White), fontWeight = FontWeight.Bold, fontSize = (11f * k).toSp()),
            )
            drawText(text, topLeft = Offset(60f * k - text.size.width / 2f, 106f * k - text.size.height / 2f))
        }
    }
}

/** Серый силуэт: яркость цвета, полупрозрачно — виден и на светлой, и на тёмной бумаге. */
private fun silhouette(c: Color): Color {
    val l = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
    val g = 0.45f + l * 0.4f
    return Color(g, g, g, c.alpha * 0.55f)
}

private fun c(hex: Long) = Color(0xFF000000 or hex)
private fun c(hex: Int) = c(hex.toLong())

private fun path(d: String): Path = PathParser().parsePathString(d).toPath()

private fun f(x: Double): String = ((x * 10).let { kotlin.math.round(it) } / 10).toString()

/** Всё, что нужно для рисунка ранга: пути и цвета (считаются один раз). */
private class BadgeArt(val rank: Int) {
    private val metal = METALS[rank]
    private val kind = when (rank) {
        0 -> "circle"
        8 -> "hex"
        9 -> "gem"
        else -> "shield"
    }
    private val shape = path(SHAPES.getValue(kind).first)
    private val inner = path(SHAPES.getValue(kind).second)
    private val facets = if (kind == "gem") path("M22 50 H98 M41 26 L50 50 L60 104 M79 26 L70 50 L60 104 M50 50 L60 26 L70 50") else null
    private val sheen = path(if (kind == "gem") "M46 31 C54 29 62 29 70 30" else "M40 40 C47 34 55 31 64 31")
    private val icon = path(ICONS[rank])
    private val iconScale = if (kind == "gem") 1.4f else 1.5f
    private val iconAt = if (kind == "gem") Offset(43f, 46f) else Offset(42f, 44f)
    private val star = if (rank == 3 || rank == 5 || rank == 7) path(starPath(60.0, 15.0, 10.0, 4.4)) else null
    private val crown = if (rank == 10) path("M38 30 L42 10 L52 21 L60 5 L68 21 L78 10 L82 30 Z") else null
    private val rays = if (rank == 10) path(raysPath()) else null
    private val wings = if (rank >= 8) listOf(
        path("M36 50 C22 52 10 46 3 34 C11 37 19 38 27 37 C18 33 11 27 7 18 C16 24 25 28 33 30 C27 25 23 19 21 10 C30 18 37 26 41 34 Z"),
        path("M84 50 C98 52 110 46 117 34 C109 37 101 38 93 37 C102 33 109 27 113 18 C104 24 95 28 87 30 C93 25 97 19 99 10 C90 18 83 26 79 34 Z"),
    ) else emptyList()
    private val laurel = if (rank in 4..7) laurelPaths().let { (s, l) -> path(s) to path(l) } else null
    val ribbon = if (rank >= 1) path("M32 97 H88 L83 106 L88 115 H32 L37 106 Z") else null

    private val wing = when (rank) {
        8 -> listOf(0xEFFFF8, 0x86D9BC, 0x2FA37F)
        9 -> listOf(0xF3F5FF, 0xA3B3F3, 0x4A62D8)
        else -> listOf(0xFFF7D6, 0xE8BB45, 0x946208)
    }.map(::c)
    private val glow = c(
        when (rank) {
            8 -> 0x7FE0BE
            9 -> 0xA3B4FF
            else -> 0xEBC9FF
        },
    )
    private val laurelColor = c(if (rank <= 5) 0x7F8A99 else 0xB8860B)

    fun draw(scope: DrawScope, t: (Color) -> Color) = with(scope) {
        val gold = Brush.linearGradient(
            0f to t(c(0xFFF6C8)), 0.55f to t(c(0xE8B43C)), 1f to t(c(0x946208)),
            start = Offset(60f, 5f), end = Offset(60f, 30f),
        )
        val goldStroke = t(c(0x7D5A06))
        if (rank >= 8) {
            drawCircle(
                Brush.radialGradient(0.35f to t(glow).copy(alpha = t(glow).alpha * 0.85f), 1f to t(glow).copy(alpha = 0f), center = Offset(60f, 60f), radius = 60f),
                radius = 60f,
                center = Offset(60f, 60f),
            )
        }
        rays?.let { drawPath(it, t(c(0xF2CF6E)).let { col -> col.copy(alpha = col.alpha * 0.6f) }) }
        wings.forEach { w ->
            drawPath(w, Brush.verticalGradient(listOf(t(wing[0]), t(wing[1])), startY = 10f, endY = 52f))
            drawPath(w, t(wing[2]), style = Stroke(1f, join = StrokeJoin.Round))
        }
        laurel?.let { (stems, leaves) ->
            drawPath(stems, t(laurelColor), style = Stroke(2f, cap = StrokeCap.Round))
            drawPath(leaves, t(laurelColor))
        }
        val b = shape.getBounds()
        val metalBrush = Brush.linearGradient(
            0f to t(metal[0]), 0.5f to t(metal[1]), 1f to t(metal[2]),
            start = Offset(b.left + b.width * 0.15f, b.top),
            end = Offset(b.left + b.width * 0.6f, b.bottom),
        )
        drawPath(shape, metalBrush)
        drawPath(shape, t(metal[2]), style = Stroke(2.2f, join = StrokeJoin.Round))
        drawPath(inner, t(Color.White.copy(alpha = 0.6f)), style = Stroke(1.6f, join = StrokeJoin.Round))
        facets?.let { drawPath(it, t(Color.White.copy(alpha = 0.35f)), style = Stroke(1.2f)) }
        drawPath(sheen, t(Color.White.copy(alpha = 0.6f)), style = Stroke(3f, cap = StrokeCap.Round))
        translate(iconAt.x, iconAt.y) {
            scale(iconScale, pivot = Offset.Zero) {
                drawPath(icon, t(metal[3]), style = Stroke(2.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        star?.let {
            drawPath(it, gold)
            drawPath(it, goldStroke, style = Stroke(1f, join = StrokeJoin.Round))
        }
        crown?.let {
            drawPath(it, gold)
            drawPath(it, goldStroke, style = Stroke(1.2f, join = StrokeJoin.Round))
            drawCircle(t(c(0xE04F6A)), 2.6f, Offset(42f, 10f))
            drawCircle(t(c(0x4FA3E0)), 3f, Offset(60f, 5f))
            drawCircle(t(c(0xE04F6A)), 2.6f, Offset(78f, 10f))
        }
        ribbon?.let {
            drawPath(it, t(metal[4]))
            drawPath(it, t(Color.White.copy(alpha = 0.4f)), style = Stroke(1f))
        }
    }

    companion object {
        /** Металл: светлый, средний, тёмный край, цвет рисунка внутри, лента. */
        val METALS = listOf(
            listOf(0xFFFFFF, 0xDDE3EC, 0x8E9AAE, 0x4A5468, 0x64748B),
            listOf(0xB9CBF2, 0x4766B4, 0x1D3C8F, 0xFFFFFF, 0x1D3C8F),
            listOf(0xF7D2A8, 0xC47A3C, 0x7A3E14, 0xFFFFFF, 0x7A3E14),
            listOf(0xF2C08C, 0xA85F27, 0x5B2B0B, 0xFFFFFF, 0x5B2B0B),
            listOf(0xFFFFFF, 0xC3CCD8, 0x6B7787, 0x2F3947, 0x4F5B6A),
            listOf(0xFFFFFF, 0xD9E0E9, 0x5F6B7B, 0x2F3947, 0x3F4A59),
            listOf(0xFFF6C8, 0xE8B43C, 0x946208, 0x4A3300, 0x7D5A06),
            listOf(0xFFF0A0, 0xDA9A1A, 0x7A4E03, 0x3F2B00, 0x6B4A02),
            listOf(0xCFF8E8, 0x2FA37F, 0x0E5641, 0xFFFFFF, 0x0E5641),
            listOf(0xDDE5FF, 0x4A62D8, 0x18237A, 0xFFFFFF, 0x18237A),
            listOf(0xF4DEFF, 0x9A57C8, 0x45176B, 0xFFFFFF, 0x45176B),
        ).map { row -> row.map(::c) }

        /** Рисунок внутри (поле 24 × 24): ручка, кошелёк, замок, зонт, солнце, подарок, машина, дом, росток, компас, звезда. */
        val ICONS = listOf(
            "M4 20l4-1 11-11-3-3L5 16l-1 4zM14 6l3 3",
            "M4 7h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4zM4 7l11-3v3M16 13h2",
            "M6 11h12v9H6zM9 11V8a3 3 0 0 1 6-1M12 15v2",
            "M3 12a9 9 0 0 1 18 0zM12 12v6a2 2 0 0 0 4 0",
            "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.5 1.5M17.5 17.5L19 19M5 19l1.5-1.5M17.5 6.5L19 5",
            "M4 10h16v4H4zM6 14h12v6H6zM12 10v10M12 10c-2-4-6-4-6-1s4 1 6 1M12 10c2-4 6-4 6-1s-4 1-6 1",
            "M4 15l2-6h12l2 6v3H4zM7 18v2M17 18v2M7 13h.01M17 13h.01",
            "M3 11l9-7 9 7M6 9v11h12V9M10 20v-6h4v6",
            "M12 21v-8M12 13c0-4-3-6-7-6 0 4 3 6 7 6zM12 11c0-4 3-7 7-7 0 4-3 7-7 7z",
            "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM15.5 8.5l-2 5-5 2 2-5z",
            "M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z",
        )

        val SHAPES = mapOf(
            "circle" to ("M26 62 A34 34 0 1 1 94 62 A34 34 0 1 1 26 62 Z" to "M32 62 A28 28 0 1 1 88 62 A28 28 0 1 1 32 62 Z"),
            "shield" to ("M60 22 L92 33 V60 C92 81 78 95 60 103 C42 95 28 81 28 60 V33 Z" to "M60 29 L86 38 V60 C86 77 75 89 60 96 C45 89 34 77 34 60 V38 Z"),
            "hex" to ("M60 22 L95 42 V82 L60 102 L25 82 V42 Z" to "M60 29 L89 46 V78 L60 95 L31 78 V46 Z"),
            "gem" to ("M41 26 H79 L98 50 L60 104 L22 50 Z" to "M44 32 H76 L91 51 L60 96 L29 51 Z"),
        )

        fun starPath(cx: Double, cy: Double, big: Double, small: Double): String = buildString {
            for (k in 0 until 10) {
                val a = -PI / 2 + k * PI / 5
                val rr = if (k % 2 == 0) big else small
                append(if (k == 0) "M" else "L").append(f(cx + rr * cos(a))).append(' ').append(f(cy + rr * sin(a))).append(' ')
            }
            append('Z')
        }

        fun raysPath(): String = buildString {
            for (k in 0 until 16) {
                val a = k * PI / 8
                val big = if (k % 2 == 1) 50.0 else 60.0
                val w = 0.07
                append("M").append(f(60 + 18 * cos(a - w))).append(' ').append(f(60 + 18 * sin(a - w)))
                append(" L").append(f(60 + big * cos(a))).append(' ').append(f(60 + big * sin(a)))
                append(" L").append(f(60 + 18 * cos(a + w))).append(' ').append(f(60 + 18 * sin(a + w))).append(" Z ")
            }
        }

        /** Лавры: два стебля дугой и по семь листьев. */
        fun laurelPaths(): Pair<String, String> {
            fun bez(t: Double, p0: Double, p1: Double, p2: Double) = (1 - t) * (1 - t) * p0 + 2 * (1 - t) * t * p1 + t * t * p2
            fun dbez(t: Double, p0: Double, p1: Double, p2: Double) = 2 * (1 - t) * (p1 - p0) + 2 * t * (p2 - p1)
            val stems = StringBuilder()
            val leaves = StringBuilder()
            for (side in listOf(1, -1)) {
                fun x(v: Double) = if (side == 1) v else 120 - v
                val p0 = 44.0 to 108.0
                val p1 = 16.0 to 94.0
                val p2 = 22.0 to 50.0
                stems.append("M${f(x(p0.first))} ${f(p0.second)} Q${f(x(p1.first))} ${f(p1.second)} ${f(x(p2.first))} ${f(p2.second)} ")
                listOf(0.1, 0.26, 0.42, 0.58, 0.74, 0.9, 1.0).forEachIndexed { i, t ->
                    val cx = bez(t, p0.first, p1.first, p2.first)
                    val cy = bez(t, p0.second, p1.second, p2.second)
                    var tx = dbez(t, p0.first, p1.first, p2.first)
                    var ty = dbez(t, p0.second, p1.second, p2.second)
                    val len = hypot(tx, ty)
                    tx /= len
                    ty /= len
                    val tilt = if (i % 2 == 0) -0.65 else 0.65
                    val ux = tx * cos(tilt) - ty * sin(tilt)
                    val uy = tx * sin(tilt) + ty * cos(tilt)
                    val off = if (i % 2 == 0) -4.0 else 4.0
                    val nx = -ty
                    val ny = tx
                    val c0 = cx + nx * off * 0.6 + ux * 4
                    val c1 = cy + ny * off * 0.6 + uy * 4
                    val l = 6.5
                    val w = 2.8
                    val vx = -uy
                    val vy = ux
                    val ax = c0 - ux * l
                    val ay = c1 - uy * l
                    val bx = c0 + ux * l
                    val by = c1 + uy * l
                    leaves.append("M${f(x(ax))} ${f(ay)} Q${f(x(c0 + vx * 2 * w))} ${f(c1 + vy * 2 * w)} ${f(x(bx))} ${f(by)} ")
                    leaves.append("Q${f(x(c0 - vx * 2 * w))} ${f(c1 - vy * 2 * w)} ${f(x(ax))} ${f(ay)} Z ")
                }
            }
            return stems.toString() to leaves.toString()
        }
    }
}
