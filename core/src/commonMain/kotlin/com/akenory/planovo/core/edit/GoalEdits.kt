package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Cushion
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.DebtKind
import kotlinx.datetime.LocalDate

// «Цели» (0.12): долги со сверкой по банку и подушка. Каждая правка — с отменой, как остальные.

private val RATE = Regex("""(\d{1,2})(?:[.,](\d{1,2}))?\s*%""")

/** Ставка из названия статьи: «Кредит наличными 27,9% (Паша)» → 2790 (сотые доли процента); нет «%» — null. */
fun rateFromName(name: String): Int? {
    val m = RATE.find(name) ?: return null
    val whole = m.groupValues[1].toInt()
    val fraction = m.groupValues[2].padEnd(2, '0').toInt()
    return whole * 100 + fraction
}

/** Вид долга по названию статьи: «Ипотека квартиры» — ипотека, остальное — кредит. */
fun kindFromName(name: String): DebtKind =
    if (name.contains("ипотек", ignoreCase = true)) DebtKind.MORTGAGE else DebtKind.LOAN

/**
 * Вписать остаток долга статьи [categoryId] по банку на конец дня [date] — новый долг или сверка прежнего.
 * У нового первая сверка — эта же. У прежнего первая сверка остаётся (от неё считается «погашено»), кроме
 * поправки: сверка в тот же день, что первая, или раньше неё — тогда это и есть первая.
 * [rate] — сотые доли процента (27,9 % — 2790), null — без процентов.
 */
fun Budget.saveDebt(categoryId: Long, balance: Money, date: LocalDate, rate: Int?, kind: DebtKind): Change {
    category(categoryId)
    require(!balance.isNegative) { "Остаток долга не бывает меньше нуля" }
    require(rate == null || rate in 0..Debt.MAX_RATE) { "Ставка — от 0 до 100 %" }
    val old = debts.firstOrNull { it.categoryId == categoryId }
    val debt = when {
        old == null -> Debt(nextDebtId(), categoryId, balance, date, rate, kind)
        date <= old.startDate -> old.copy(balance = balance, date = date, rate = rate, kind = kind, startBalance = balance, startDate = date)
        else -> old.copy(balance = balance, date = date, rate = rate, kind = kind)
    }
    return if (debt == old) Change() else Change(debts = mapOf(debt.id to debt))
}

/** Убрать долг с экрана «Цели» (статья и её операции остаются). */
fun Budget.deleteDebt(id: Long): Change =
    if (debts.any { it.id == id }) Change(debts = mapOf(id to null)) else Change()

/** Сколько в подушке на конец дня [date]. */
fun Budget.setCushion(amount: Money, date: LocalDate): Change {
    require(!amount.isNegative) { "Подушка не бывает меньше нуля" }
    val next = Cushion(amount, date)
    return if (next == cushion) Change() else Change(cushion = next)
}
