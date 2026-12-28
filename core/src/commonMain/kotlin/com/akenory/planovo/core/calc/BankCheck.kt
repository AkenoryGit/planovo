package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate

// Сверка с банком по картам (этап 25). Своего места в данных у карт нет: они записаны первой строкой заметки сверки —
// так их видят оба телефона и прошлые версии приложения, а в следующий раз не вспоминать, какие карты считали.

/** Карта в сверке: [amount] — сколько на ней; у кредитки [limit] — лимит, а [amount] — сколько из него доступно. */
data class CardSum(val name: String, val amount: Money, val limit: Money? = null) {
    /** Сколько карта даёт остатку: у кредитки — минус долг, его считает приложение. */
    val net: Money get() = if (limit == null) amount else amount - limit
}

/** Сверка, как её вводили: настоящий день, сколько было на картах, сами карты и заметка человека. */
data class CheckNote(val date: LocalDate, val total: Money, val cards: List<CardSum> = emptyList(), val comment: String = "") {
    /** «28.12.2026 на картах 50 000 ₽: Карта Паши — 12 300 ₽; Кредитка — 82 000 ₽ из 100 000 ₽», ниже — заметка. */
    fun text(): String {
        val list = cards.joinToString("; ") { c -> clean(c.name) + DASH + exact(c.amount) + (c.limit?.let { OF + exact(it) } ?: "") }
        val first = Words.date(date) + ON_CARDS + exact(total) + if (list.isEmpty()) "" else ": $list"
        return if (comment.isBlank()) first else first + "\n" + comment.trim()
    }

    companion object {
        private const val DASH = " — "
        private const val OF = " из "
        private const val ON_CARDS = " на картах "
        private val FIRST = Regex("^(\\d{2})\\.(\\d{2})\\.(\\d{4})$ON_CARDS([^:;]+?)(?:: (.+))?$")

        /** Заметка сверки → что вводили; null — заметка обычная (сверка прошлых версий). */
        fun parse(note: String): CheckNote? {
            val m = FIRST.find(note.substringBefore('\n').trim()) ?: return null
            val (day, month, year, sum, list) = m.destructured
            val date = runCatching { LocalDate(year.toInt(), month.toInt(), day.toInt()) }.getOrNull() ?: return null
            val total = Money.parse(sum) ?: return null
            val cards = list.split("; ").mapNotNull { part ->
                val at = part.lastIndexOf(DASH)
                if (at <= 0) return@mapNotNull null
                val value = part.substring(at + DASH.length)
                val amount = Money.parse(value.substringBefore(OF)) ?: return@mapNotNull null
                CardSum(part.substring(0, at), amount, if (OF in value) Money.parse(value.substringAfter(OF)) else null)
            }
            return CheckNote(date, total, cards, note.substringAfter('\n', "").trim())
        }

        private fun clean(name: String): String = name.replace(Regex("[;:\\s]+"), " ").trim().ifEmpty { "Карта" }

        private fun exact(m: Money): String = m.format(withKopecks = m.kopecks % 100 != 0L)
    }
}

/** Последняя сверка с банком: настоящий её день (хранится она на вечер перед ним) или сумма на старте. */
fun Forecast.lastCheck(): LastCheck {
    val adjustment = budget.adjustments.filter { it.date <= today }.maxByOrNull { it.date }
        ?: return LastCheck(startDate, false, startDate.daysUntil(today))
    val date = CheckNote.parse(adjustment.note)?.date?.takeIf { it in adjustment.date..today } ?: adjustment.date
    return LastCheck(date, true, date.daysUntil(today))
}

/** Карты прошлой сверки — их подставляем в новую. */
fun Forecast.lastCards(): List<CardSum> =
    budget.adjustments.filter { it.date <= today }.sortedByDescending { it.date }
        .firstNotNullOfOrNull { a -> CheckNote.parse(a.note)?.cards?.takeIf { it.isNotEmpty() } }.orEmpty()

/** Сколько на картах сейчас: остаток на конец дня без того, что сегодня пока только в плане. null — сегодня раньше старта. */
fun Forecast.onCards(): Money? {
    val evening = balanceOn(today) ?: return null
    // День старта и день со сверкой: сумма введена руками, план дня в неё не входит.
    if (today == startDate || budget.adjustments.any { it.date == today }) return evening
    return evening - operationsOn(today).filter { it.status == OpStatus.PLAN }.sumOfMoney { it.effect }
}
