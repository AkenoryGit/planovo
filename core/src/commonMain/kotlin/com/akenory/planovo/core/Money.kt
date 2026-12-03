package com.akenory.planovo.core

import kotlin.jvm.JvmInline
import kotlin.math.abs

/**
 * Деньги храним целым числом в копейках — без ошибок округления.
 * Плюс — доход/остаток в плюсе, минус — расход/долг.
 */
@JvmInline
value class Money(val kopecks: Long) : Comparable<Money> {
    operator fun plus(other: Money) = Money(kopecks + other.kopecks)
    operator fun minus(other: Money) = Money(kopecks - other.kopecks)
    operator fun unaryMinus() = Money(-kopecks)
    operator fun times(n: Int) = Money(kopecks * n)
    override fun compareTo(other: Money) = kopecks.compareTo(other.kopecks)

    /** Деление на [n] частей с округлением до копейки (половина — от нуля). */
    fun dividedBy(n: Int): Money {
        require(n > 0) { "Делить можно только на положительное число" }
        val q = kopecks / n
        val r = kopecks % n
        return Money(if (2 * abs(r) >= n) q + (if (kopecks < 0) -1 else 1) else q)
    }

    /** Округление до целого рубля (половина — от нуля). */
    fun roundToRuble(): Money = Money((kopecks + (if (kopecks < 0) -50 else 50)) / 100 * 100)
    val isNegative: Boolean get() = kopecks < 0

    fun abs(): Money = if (kopecks < 0) Money(-kopecks) else this

    /** Тысячи рублей с округлением: «−264» (для сетки месяца). */
    fun thousands(): String {
        val t = (abs(kopecks) + 50_000) / 100_000
        return (if (kopecks < 0 && t > 0) MINUS else "") + groupThousands(t)
    }

    /**
     * Коротко, но всегда с единицей — для клеток вида «Месяц» (замечание Дмитрия 16.10: «23» рядом с «785»
     * путали): до тысячи — рубли «785 ₽», до миллиона — тысячи «−23 тыс», дальше — миллионы «1,3 млн»
     * (до 10 млн — с одним знаком). Округление — половина от нуля; ноль — без минуса.
     */
    fun formatShort(): String {
        val rub = (abs(kopecks) + 50) / 100
        val minus = if (kopecks < 0 && rub > 0) MINUS else ""
        if (rub < 1_000) return "$minus$rub$NBSP₽"
        val thousands = (rub + 500) / 1_000
        if (thousands < 1_000) return "$minus$thousands${NBSP}тыс"
        val tenths = (rub + 50_000) / 100_000
        val millions = if (tenths < 100 && tenths % 10 != 0L) "${tenths / 10},${tenths % 10}" else groupThousands((rub + 500_000) / 1_000_000)
        return "$minus$millions${NBSP}млн"
    }

    /**
     * Коротко для целей («осталось 1,43 млн»): от миллиона — миллионы с двумя знаками без лишних нулей
     * («1,43 млн», «1,4 млн», «2 млн»), от тысячи — тысячи («340 тыс»), меньше — рубли («850 ₽»).
     */
    fun formatBrief(): String {
        val rub = (abs(kopecks) + 50) / 100
        val minus = if (kopecks < 0 && rub > 0) MINUS else ""
        if (rub < 1_000) return "$minus$rub$NBSP₽"
        val thousands = (rub + 500) / 1_000
        if (thousands < 1_000) return "$minus$thousands${NBSP}тыс"
        val hundredths = (rub + 5_000) / 10_000
        val whole = hundredths / 100
        val fraction = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
        return "$minus${groupThousands(whole)}${if (fraction.isEmpty()) "" else ",$fraction"}${NBSP}млн"
    }

    /** Коротко, для графика и виджета (ТЗ 7): «−264 тыс ₽»; до тысячи — рубли: «−850 ₽». */
    fun formatCompact(): String =
        if (abs(kopecks) < 99_950) format() else "${thousands()}${NBSP}тыс$NBSP₽"

    /**
     * «−232 594 ₽»: настоящий знак минус, неразрывные пробелы между тысячами.
     * [withKopecks] — показывать копейки («1 234,50 ₽»); иначе округление до рубля.
     * [showPlus] — ставить «+» перед положительной суммой (для доходов в списках).
     */
    fun format(withKopecks: Boolean = false, showPlus: Boolean = false): String {
        val negative = kopecks < 0
        val absK = abs(kopecks)
        val body = if (withKopecks) {
            val rub = absK / 100
            val kop = (absK % 100).toString().padStart(2, '0')
            "${groupThousands(rub)},$kop"
        } else {
            groupThousands((absK + 50) / 100)
        }
        val sign = when {
            negative && body.any { it in '1'..'9' } -> MINUS
            showPlus && kopecks > 0 -> "+"
            else -> ""
        }
        return "$sign$body$NBSP₽"
    }

    override fun toString() = format(withKopecks = true)

    companion object {
        const val MINUS = "−"
        const val NBSP = " "
        val ZERO = Money(0)

        fun rub(rubles: Long) = Money(rubles * 100)

        /**
         * Сумма из поля ввода: «1 234,56», «1234.5», «−168 989,58 ₽», «+500».
         * Пробелы (и неразрывные), знак рубля, «руб» и «р» не мешают; копеек — не больше двух знаков.
         * null — это не сумма.
         */
        fun parse(text: String): Money? {
            var s = text.trim().lowercase()
            for (suffix in listOf("руб.", "руб", "р.", "р", "₽")) {
                if (s.endsWith(suffix)) {
                    s = s.dropLast(suffix.length)
                    break
                }
            }
            s = s.filterNot { it.isWhitespace() || it == ' ' || it == ' ' || it == ' ' }
            if (s.isEmpty()) return null
            var negative = false
            when (s[0]) {
                '-', '−', '–' -> { negative = true; s = s.substring(1) }
                '+' -> s = s.substring(1)
            }
            s = s.replace(',', '.')
            val parts = s.split('.')
            if (parts.size > 2) return null
            val whole = parts[0]
            val fraction = parts.getOrElse(1) { "" }
            if (whole.isEmpty() && fraction.isEmpty()) return null
            if (!whole.all { it in '0'..'9' } || !fraction.all { it in '0'..'9' }) return null
            if (fraction.length > 2 || whole.length > 13) return null
            val kopecks = (whole.ifEmpty { "0" }.toLong()) * 100 + fraction.padEnd(2, '0').toLong()
            return Money(if (negative) -kopecks else kopecks)
        }

        private fun groupThousands(value: Long): String {
            val digits = value.toString()
            val sb = StringBuilder()
            digits.forEachIndexed { i, c ->
                if (i > 0 && (digits.length - i) % 3 == 0) sb.append(NBSP)
                sb.append(c)
            }
            return sb.toString()
        }
    }
}

/** Сумма денег в коллекции. */
fun Iterable<Money>.sum(): Money = Money(sumOf { it.kopecks })

inline fun <T> Iterable<T>.sumOfMoney(selector: (T) -> Money): Money {
    var total = 0L
    for (item in this) total += selector(item).kopecks
    return Money(total)
}
