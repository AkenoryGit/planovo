package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.ReturnPace
import com.akenory.planovo.core.edit.paceFor
import com.akenory.planovo.core.edit.addRule
import com.akenory.planovo.core.edit.returnPlan
import com.akenory.planovo.core.edit.suggestReturn
import com.akenory.planovo.core.edit.updateRule
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// Советы (этап 18, доска «Советы»): не больше двух, только по данным и с цифрой, у каждого — действие одним
// касанием и «не актуально». Только про бюджет и долги: вклады, акции и банки не советуем.

/** Совет. [id] — чтобы помнить «не актуально» и «позже»; в нём месяц, если совет про месяц, — новый месяц спросит снова. */
sealed interface Advice {
    val id: String

    /**
     * Освободятся деньги: «[from]» закрывается [freeFrom], его платёж [freed] — на «[to]» (самый дорогой из оставшихся):
     * закроется на [monthsEarlier] мес. раньше, переплата меньше на [saved]. [change] — регулярная в статье [to].
     */
    data class Freed(
        override val id: String,
        val from: DebtPlan,
        val to: DebtPlan,
        val freed: Money,
        val freeFrom: LocalDate,
        val monthsEarlier: Int,
        val saved: Money,
        val change: Change,
    ) : Advice

    /** Подушки пока нет (или меньше первой нормы): откладывать по [pace] — [need] к [ReturnPace.until]. */
    data class Cushion(override val id: String, val have: Money, val need: Money, val pace: ReturnPace, val change: Change) : Advice

    /**
     * Статья три месяца подряд больше плана: [months] — факт по месяцам, [plan] — план в месяц.
     * Варианты: «держать» [keep] (середина) или «план» [realistic] (как в последний месяц). [rule] — регулярная,
     * которую можно поправить одним касанием (одна ежемесячная в статье); null — только «не актуально».
     */
    /**
     * Личный разбор (этап 23): необязательная статья [name] — ≈ [perMonth] в месяц за [days] дней ([count] трат).
     * Если тратить на [cut] меньше и откладывать разницу на ближайшую задачу [goal], она будет готова за [monthsWith]
     * мес. вместо [monthsNow] (null — сейчас на неё не откладывается ничего). [change] — разница в план.
     */
    data class Leak(
        override val id: String,
        val categoryId: Long,
        val name: String,
        val perMonth: Money,
        val count: Int,
        val days: Int,
        val cut: Money,
        val goal: LeakGoal,
        val goalName: String,
        val monthsNow: Int?,
        val monthsWith: Int,
        val change: Change,
    ) : Advice {
        /** На сколько месяцев раньше; null — сейчас задача не движется. */
        val monthsEarlier: Int? get() = monthsNow?.let { it - monthsWith }
    }

    data class Overspend(
        override val id: String,
        val categoryId: Long,
        val name: String,
        val months: List<Pair<YearMonth, Money>>,
        val plan: Money,
        val keep: Money,
        val realistic: Money,
        val rule: Rule?,
    ) : Advice {
        /** Поставить план [amount] в месяц с [from]. */
        fun change(budget: Budget, amount: Money, from: LocalDate): Change? =
            rule?.let { budget.updateRule(it, it.copy(amount = amount), from) }
    }
}

/** «Почему сейчас главное — долги»: платежи по кредитам [payments] из дохода [income] за 30 дней, [percent] %. */
data class DebtShare(val payments: Money, val income: Money, val percent: Int) {
    /** Комфортно — до 30 %. */
    val comfortable: Boolean get() = percent <= COMFORT

    companion object {
        const val COMFORT = 30
    }
}

/** Советы на сегодня: [items] — не больше двух, [focus] — на чём фокус лестницы, [debtShare] — доля платежей. */
/** Куда откладывать разницу: в подушку или досрочно на кредит. */
enum class LeakGoal { CUSHION, LOAN }

data class Advices(
    val items: List<Advice>,
    val focus: PathFocus,
    val debtShare: DebtShare?,
    /** Личный разбор (этап 23): где утекают деньги — до трёх статей. */
    val leaks: List<Advice.Leak> = emptyList(),
) {
    companion object {
        const val MAX = 2
        const val FREED_AHEAD_MONTHS = 3
        const val OVERSPEND_MONTHS = 3
        val OVERSPEND_MIN = Money.rub(1_000)
        const val FREED_TITLE = "Освободившийся платёж"
    }
}

/**
 * Советы на сегодня по [path] и [goals]. [hidden] — id, которые сейчас не показывать («не актуально», «позже»).
 * Порядок: освободятся деньги → подушка (если фокус на ней) → перерасход статьи.
 */
