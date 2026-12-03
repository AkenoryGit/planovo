package com.akenory.planovo.core.text

import com.akenory.planovo.core.Money

/**
 * Суммы словами — для программы чтения экрана (ТЗ 6: «минус двести две тысячи пятьсот девяносто
 * девять рублей», а не «минус, два, ноль, два…»). Без java.*, чтобы работало и на iOS.
 */
object Spoken {
    private val ONES_M = listOf("", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять")
    private val ONES_F = listOf("", "одна", "две", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять")
    private val TEENS = listOf(
        "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать",
        "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать",
    )
    private val TENS = listOf("", "", "двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят", "семьдесят", "восемьдесят", "девяносто")
    private val HUNDREDS = listOf("", "сто", "двести", "триста", "четыреста", "пятьсот", "шестьсот", "семьсот", "восемьсот", "девятьсот")

    /** «1 рубль», «2 рубля», «5 рублей» — по последним цифрам. */
    fun plural(n: Long, one: String, few: String, many: String): String {
        val n100 = n % 100
        val n10 = n % 10
        return when {
            n100 in 11..14 -> many
            n10 == 1L -> one
            n10 in 2..4 -> few
            else -> many
        }
    }

    /** Число до 999 словами; [feminine] — «одна», «две» (тысячи, копейки). */
    private fun triple(n: Int, feminine: Boolean): List<String> {
        val words = ArrayList<String>()
        words += HUNDREDS[n / 100]
        val rest = n % 100
        if (rest in 10..19) {
            words += TEENS[rest - 10]
        } else {
            words += TENS[rest / 10]
            words += (if (feminine) ONES_F else ONES_M)[rest % 10]
        }
        return words.filter { it.isNotEmpty() }
    }

    /** Целое число словами: 232594 → «двести тридцать две тысячи пятьсот девяносто четыре». */
    fun number(n: Long, feminine: Boolean = false): String {
        require(n >= 0) { "Только неотрицательные" }
        if (n == 0L) return "ноль"
        val groups = listOf(
            Triple(1_000_000_000L, false, listOf("миллиард", "миллиарда", "миллиардов")),
            Triple(1_000_000L, false, listOf("миллион", "миллиона", "миллионов")),
            Triple(1_000L, true, listOf("тысяча", "тысячи", "тысяч")),
        )
        var rest = n
        val words = ArrayList<String>()
        for ((size, fem, forms) in groups) {
            val count = rest / size
            if (count > 0) {
                words += number(count, fem).split(' ')
                words += plural(count, forms[0], forms[1], forms[2])
                rest %= size
            }
        }
        if (rest > 0) words += triple(rest.toInt(), feminine)
        return words.joinToString(" ")
    }

    /**
     * Сумма словами: «минус двести тридцать две тысячи пятьсот девяносто четыре рубля».
     * [withKopecks] — с копейками («… рублей пятьдесят копеек»), иначе округляется до рубля, как на экране.
     * [showPlus] — «плюс» перед доходом.
     */
    fun money(m: Money, withKopecks: Boolean = false, showPlus: Boolean = false): String {
        val abs = if (m.kopecks < 0) -m.kopecks else m.kopecks
        val rubles = if (withKopecks) abs / 100 else (abs + 50) / 100
        val kopecks = if (withKopecks) abs % 100 else 0L
        val sign = when {
            m.kopecks < 0 && (rubles > 0 || kopecks > 0) -> "минус "
            m.kopecks > 0 && showPlus -> "плюс "
            else -> ""
        }
        val rub = "${number(rubles)} ${plural(rubles, "рубль", "рубля", "рублей")}"
        val kop = if (kopecks > 0) " ${number(kopecks, feminine = true)} ${plural(kopecks, "копейка", "копейки", "копеек")}" else ""
        return sign + rub + kop
    }
}
