package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.plusDays
import kotlinx.datetime.LocalDate

// Недельный разбор (этап 15а) вместо горы «Не отмечено»: раз в неделю (по умолчанию в воскресенье в 19:00) —
// что ждёт ответа ([UncheckedList]: платежи и повседневное по статьям), что отличается от плана и сверка с банком.

/**
 * Неделя [from]…[to] (сегодня и 6 дней до него).
 * [waiting] — прошедший план без отметки после последней сверки, за всё время, а не только за неделю;
 * [unverified] — такой же до сверки: он уже не горит.
 * [different] — что прошло не так, как планировали: отмеченное «прошло» с другой суммой или датой и траты без
 * плана вне повседневного (повседневные траты — итогом [everydaySpent] против [everydayPlan]).
 * [lastCheck] — последняя сверка с банком.
 */
data class WeekReview(
    val from: LocalDate,
    val to: LocalDate,
    val waiting: UncheckedList,
    val unverified: UncheckedList,
    val different: List<Operation>,
    val everydayPlan: Money,
    val everydaySpent: Money,
    val lastCheck: LastCheck,
) {
    /** Нечего разбирать: всё отмечено и прошло как в плане. */
    val clean: Boolean get() = waiting.isEmpty && unverified.isEmpty && different.isEmpty()

    /** Сколько повседневное недели отличается от плана: плюс — потратили больше. */
    val everydayDifference: Money get() = everydaySpent - everydayPlan
}

fun Forecast.weekReview(): WeekReview {
    val from = today.plusDays(-6)
    val filter = EverydayFilter(this)
    var plan = 0L
    var spent = 0L
    val different = ArrayList<Operation>()
    for (op in operations) {
        if (op.planDay in from..today) filter.planOf(op)?.let { plan += it.kopecks }
        if (op.date !in from..today) continue
        filter.spentOf(op)?.let { spent += it.kopecks }
        if (op.categoryId == null || op.status != OpStatus.FACT) continue
        val changed = (op.plannedAmount != null && op.plannedAmount != op.amount) ||
            (op.plannedDate != null && op.plannedDate != op.date)
        val unplanned = op.plannedAmount == null && op.categoryId !in filter.ids
        if ((changed && !filter.isEnvelope(op)) || unplanned) different += op
    }
    return WeekReview(
        from = from,
        to = today,
        waiting = waiting(),
        unverified = unverified(),
        different = different.sortedWith(compareBy<Operation> { it.date }.then(budget.dayOrder())),
        everydayPlan = Money(plan),
        everydaySpent = Money(spent),
        lastCheck = lastCheck(),
    )
}