fun Forecast.advices(goals: Goals, path: PathView, hidden: Set<String> = emptySet()): Advices {
    val all = buildList {
        freedAdvice(goals)?.let { add(it) }
        if (path.focus == PathFocus.CUSHION) cushionAdvice(goals, path)?.let { add(it) }
        addAll(overspendAdvices(goals))
    }
    val share = debtShare(goals)
    return Advices(all.filter { it.id !in hidden }.take(Advices.MAX), path.focus, share, leaks(goals, path, hidden))
}

/** Номер месяца для сравнения. */
private val YearMonth.index: Int get() = year * 12 + month

private fun monthsBetween(a: LocalDate, b: LocalDate): Int = b.yearMonth.index - a.yearMonth.index

/** Платёж кредита в месяц: из договора или ближайший в плане. */
private fun DebtPlan.monthly(): Money? = debt.payment ?: next?.amount

private fun Forecast.freedAdvice(goals: Goals): Advice.Freed? {
    val horizon = today.yearMonth.plusMonths(Advices.FREED_AHEAD_MONTHS).lastDay
    val open = goals.debts.filter { !it.closed && it.debt.kind != DebtKind.FAMILY }
    val closing = open
        .filter { it.debt.kind == DebtKind.LOAN && it.payoff != null && it.payoff!! > today && it.payoff!! <= horizon }
        .minByOrNull { it.payoff!! } ?: return null
    val freed = closing.monthly()?.takeIf { it > Money.ZERO } ?: return null
    val target = open.filter { it !== closing && it.debt.kind != DebtKind.MORTGAGE && (it.debt.rate ?: 0) > 0 && it.monthly() != null }
        .maxByOrNull { it.debt.rate!! } ?: return null
    // Уже направили: в статье цели есть «Освободившийся платёж» после закрытия.
    if (budget.rules.any { it.categoryId == target.debt.categoryId && it.title == Advices.FREED_TITLE && it.start > closing.payoff!! }) return null

    val rate = target.debt.rate!!
    val pay = target.monthly()!!.kopecks
    val (months, interest) = simulate(target.now.kopecks, pay, rate)
    val firstFree = closing.payoff!!.yearMonth.plusMonths(1)
    val lead = maxOf(0, monthsBetween(today, firstFree.firstDay) - 1)
    // До освобождения платим как раньше, потом — вместе с освободившимся.
    var balance = target.now.kopecks.toDouble()
    val r = rate / 10_000.0 / 12
    var paidInterest = 0.0
    repeat(minOf(lead, months)) {
        val i = balance * r
        paidInterest += i
        balance = balance + i - pay
    }
    val (rest, restInterest) = simulate(maxOf(0L, balance.toLong()), pay + freed.kopecks, rate)
    val withFreed = minOf(lead, months) + rest
    val earlier = maxOf(0, months - withFreed)
    if (earlier <= 0) return null
    val saved = Money(maxOf(0L, interest - (paidInterest.toLong() + restInterest)))

    val day = target.next?.date?.dayOfMonth ?: closing.payoff!!.dayOfMonth
    val start = firstFree.dayClamped(day)
    val rule = Rule(
        id = 0,
        categoryId = target.debt.categoryId,
        amount = freed,
        schedule = Schedule.MonthlyOnDay(day),
        start = start,
        end = RuleEnd.AfterCount(maxOf(1, rest)),
        title = Advices.FREED_TITLE,
    )
    return Advice.Freed(
        id = "freed:${closing.debt.id}",
        from = closing,
        to = target,
        freed = freed,
        freeFrom = start,
        monthsEarlier = earlier,
        saved = saved,
        change = budget.addRule(rule),
    )
}

private fun Forecast.cushionAdvice(goals: Goals, path: PathView): Advice.Cushion? {
    // Уже откладываете по плану — советовать нечего.
    if (budget.cushionMoves.any { it.date > today && it.amount < Money.ZERO }) return null
    val need = goals.norms.one - path.cushion
    if (need <= Money.ZERO) return null
    val pace = suggestReturn(need) ?: return null
    return Advice.Cushion("cushion:${today.yearMonth.year}-${today.yearMonth.month}", path.cushion, need, pace, budget.returnPlan(need, pace))
}

/** Статьи кредитов и их подстатьи — их перерасход не совет, а платёж. */
private fun Budget.debtCategories(): Set<Long> {
    val roots = debts.mapTo(HashSet()) { it.categoryId }
    return roots + categories.filter { it.parentId in roots }.map { it.id }
}

