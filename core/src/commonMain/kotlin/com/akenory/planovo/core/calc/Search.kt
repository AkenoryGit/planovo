package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.plusDays

// Поиск по ленте (этап 15а): по названию статьи (и её раздела), заметке, названию покупки и сумме.

/** Найденное: [past] — по сегодня, новые первыми; [upcoming] — впереди, ближние первыми. */
data class SearchResult(val query: String, val past: List<Operation>, val upcoming: List<Operation>) {
    val isEmpty: Boolean get() = past.isEmpty() && upcoming.isEmpty()
}

/**
 * Поиск по операциям. Текст ищется без учёта регистра и «ё» в названии статьи и её родителя, разделе, названии
 * покупки и заметке; «сверка» и «корректировка» находят сверки с банком. Если запрос — сумма («1500», «1 500,50»),
 * находятся и операции этой суммы (без копеек в запросе — с любыми копейками). Впереди ищется на [upcomingDays]
 * дней — иначе регулярные заполнят всё; не больше [limit] в каждой части.
 */
fun Forecast.search(query: String, upcomingDays: Int = 92, limit: Int = 200): SearchResult {
    val q = normalize(query.trim())
    if (q.isEmpty()) return SearchResult(query, emptyList(), emptyList())
    val amount = Money.parse(query)?.abs()?.takeIf { it > Money.ZERO }
    val wholeRubles = amount != null && !query.contains(',') && !query.contains('.')
    val names = HashMap<Long, String>()
    fun categoryText(id: Long): String = names.getOrPut(id) {
        val c = budget.category(id)
        val parent = c.parentId?.let { budget.category(it).name }.orEmpty()
        normalize("${c.name} $parent ${budget.section(c.sectionId).name}")
    }
    fun matches(op: Operation): Boolean {
        if (amount != null) {
            val a = op.amount.abs()
            val hit = if (wholeRubles) a.kopecks / 100 == amount.kopecks / 100 else a == amount
            if (hit) return true
        }
        val id = op.categoryId
        val text = if (id == null) ADJUSTMENT_WORDS else categoryText(id)
        return q in text || q in normalize(op.title) || q in normalize(op.note)
    }
    val end = today.plusDays(upcomingDays)
    val past = ArrayList<Operation>()
    val upcoming = ArrayList<Operation>()
    for (op in operations) {
        if (op.date > end) break
        if (!matches(op)) continue
        if (op.date <= today) past += op else upcoming += op
    }
    return SearchResult(
        query = query,
        past = past.asReversed().take(limit),
        upcoming = upcoming.take(limit),
    )
}

private const val ADJUSTMENT_WORDS = "сверка с банком корректировка счета"

private fun normalize(s: String): String = s.lowercase().replace('ё', 'е')
