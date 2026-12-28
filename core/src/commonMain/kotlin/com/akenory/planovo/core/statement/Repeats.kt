package com.akenory.planovo.core.statement

import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.plusDays
import kotlinx.datetime.LocalDate
import kotlin.math.abs

// Одна и та же операция в двух выписках: уведомления банка и его выписка за эти же дни, две выписки одного счёта с
// общими днями, тот же файл под другим именем. Внести её нужно один раз. А вот одинаковые траты с двух карт — билеты
// мужа и жены — это две траты, поэтому сначала решаем про счёт целиком и только потом про строки.

private class Numbered(val id: Int, val line: StatementLine) {
    val day: LocalDate get() = line.date
    fun daysTo(other: Numbered) = abs(day.epochDay - other.day.epochDay)
}

/** На сколько дней банк проводит операцию позже, чем пришло уведомление. */
private const val POSTING_DAYS = 3

/**
 * Номер повторной строки → номер той, по которой операцию и считаем. Из уведомления и выписки остаётся строка выписки:
 * описание в ней точнее, по нему запоминаем статью. Номера — места строк во всех [statements] подряд.
 */
fun repeatedLines(statements: List<Statement>): Map<Int, Int> {
    var next = 0
    val sheets = statements.map { st -> st.name to st.lines.map { Numbered(next++, it) } }
    val files = sheets.filter { (name) -> name != BankNotice.NAME }.map { it.second }
    val notices = sheets.filter { (name) -> name == BankNotice.NAME }.flatMap { it.second }
    val repeats = HashMap<Int, Int>()
    fun free(rows: List<Numbered>) = rows.filter { it.id !in repeats }
    for ((i, later) in files.withIndex()) for (earlier in files.take(i)) repeats += sameAccount(free(earlier), free(later))
    for (file in files) repeats += noticed(free(notices), free(file))
    return repeats
}

private fun List<Numbered>.days(): ClosedRange<LocalDate> = minOf { it.day }..maxOf { it.day }

/**
 * Две выписки одного счёта: в общие дни больше половины строк — одни и те же. Одна кончается в тот день, с которого
 * начинается другая (первую скачали утром), — всё, что в этот день есть в той, где строк меньше, есть и во второй.
 */
private fun sameAccount(earlier: List<Numbered>, later: List<Numbered>): Map<Int, Int> {
    if (earlier.isEmpty() || later.isEmpty()) return emptyMap()
    val (first, second) = earlier.days() to later.days()
    val before = earlier.filter { it.day in second }
    val after = later.filter { it.day in first }
    val free = before.toMutableList()
    val found = HashMap<Int, Int>()
    for (row in after) {
        val same = free.firstOrNull { it.day == row.day && it.line.amount == row.line.amount && sameText(it.line.text, row.line.text) } ?: continue
        free.remove(same)
        found[row.id] = same.id
    }
    val meet = first.start < second.start && first.endInclusive == second.start && first.endInclusive < second.endInclusive ||
        second.start < first.start && second.endInclusive == first.start && second.endInclusive < first.endInclusive
    val same = if (meet) found.size == minOf(before.size, after.size) else found.size * 2 > maxOf(before.size, after.size)
    return if (same) found else emptyMap()
}

/**
 * Уведомление и строка выписки: та же сумма до копейки в тот же день или на следующий; позже — если и описание похоже.
 * Уведомления приходят с карт этого телефона, а выписка может быть и второй карты семьи: тогда совпадёт лишь малая часть.
 */
private fun noticed(notices: List<Numbered>, file: List<Numbered>): Map<Int, Int> {
    if (notices.isEmpty() || file.isEmpty()) return emptyMap()
    val found = HashMap<Int, Int>()
    val taken = HashSet<Int>()
    notices.flatMap { n -> file.filter { it.line.amount == n.line.amount && it.daysTo(n) <= POSTING_DAYS }.map { Triple(n, it, sameText(n.line.text, it.line.text)) } }
        .filter { (notice, line, same) -> same || notice.daysTo(line) <= 1 }
        .sortedWith(compareBy({ !it.third }, { it.first.daysTo(it.second) }, { it.first.id }, { it.second.id }))
        .forEach { (notice, line) -> if (notice.id !in found && taken.add(line.id)) found[notice.id] = line.id }
    val told = file.days().let { days -> notices.count { it.day.plusDays(POSTING_DAYS) >= days.start && it.day <= days.endInclusive } }
    val posted = notices.days().let { days -> file.count { it.day >= days.start && it.day <= days.endInclusive.plusDays(POSTING_DAYS) } }
    return if (found.size * 2 > minOf(told, posted)) found else emptyMap()
}