/** Сумма [m] кратно 500 ₽ вверх. */
private fun roundUp500(m: Money): Money = Money((m.kopecks + 49_999) / 50_000 * 50_000)

private fun Forecast.overspendAdvices(goals: Goals): List<Advice.Overspend> {
    val last = today.yearMonth.plusMonths(-1)
    val months = (Advices.OVERSPEND_MONTHS - 1 downTo 0).map { last.plusMonths(-it) }
    // Месяцы должны быть после старта: до него факт — это план из таблицы.
    if (months.first().firstDay <= startDate) return emptyList()
    val skip = budget.debtCategories()
    val reports = months.map { monthReport(it) }
    val lines = HashMap<Long, MutableList<PlanFactLine>>()
    for (r in reports) for (s in r.sections) {
        if (s.section.kind != SectionKind.EXPENSE) continue
        for (l in s.lines) if (l.categoryId !in skip) lines.getOrPut(l.categoryId) { ArrayList() } += l
    }
    val out = ArrayList<Pair<Money, Advice.Overspend>>()
    for ((id, ls) in lines) {
        if (ls.size != months.size) continue
        if (ls.any { it.plan <= Money.ZERO || it.fact <= it.plan }) continue
        val over = Money(ls.sumOf { (it.fact - it.plan).kopecks })
        if (over < Advices.OVERSPEND_MIN) continue
        val plan = ls.last().plan
        val fact = ls.last().fact
        val realistic = roundUp500(fact)
        val keep = roundUp500(Money((plan.kopecks + fact.kopecks) / 2)).let { if (it >= realistic) plan else it }
        val name = budget.categories.firstOrNull { it.id == id }?.name ?: continue
        val ids = setOf(id) + budget.categories.filter { it.parentId == id }.map { it.id }
        val active = budget.rules.filter { it.categoryId in ids && it.end.let { e -> e !is RuleEnd.OnDate || e.date >= today } && it.end !is RuleEnd.AfterCount }
        val rule = active.singleOrNull()?.takeIf { it.schedule is Schedule.MonthlyOnDay && it.amount == plan }
        out += over to Advice.Overspend(
            id = "over:$id:${last.year}-${last.month}",
            categoryId = id,
            name = name,
            months = months.zip(ls.map { it.fact }),
            plan = plan,
            keep = keep,
            realistic = realistic,
            rule = rule,
        )
    }
    return out.sortedByDescending { it.first }.map { it.second }
}

/** Доля платежей по кредитам в доходе за 30 дней вперёд; null — кредитов или дохода нет. */
fun Forecast.debtShare(goals: Goals): DebtShare? {
    val loans = goals.debts.filter { !it.closed && it.debt.kind != DebtKind.FAMILY }
    if (loans.isEmpty()) return null
    val roots = loans.mapTo(HashSet()) { it.debt.categoryId }
    val ids = roots + budget.categories.filter { it.parentId in roots }.map { it.id }
    val until = today.plusDays(30)
    var pay = 0L
    var income = 0L
    for (op in operations) {
        if (op.date <= today || op.date > until || op.effect == Money.ZERO) continue
        when {
            op.kind == SectionKind.INCOME -> income += op.amount.kopecks
            op.kind == SectionKind.EXPENSE && op.categoryId in ids -> pay += op.amount.kopecks
        }
    }
    if (income <= 0 || pay <= 0) return null
    return DebtShare(Money(pay), Money(income), ((pay * 100 + income / 2) / income).toInt())
}

// ——— Личный разбор (этап 23): где утекают деньги и что даст «тратить меньше» ———

/** Слова в названии статьи, по которым она — необязательная (кафе, доставка, такси, покупки, развлечения…). */
private val OPTIONAL = listOf(
    "кафе", "ресторан", "доставк", "фастфуд", "кофе", "бар", "такси", "развлеч", "кино", "подписк", "игр",
    "алкогол", "сигарет", "табак", "вейп", "одежд", "обув", "косметик", "хобби", "подар", "маркетплейс", "покупк",
    "отдых", "путешеств", "сладост", "перекус", "прочее", "разное", "озон", "ozon", "wildberries", "вайлдберриз",
)

/** Обязательное, даже если попало под слова выше. */
private val ESSENTIAL = listOf("продукт", "аренд", "коммунал", "лекарств", "аптек", "лечен", "налог", "страхов", "кредит", "ипотек", "школ", "сад")

internal fun Budget.isOptional(categoryId: Long): Boolean {
    val cat = rootOf(categoryId)
    val section = sections.firstOrNull { it.id == cat.sectionId }?.name?.lowercase().orEmpty()
    if (listOf("кредит", "ипотек", "обязател").any { it in section }) return false
    val name = cat.name.lowercase()
    if (ESSENTIAL.any { it in name }) return false
    return OPTIONAL.any { it in name }
}

