package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import kotlinx.datetime.LocalDate

// «План» → «Покупки» (ТЗ 4.5, 5.4): ответ «можно с даты» у каждой покупки.

/** Что показать у покупки. */
sealed interface PurchaseAnswer {
    /** «Хочу»: можно с [date] — с неё и до конца горизонта остаток не ниже минимума. */
    data class CanFrom(val date: LocalDate) : PurchaseAnswer

    /** «Хочу»: до конца горизонта не хватает [shortfall]. */
    data class NotEnough(val shortfall: Money) : PurchaseAnswer

    /** «В плане» на [date]: хватает, или после неё остаток опустится ниже минимума на [shortfall]. */
    data class Planned(val date: LocalDate, val shortfall: Money) : PurchaseAnswer {
        val enough: Boolean get() = shortfall == Money.ZERO
    }

    /** «Куплено» — [date] и [amount] операции (если она есть). */
    data class Bought(val date: LocalDate?, val amount: Money?) : PurchaseAnswer

    data object Cancelled : PurchaseAnswer
}

data class PurchaseItem(val purchase: Purchase, val answer: PurchaseAnswer)

/** Покупки: «Хочу» и «В плане» — по приоритету, затем по дате «можно с»; купленные и отменённые — отдельно. */
data class PurchaseList(val active: List<PurchaseItem>, val done: List<PurchaseItem>) {
    val isEmpty: Boolean get() = active.isEmpty() && done.isEmpty()
}

/** Ответ для одной покупки по текущему прогнозу (каждая «Хочу» — отдельно от других). */
fun Forecast.answerFor(p: Purchase): PurchaseAnswer {
    val op = budget.oneOffs.firstOrNull { it.purchaseId == p.id }
    return when (p.status) {
        PurchaseStatus.WANT -> when (val a = purchaseAvailability(p.amount, p.desiredDate)) {
            is PurchaseAvailability.From -> PurchaseAnswer.CanFrom(a.date)
            is PurchaseAvailability.NotEnough -> PurchaseAnswer.NotEnough(a.shortfall)
        }
        PurchaseStatus.PLANNED -> {
            val date = op?.date ?: today
            val low = bottom(maxOf(date, today))?.balance
            val minimum = budget.settings.minimum
            PurchaseAnswer.Planned(date, if (low != null && low < minimum) minimum - low else Money.ZERO)
        }
        PurchaseStatus.BOUGHT -> PurchaseAnswer.Bought(op?.date, op?.amount)
        PurchaseStatus.CANCELLED -> PurchaseAnswer.Cancelled
    }
}

fun Forecast.purchaseList(): PurchaseList {
    val items = budget.purchases.map { PurchaseItem(it, answerFor(it)) }
    val (active, done) = items.partition { it.purchase.status == PurchaseStatus.WANT || it.purchase.status == PurchaseStatus.PLANNED }
    val far = LocalDate(9999, 12, 31)
    fun dateOf(a: PurchaseAnswer): LocalDate = when (a) {
        is PurchaseAnswer.CanFrom -> a.date
        is PurchaseAnswer.Planned -> a.date
        is PurchaseAnswer.Bought -> a.date ?: far
        else -> far
    }
    return PurchaseList(
        active = active.sortedWith(compareBy({ it.purchase.priority }, { dateOf(it.answer) }, { it.purchase.id })),
        done = done.sortedWith(
            compareBy<PurchaseItem>({ it.purchase.status == PurchaseStatus.CANCELLED })
                .thenByDescending { (it.answer as? PurchaseAnswer.Bought)?.date ?: LocalDate(1, 1, 1) }
                .thenByDescending { it.purchase.id },
        ),
    )
}
