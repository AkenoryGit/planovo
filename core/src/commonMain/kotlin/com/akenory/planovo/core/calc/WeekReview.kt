package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.sumOfMoney
import kotlinx.datetime.LocalDate

// Недельный разбор (этап 15а) вместо горы «Не отмечено»: раз в неделю (по умолчанию в воскресенье в 19:00) —
// что прошло как в плане (одной кнопкой), что отличается (проверить) и сверка с банком.

/**
 * Неделя [from]…[to] (сегодня и 6 дней до него).
 * [asPlanned] — прошедший план без отметки, кроме повседневных конвертов, за всё время (не только за неделю):
 * «Всё прошло как в плане» отмечает их одной кнопкой.
 * [envelopes] — повседневные планы без отметки (еда, топливо, автобус): сами не отмечаются (решение 03.12) —
 * человек вносит траты и правит или убирает план.
 * [different] — что прошло не так, как планировали: отмеченное «прошло» с другой суммой или датой и траты без
 * плана вне повседневного (повседневные траты — итогом [everydaySpent] против [everydayPlan]).
 * [lastCheck] — последняя сверка с банком.
 */
data class WeekReview(
    val from: LocalDate,
    val to: LocalDate,
    val asPlanned: List<Operation>,
    val envelopes: List<Operation>,
    val different: List<Operation>,
    val everydayPlan: Money,
    val everydaySpent: Money,
    val lastCheck: LastCheck,
) {
    /** Нечего разбирать: всё отмечено и прошло как в плане. */
    val clean: Boolean get() = asPlanned.isEmpty() && envelopes.isEmpty() && different.isEmpty()

    /** Сколько повседневное недели отличается от плана: плюс — потратили больше. */
    val everydayDifference: Money get() = everydaySpent - everydayPlan
}

fun Forecast.weekReview(): WeekReview {
    val from = today.plusDays(-6)
    val filter = EverydayFilter(this)
    val unchecked = unchecked()
    val (envelopes, asPlanned) = unchecked.partition { filter.isEnvelope(it) }
    var plan = 0L
    var spent = 0L
    val different = ArrayList<Operation>()
    for (op in operations) {
        if (op.date < from) continue
        if (op.date > today) break
        filter.planOf(op)?.let { plan += it.kopecks }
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
        asPlanned = asPlanned,
        envelopes = envelopes,
        different = different.sortedWith(compareBy<Operation> { it.date }.then(budget.dayOrder())),
        everydayPlan = Money(plan),
        everydaySpent = Money(spent),
        lastCheck = lastCheck(),
    )
}

/** Последняя сверка с банком: корректировка не позже сегодня или сумма на старте. */
fun Forecast.lastCheck(): LastCheck {
    val adjustment = budget.adjustments.filter { it.date <= today }.maxByOrNull { it.date }
    val checkDate = adjustment?.date ?: startDate
    return LastCheck(checkDate, adjustment != null, checkDate.daysUntil(today))
}

/** Сумма прошедших операций, если отметить их «прошло» как в плане: влияние на остаток. */
val WeekReview.asPlannedEffect: Money get() = asPlanned.sumOfMoney { it.effect }