/**
 * До трёх необязательных статей за последние 90 дней (по факту), от 1 000 ₽ в месяц и от трёх трат, у которых
 * «на 30 % меньше» ускоряет ближайшую задачу [path]: подушку (вернуть взятое, норма ранга) или кредиты.
 */
fun Forecast.leaks(goals: Goals, path: PathView, hidden: Set<String> = emptySet()): List<Advice.Leak> {
    val task = path.task ?: return emptyList()
    val to = today.plusDays(-1)
    val from = maxOf(today.plusDays(-90), startDate.plusDays(1))
    val days = to.toEpochDays() - from.toEpochDays() + 1
    if (days < 28) return emptyList()
    val skip = budget.debtCategories()
    val byCat = operations.filter {
        it.kind == SectionKind.EXPENSE && it.status == com.akenory.planovo.core.model.OpStatus.FACT && it.categoryId != null &&
            it.date in from..to && it.categoryId !in skip && it.source != OperationSource.ADJUSTMENT
    }.groupBy { budget.rootOf(it.categoryId!!).id }
    val ym = today.yearMonth
    return byCat.filterKeys { budget.isOptional(it) }
        .mapNotNull { (cat, ops) ->
            val perMonth = Money(ops.sumOf { it.amount.kopecks } * 30 / days)
            if (ops.size < 3 || perMonth < Money.rub(1_000)) return@mapNotNull null
            val cut = Money((perMonth.kopecks * 3 / 10 + 5_000) / 10_000 * 10_000)
            if (cut < Money.rub(300)) return@mapNotNull null
            leakFor("leak:$cat:${ym.year}-${ym.month}", cat, budget.category(cat).name, perMonth, ops.size, days, cut, task, goals)
        }
        .filter { it.id !in hidden }
        .sortedByDescending { it.perMonth }
        .take(3)
}

private fun Forecast.leakFor(
    id: String, cat: Long, name: String, perMonth: Money, count: Int, days: Int, cut: Money, task: NextTask, goals: Goals,
): Advice.Leak? {
    fun months(left: Long, pace: Long): Int = ((left + pace - 1) / pace).toInt()
    return when (task.kind) {
        NextTask.Kind.RETURN_TAKEN, NextTask.Kind.RETURN_CUSHION, NextTask.Kind.CUSHION_STEP -> {
            val left = (task.goal - task.have).kopecks
            if (left <= 0) return null
            // Уже откладывается по плану в ближайшие 90 дней — в месяц.
            val until = today.plusDays(90)
            val pace = -budget.cushionMoves.filter { !it.taken && it.date > today && it.date <= until }.sumOf { it.amount.kopecks } / 3
            val now = if (pace > 0) months(left, pace) else null
            val with = months(left, pace + cut.kopecks)
            if (now != null && now - with <= 0) return null
            val goalName = when (task.kind) {
                NextTask.Kind.CUSHION_STEP -> "подушка до «${task.rankName}»"
                else -> "подушка вернётся"
            }
            val p = paceFor(cut, Money(left)) ?: return null
            Advice.Leak(id, cat, name, perMonth, count, days, cut, LeakGoal.CUSHION, goalName, now, with, budget.returnPlan(Money(minOf(left, cut.kopecks * p.count)), p))
        }
        NextTask.Kind.DEBT_STEP, NextTask.Kind.CLOSE_DEBTS -> {
            val target = goals.debts.filter { !it.closed && it.debt.kind != DebtKind.FAMILY && it.debt.kind != DebtKind.MORTGAGE && (it.debt.rate ?: 0) > 0 && it.monthly() != null }
                .maxByOrNull { it.debt.rate!! } ?: return null
            val pay = target.monthly()!!.kopecks
            val (now, _) = simulate(target.now.kopecks, pay, target.debt.rate!!)
            val (with, _) = simulate(target.now.kopecks, pay + cut.kopecks, target.debt.rate!!)
            if (now - with <= 0) return null
            val day = target.next?.date?.dayOfMonth ?: 10
            val start = today.yearMonth.plusMonths(1).dayClamped(day)
            val rule = Rule(0, target.debt.categoryId, cut, Schedule.MonthlyOnDay(day), start, RuleEnd.AfterCount(maxOf(1, with)), title = "Досрочно — вместо «$name»")
            Advice.Leak(id, cat, name, perMonth, count, days, cut, LeakGoal.LOAN, "«${target.name}» закроется", now, with, budget.addRule(rule))
        }
    }
}

