package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addSection
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

// «Кредиты» (этап 17, раздел «Пути»): банк главнее — платёж и остаток из банка истина, расчёт — подсказка
// и оценка «≈». Кредит = статья + её платежи в плане + договор (`Debt`): отдельного списка платежей нет,
// поэтому задваивать нечему.

/**
 * Кредит на экране. [overpay] — переплата, если платить по графику: будущие платежи плана минус остаток сейчас
 * (null — платежей в плане нет: кредитка или не хватает до закрытия). [first] — «гасить первым» (самая высокая ставка).
 */
data class LoanView(val plan: DebtPlan, val overpay: Money?, val first: Boolean) {
    val debt: Debt get() = plan.debt
    val rate: Int? get() = debt.rate
}

/** Экран «Кредиты»: должны сейчас, переплата по графику, кредиты от самого дорогого. */
data class LoansView(val owe: Money, val overpay: Money, val loans: List<LoanView>)

fun Goals.loansView(): LoansView {
    val open = debts.filter { !it.closed }
    val views = open.map { p ->
        // Переплата без формул банка: платежи по графику минус остаток сейчас; не хватает платежей до закрытия — нет.
        val overpay = if (p.payoff == null || p.debt.kind == DebtKind.CARD) null else maxOf(Money.ZERO, p.ahead - p.now)
        LoanView(p, overpay, first = false)
    }
    val maxRate = views.filter { it.debt.kind == DebtKind.LOAN || it.debt.kind == DebtKind.CARD }.mapNotNull { it.rate }.maxOrNull()
    val sorted = views.sortedWith(compareByDescending<LoanView> { it.rate ?: -1 }.thenBy { it.plan.name })
        .map { it.copy(first = maxRate != null && maxRate > 0 && it.rate == maxRate && it.debt.kind != DebtKind.MORTGAGE) }
    return LoansView(
        owe = Money(open.sumOf { it.now.kopecks }),
        overpay = Money(sorted.sumOf { it.overpay?.kopecks ?: 0L }),
        loans = sorted,
    )
}

/** Платёж аннуитета: [principal] на [months] месяцев под [rate] (сотые доли процента годовых). */
fun annuity(principal: Money, rate: Int, months: Int): Money {
    require(months > 0) { "Срок — больше нуля" }
    if (rate == 0) return Money((principal.kopecks + months - 1) / months)
    val r = rate / 10_000.0 / 12
    val k = r / (1 - (1 + r).pow(-months))
    return Money((principal.kopecks * k).roundToLong())
}

/** Досрочный платёж: уменьшить срок или платёж. */
enum class EarlyMode { TERM, PAYMENT }

/**
 * Что даст досрочка (оценка «≈», банк может насчитать немного иначе): [saved] — переплата меньше на,
 * [monthsEarlier] — закроется раньше на (для срока), [newPayment] — новый платёж (для платежа).
 */
data class EarlyEffect(val saved: Money, val monthsEarlier: Int, val newPayment: Money?)

/** Остаток [balance], платёж [payment] в месяц, ставка [rate]: сколько месяцев и процентов до закрытия. */
internal fun simulate(balance: Long, payment: Long, rate: Int): Pair<Int, Long> {
    if (balance <= 0) return 0 to 0L
    val r = rate / 10_000.0 / 12
    var b = balance.toDouble()
    var months = 0
    var interest = 0.0
    while (b > 0.5 && months < 1200) {
        val i = b * r
        if (payment <= i) return 1200 to Long.MAX_VALUE / 4
        interest += i
        b = b + i - payment
        months++
    }
    return months to interest.roundToLong()
}

/** Оценка досрочки [amount] по кредиту [plan] с ежемесячным платежом [payment]. */
fun earlyEffect(plan: DebtPlan, amount: Money, mode: EarlyMode, payment: Money? = plan.debt.payment ?: plan.next?.amount): EarlyEffect? {
    val rate = plan.debt.rate ?: return null
    val pay = payment?.kopecks ?: return null
    val now = plan.now.kopecks
    if (pay <= 0 || now <= 0) return null
    val (months, interest) = simulate(now, pay, rate)
    val after = maxOf(0L, now - amount.kopecks)
    return when (mode) {
        EarlyMode.TERM -> {
            val (m2, i2) = simulate(after, pay, rate)
            EarlyEffect(Money(maxOf(0L, interest - i2)), maxOf(0, months - m2), null)
        }
        EarlyMode.PAYMENT -> {
            if (after == 0L) return EarlyEffect(Money(interest), months, Money.ZERO)
            val newPay = annuity(Money(after), rate, months).kopecks
            val (_, i2) = simulate(after, newPay, rate)
            EarlyEffect(Money(maxOf(0L, interest - i2)), 0, Money(newPay))
        }
    }
}

/** Куда выгоднее досрочка [amount]: где сэкономите больше всего и где быстрее освободится платёж. */
data class EarlyChoice(val mostSaved: Pair<DebtPlan, EarlyEffect>?, val soonestFree: DebtPlan?)

