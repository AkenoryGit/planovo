package com.akenory.planovo.core.text

import com.akenory.planovo.core.Money

/**
 * Ввод суммы своей цифровой клавиатурой (ТЗ 6): пробелы между тысячами сразу при вводе,
 * сложение через «+» («350+120»), копейки по желанию — через запятую, не больше двух знаков.
 * Текст ввода хранится без пробелов: «1234+56,5».
 */
object AmountInput {
    const val BACKSPACE = '<'
    private const val MAX_LENGTH = 40

    /** Сумма всех слагаемых; null — нечего считать или не сумма. Пустое последнее слагаемое («350+») не мешает. */
    fun parse(text: String): Money? {
        val terms = text.split('+').filter { it.isNotEmpty() }
        if (terms.isEmpty()) return null
        var total = Money.ZERO
        for (t in terms) total += Money.parse(t) ?: return null
        return total
    }

    /** Есть ли сложение — тогда под вводом показываем итог. */
    fun hasSum(text: String): Boolean = text.trimEnd('+').contains('+')

    /** Нажатие клавиши: цифра, «,», «+» или [BACKSPACE]. Неподходящее нажатие ничего не меняет. */
    fun press(text: String, key: Char): String {
        if (key == BACKSPACE) return text.dropLast(1)
        if (text.length >= MAX_LENGTH) return text
        val term = text.substringAfterLast('+')
        return when (key) {
            in '0'..'9' -> when {
                // Не больше двух знаков после запятой.
                term.contains(',') && term.substringAfter(',').length >= 2 -> text
                // Без ведущих нулей: «0» → «5».
                term == "0" -> text.dropLast(1) + key
                // Не больше 11 цифр рублей — с запасом.
                !term.contains(',') && term.length >= 11 -> text
                else -> text + key
            }
            ',' -> when {
                term.contains(',') -> text
                term.isEmpty() -> "${text}0,"
                else -> "$text,"
            }
            '+' -> when {
                term.isEmpty() -> text // не начинать с «+» и не два «+» подряд
                term.endsWith(',') -> text.dropLast(1) + '+'
                else -> "$text+"
            }
            else -> text
        }
    }

    /** Для показа: «1234+56,5» → «1 234 + 56,5». */
    fun display(text: String): String =
        text.split('+').joinToString(" + ") { term ->
            val whole = term.substringBefore(',')
            val rest = if (term.contains(',')) "," + term.substringAfter(',') else ""
            group(whole) + rest
        }

    /** Начальный текст для правки суммы: 1 234,50 ₽ → «1234,5»; целые рубли — без запятой. */
    fun of(m: Money): String {
        val k = if (m.kopecks < 0) -m.kopecks else m.kopecks
        val rub = (k / 100).toString()
        val kop = k % 100
        return when {
            kop == 0L -> rub
            kop % 10 == 0L -> "$rub,${kop / 10}"
            else -> "$rub,${kop.toString().padStart(2, '0')}"
        }
    }

    private fun group(digits: String): String {
        if (digits.length <= 3) return digits
        val sb = StringBuilder()
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(Money.NBSP)
            sb.append(c)
        }
        return sb.toString()
    }
}
