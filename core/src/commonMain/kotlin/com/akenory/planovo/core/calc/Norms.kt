package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.OpStatus
import kotlinx.datetime.LocalDate

// Нормы подушки и шагов (этап 20, «пороги рангов — от трат и дохода»): подушку считаем от трат (на что жить,
// если доход пропал), шаг — от дохода (сколько реально отложить за месяц-два). Считаем по плану и фактам
// текущего квартала — пересчёт раз в 3 месяца, иначе цель «прыгает». Свои суммы — не ниже расчётных.

/**
 * Нормы: [spend] и [income] — в среднем в месяц за квартал; [one] — подушка ранга 1 (полмесяца трат),
 * [threeFirst] — 3 месяца трат, [three] — подушка ранга 3 (6 месяцев трат); [step] — размер шага, если темпа
 * в плане нет. [calcOne] и [calcThree] — по расчёту (нижняя граница своих сумм); [own] — заданы свои.
 */
data class Norms(
    val spend: Money,
    val income: Money,
    val one: Money,
    val threeFirst: Money,
    val three: Money,
    val step: Money,
    val calcOne: Money,
    val calcThree: Money,
    val own: Boolean,
) {
    val cushionSteps: List<Money> get() = listOf(one, threeFirst, three)

    companion object {
        /** До этапа 20 и для пустого бюджета: прежние нормы на всех. */
        val LEGACY = Norms(
            spend = Money.ZERO,
            income = Money.ZERO,
            one = Money.rub(100_000),
            threeFirst = Money.rub(550_000),
            three = Money.rub(1_100_000),
            step = Money.rub(50_000),
            calcOne = Money.rub(100_000),
            calcThree = Money.rub(1_100_000),
            own = false,
        )

        /** Первый месяц квартала, в котором [day]. */
        fun quarter(day: LocalDate): YearMonth = YearMonth(day.year, (day.monthNumber - 1) / 3 * 3 + 1)

        internal fun roundUp(m: Money, by: Money): Money = Money((m.kopecks + by.kopecks - 1) / by.kopecks * by.kopecks)

        /** Нормы по тратам [spend] и доходу [income] в месяц; [ownOne] и [ownThree] — свои суммы. */
        fun of(spend: Money, income: Money, ownOne: Money? = null, ownThree: Money? = null): Norms {
            if (spend <= Money.ZERO) {
                return LEGACY.copy(
                    income = income,
                    one = maxOf(LEGACY.one, ownOne ?: Money.ZERO),
                    three = maxOf(LEGACY.three, ownThree ?: Money.ZERO),
                    own = ownOne != null || ownThree != null,
                )
            }
            val calcOne = roundUp(Money(spend.kopecks / 2), Money.rub(1_000))
            val calcThreeFirst = roundUp(spend * 3, Money.rub(10_000))
            val calcThree = roundUp(spend * 6, Money.rub(10_000))
            val one = maxOf(calcOne, ownOne ?: Money.ZERO)
            val three = maxOf(calcThree, ownThree ?: Money.ZERO)
            val step = if (income > Money.ZERO) {
                roundUp(Money(income.kopecks / 10), Money.rub(5_000)).coerceIn(Money.rub(5_000), Money.rub(100_000))
            } else {
                LEGACY.step
            }
            return Norms(
                spend = spend,
                income = income,
                one = one,
                threeFirst = maxOf(calcThreeFirst, Money(three.kopecks / 2)).coerceAtMost(three),
                three = three,
                step = step,
                calcOne = calcOne,
                calcThree = calcThree,
                own = ownOne != null || ownThree != null,
            )
        }
    }
}

private fun Money.coerceIn(min: Money, max: Money): Money = if (this < min) min else if (this > max) max else this
private fun Money.coerceAtMost(max: Money): Money = if (this > max) max else this

/**
 * Траты и доход в месяц за текущий квартал: план и факт (пропущенное не считаем, подушку и корректировки —
 * тоже). Ничего нет — нули.
 */
fun Budget.monthlyFlow(today: LocalDate): Pair<Money, Money> {
    val q = Norms.quarter(today)
    val end = q.plusMonths(2).lastDay
    val forecast = Forecast(this, today, maxOf(end, today))
    var spend = 0L
    var income = 0L
    for (op in forecast.operations) {
        if (op.date < q.firstDay || op.date > end || op.status == OpStatus.SKIPPED || op.categoryId == null) continue
        when (op.kind) {
            SectionKind.EXPENSE -> spend += op.amount.kopecks
            SectionKind.INCOME -> income += op.amount.kopecks
            else -> Unit
        }
    }
    return Money(spend / 3) to Money(income / 3)
}

/** Нормы на [today] — по квартальному плану и фактам и своим суммам «Пути». */
fun Budget.norms(today: LocalDate): Norms {
    val (spend, income) = monthlyFlow(today)
    return Norms.of(spend, income, path.cushionOne, path.cushionThree)
}