fun Goals.earlyChoice(amount: Money): EarlyChoice {
    val open = debts.filter { !it.closed && it.debt.kind != DebtKind.FAMILY }
    val saved = open.mapNotNull { p -> earlyEffect(p, amount, EarlyMode.TERM)?.let { p to it } }.maxByOrNull { it.second.saved }
    val soonest = open.filter { it.now <= amount }.minByOrNull { it.now }
        ?: open.mapNotNull { p -> earlyEffect(p, amount, EarlyMode.TERM)?.let { p to it } }
            .minByOrNull { (p, e) -> (p.payoff?.let { it.yearMonth.year * 12 + it.yearMonth.month } ?: Int.MAX_VALUE / 2) - e.monthsEarlier }?.first
    return EarlyChoice(saved, soonest)
}

/** С какого дня остаток «на картах» не опускается ниже нуля до конца горизонта; null — так и не выходит. */
fun Forecast.positiveFrom(): LocalDate? {
    val d = days
    var from: LocalDate? = null
    for (day in d) {
        if (day.date < today) continue
        if (day.balance < Money.ZERO) from = null else if (from == null) from = day.date
    }
    return from
}

/** Слова, по которым регулярную можно принять за кредит. */
private val LOAN_WORDS = listOf("кредит", "ипотек", "рассрочк", "займ", "заём")

/** Регулярная похожа на кредит: раздел кредитов или слово в названии статьи или регулярной. */
fun Budget.looksLikeLoan(rule: Rule): Boolean {
    val c = categories.firstOrNull { it.id == rule.categoryId } ?: return false
    val section = sections.firstOrNull { it.id == c.sectionId } ?: return false
    if (section.kind != SectionKind.EXPENSE) return false
    val text = (section.name + " " + c.name + " " + rule.title).lowercase()
    return LOAN_WORDS.any { it in text }
}

/**
 * Защита от дублей (этап 17, п. 1): регулярная кредита той же суммы (± 1 %) и того же числа месяца, у статьи которой
 * ещё нет кредита, — «Похоже, платёж уже в плане». null — похожего нет.
 */
fun Budget.similarLoanPayment(payment: Money, day: Int): Rule? {
    val withDebt = debts.mapTo(HashSet()) { it.categoryId }
    return rules.filter { r ->
        r.categoryId !in withDebt && looksLikeLoan(r) &&
            (r.schedule as? Schedule.MonthlyOnDay)?.day == day &&
            abs(r.amount.kopecks - payment.kopecks) * 100 <= payment.kopecks
    }.minByOrNull { abs(it.amount.kopecks - payment.kopecks) }
}

/** Раздел для статей кредитов: «Кредиты и ипотеки» или похожий; нет — null (создаст [newLoan]). */
private fun Budget.loanSection(): Long? =
    sections.filter { it.kind == SectionKind.EXPENSE }.firstOrNull { s -> LOAN_WORDS.any { it in s.name.lowercase() } }?.id

/**
 * Новый кредит одной правкой («Отменить» убирает всё вместе): статья в разделе кредитов (нет раздела — создаётся),
 * регулярный платёж [payment] каждое число [firstPayment] на [months] месяцев и сам кредит с договором.
 * [linkRule] — «Да, привязать»: кредит берёт статью этой регулярной, новая не создаётся. Кредитка — без платежа.
 * [balance] на [balanceDate] — остаток по банку (новый кредит — сумма кредита в день выдачи).
 */
fun Budget.newLoan(
    name: String,
    kind: DebtKind,
    balance: Money,
    balanceDate: LocalDate,
    rate: Int?,
    payment: Money?,
    firstPayment: LocalDate?,
    months: Int?,
    amount: Money? = null,
    issued: LocalDate? = null,
    linkRule: Rule? = null,
): Change {
    var change = Change()
    var b = this
    val categoryId: Long
    if (linkRule != null) {
        categoryId = linkRule.categoryId
    } else {
        val sectionId = loanSection() ?: run {
            val c = b.addSection("Кредиты и ипотеки", SectionKind.EXPENSE)
            change += c
            b = b.apply(c)
            c.sections.keys.first()
        }
        val c = b.addCategory(sectionId, name.trim().ifEmpty { "Кредит" })
        change += c
        b = b.apply(c)
        categoryId = c.categories.keys.first()
        if (kind != DebtKind.CARD && payment != null && firstPayment != null) {
            val ruleId = Ids.next()
            val end = if (months != null) RuleEnd.AfterCount(months) else RuleEnd.Never
            val rule = Rule(ruleId, categoryId, payment, Schedule.MonthlyOnDay(firstPayment.dayOfMonth), firstPayment, end)
            change += Change(rules = mapOf(ruleId to rule))
        }
    }
    val debtId = Ids.next()
    val debt = Debt(
        id = debtId,
        categoryId = categoryId,
        balance = balance,
        date = balanceDate,
        rate = rate,
        kind = kind,
        amount = amount,
        issued = issued,
        months = months,
        payment = payment,
    )
    return change + Change(debts = mapOf(debtId to debt))
}

/** Дополнить договор кредита (по желанию — «дополните, чтобы считать досрочку»). */
fun Budget.setContract(debtId: Long, amount: Money?, issued: LocalDate?, months: Int?, payment: Money?): Change {
    val d = debts.firstOrNull { it.id == debtId } ?: return Change()
    val next = d.copy(amount = amount, issued = issued, months = months, payment = payment)
    return if (next == d) Change() else Change(debts = mapOf(debtId to next))
}
