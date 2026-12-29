package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.CushionReason
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate

// «Путь» (этап 15б, доски «Путь v2 — маленькие шаги», «Ранги», «Главная с рангом», «Подушка»): ранги 0–10 по лестнице
// «Целей», шаги до следующего ранга (кубики по 1–2 месяца), победы и «старые задачи». Ранг хранится
// ([com.akenory.planovo.core.model.PathState]): взятая подушка его не снимает — появляется задача «вернуть подушку»,
// и пока она не закрыта, рост на паузе.

/** Ранги (набор названий «Люди», выбран 03.12): номер — индекс. */
object Ranks {
    const val MAX = 10

    val NAMES = listOf(
        "Новичок", "Хозяин бюджета", "Без долгов", "Под защитой", "Уверенный", "Обеспеченный",
        "Состоятельный", "Хозяин дома", "Работа для души", "Независимый", "Свободный",
    )

    /** Условие ранга — коротко, для списка рангов. Без сумм: ранги одни на всех, а доходы разные. */
    val CONDITIONS = listOf(
        "ведём бюджет",
        "подушка на полмесяца трат, без новых долгов",
        "закрыты потребкредиты и кредитки",
        "подушка на 3–6 месяцев трат",
        "копилки на отдых, 10 % — в накопления",
        "крупные вещи — без кредита",
        "машина — без кредита",
        "ипотека закрыта",
        "накопления дают половину расходов",
        "накопления покрывают все расходы",
        "накопления покрывают расходы и мечты",
    )

    fun name(rank: Int): String = NAMES[rank.coerceIn(0, MAX)]

    /** Подушка, которую ранг держит: от 1-го — первая норма, от 3-го — на 6 месяцев. Меньше — задача «вернуть подушку». */
    fun cushionNorm(rank: Int, norms: Norms = Norms.LEGACY): Money = when {
        rank >= 3 -> norms.three
        rank >= 1 -> norms.one
        else -> Money.ZERO
    }
}

/** На чём сейчас фокус: подушка, долги, подушка на 3–6 месяцев, дальше — накопления (их отмечают сами). */
enum class PathFocus { CUSHION, DEBTS, BIG_CUSHION, SAVINGS }

/** «Старая задача»: ранг остаётся, но пока её не закрыть, следующий не откроется. */
sealed interface PathTask {
    /** Подушка меньше нормы ранга: вернуть [need]. */
    data class ReturnCushion(val need: Money) : PathTask

    /** После «Без долгов» снова есть кредит: закрыть [names]. */
    data class CloseDebts(val names: List<String>, val left: Money) : PathTask
}

/**
 * Ближайшая задача на главной (04.12, Дмитрий): что делать сейчас и сколько уже сделано — [have] из [goal]
 * (у кредитов — шагами [stepNo] из [stepTotal]). [urgent] — «сначала это»; суммы словами пишет экран (их можно скрыть).
 */
data class NextTask(
    val kind: Kind,
    val have: Money = Money.ZERO,
    val goal: Money = Money.ZERO,
    /** До следующего шага подушки. */
    val stepLeft: Money? = null,
    val stepNo: Int? = null,
    val stepTotal: Int? = null,
    /** Ближайшая победа на отрезке кредитов. */
    val note: String? = null,
    /** Ранг, к которому ведёт шаг. */
    val rankName: String = "",
) {
    enum class Kind { RETURN_CUSHION, CLOSE_DEBTS, RETURN_TAKEN, CUSHION_STEP, DEBT_STEP }

    val urgent: Boolean get() = kind == Kind.RETURN_CUSHION || kind == Kind.CLOSE_DEBTS || kind == Kind.RETURN_TAKEN

    /** Сколько сделано, 0…1; null — без полосы. */
    val progress: Float?
        get() = when (kind) {
            Kind.CLOSE_DEBTS -> null
            Kind.DEBT_STEP -> if ((stepTotal ?: 0) == 0) 1f else ((stepNo ?: 1) - 1).toFloat() / stepTotal!!
            else -> if (goal.kopecks <= 0) 1f else (have.kopecks.toFloat() / goal.kopecks).coerceIn(0f, 1f)
        }
}

/** Победа: закрыт кредит, подушка сработала. [date] — когда (null — не знаем). */
data class Victory(val title: String, val date: LocalDate?)

/**
 * Шаги до следующего ранга: [done] из [total] кубиков по [size]; [left] — сколько осталось деньгами;
 * [nextWin] — ближайшая победа на этом отрезке («через 2 платежа: кредит на ремонт»).
 */
data class PathSteps(
    val done: Int,
    val total: Int,
    val size: Money,
    val left: Money,
    val nextWin: String? = null,
    /** Насколько заполнен текущий кубик (0…1). */
    val partial: Float = 0f,
    /** Откуда и докуда идут шаги: у подушки — суммы в подушке, у кредитов — сколько тела выплачено. */
    val start: Money = Money.ZERO,
    val end: Money = Money.ZERO,
    val debts: Boolean = false,
) {
    /** Цель каждого шага по порядку (последний — ровно [end]); для списка «Все шаги» (05.12, Дмитрий). */
    val targets: List<Money>
        get() = (1..total).map { i -> minOf(end, Money(start.kopecks + size.kopecks * i)) }

    val fraction: Float get() = if (total == 0) 1f else done.toFloat() / total

    /** До следующего кубика осталось. */
    val toNext: Money get() = if (done >= total) Money.ZERO else Money(maxOf(0L, (size.kopecks * (1f - partial)).toLong()))
}

/**
 * Путь семьи на сегодня. [rank] — достигнутый (хранится); [reached] — что дают условия сейчас (1–3 считаются сами);
 * [levelUp] — новый ранг, который пора отпраздновать (условия выполнены, а ранг ещё не записан, и пауз нет).
 * [cushion] — в подушке сейчас (последняя сверка ± движения после неё), [norm] — сколько держит ранг.
 */
data class PathView(
    val today: LocalDate,
    val rank: Int,
    val rankDate: LocalDate?,
    val reached: Int,
    val focus: PathFocus,
    val steps: PathSteps?,
    val tasks: List<PathTask>,
    val victories: List<Victory>,
    val cushion: Money,
    val norm: Money,
    val levelUp: Int?,
    val task: NextTask? = null,
    /** Нормы подушки и шага — для пояснения «откуда сумма» (подушка — от трат за квартал). */
    val norms: Norms = Norms.LEGACY,
    /** Норма подушки ранга выросла после его получения (траты выросли): пополнить на столько — последний шаг. */
    val topUp: Money? = null,
) {
    /** Шагов до следующего ранга вместе с пополнением подушки ([topUp]): на всех экранах одно число. */
    val stepsTotal: Int get() = (steps?.total ?: 0) + if (topUp != null) 1 else 0

    val name: String get() = Ranks.name(rank)
    val next: Int? get() = (rank + 1).takeIf { it <= Ranks.MAX }

    /** Рост на паузе: есть «старые задачи». */
    val paused: Boolean get() = tasks.isNotEmpty()

    /** «Ранг 1 из 10 · Хозяин бюджета». */
    val title: String get() = "Ранг $rank из ${Ranks.MAX} · $name"

    /** «до «Без долгов» — шаг 4 из 17» или пауза. */
    val stepLine: String?
        get() {
            val n = next ?: return null
            if (paused) return "Рост на паузе: сначала — " + when (val t = tasks.first()) {
                is PathTask.ReturnCushion -> "вернуть подушку"
                is PathTask.CloseDebts -> "закрыть новый кредит"
            }
            val s = steps ?: return "до «${Ranks.name(n)}»: ${Ranks.CONDITIONS[n]}"
            return "до «${Ranks.name(n)}» — шаг ${minOf(s.done + 1, s.total)} из ${s.total}"
        }
}

/** Сколько в подушке на конец дня [day]: последняя сверка и движения после неё (не раньше сверки). */
fun Budget.cushionOn(day: LocalDate): Money {
    val anchor = cushion.date
    val moved = cushionMoves.filter { (anchor == null || it.date > anchor) && it.date <= day }.sumOf { it.amount.kopecks }
    return maxOf(Money.ZERO, cushion.amount - Money(moved))
}

/** Путь на [today]. [goals] — уже посчитанные «Цели» (их долги и подушка). */
fun Budget.path(today: LocalDate, goals: Goals = goals(today)): PathView {
    val cushionNow = cushionOn(today)
    val loans = goals.debts.filter { it.debt.kind == DebtKind.LOAN || it.debt.kind == DebtKind.CARD }
    val openLoans = loans.filter { !it.closed }
    val noLoans = openLoans.isEmpty() && goals.suggestions.none { it.kind == DebtKind.LOAN }
    val norms = goals.norms
    val one = cushionNow >= norms.one
    val three = cushionNow >= norms.three
    val reached = when {
        one && noLoans && three -> 3
        one && noLoans -> 2
        one -> 1
        else -> 0
    }
    val rank = path.rank
    // Ранг держится по норме, с которой его получили (05.12, Дмитрий): выросли траты — паузы нет, а пополнение
    // подушки до новой нормы — последним шагом к следующему рангу ([topUp]); уменьшились — молча, запас лучше.
    val rankDate = path.rankDate
    val heldNorms = if (rankDate != null && rankDate < today && Norms.quarter(rankDate) != Norms.quarter(today)) this.norms(rankDate) else norms
    val norm = minOf(Ranks.cushionNorm(rank, heldNorms), Ranks.cushionNorm(rank, norms))
    val tasks = buildList {
        if (cushionNow < norm) add(PathTask.ReturnCushion(norm - cushionNow))
        if (rank >= 2 && openLoans.isNotEmpty()) add(PathTask.CloseDebts(openLoans.map { it.name }, Money(openLoans.sumOf { it.now.kopecks })))
    }
    val levelUp = if (tasks.isEmpty() && reached > rank) rank + 1 else null

    val target = maxOf(rank, if (levelUp != null) levelUp else rank) + 1
    val focus = when {
        target <= 1 -> PathFocus.CUSHION
        target == 2 -> PathFocus.DEBTS
        target == 3 -> PathFocus.BIG_CUSHION
        else -> PathFocus.SAVINGS
    }
    val steps = when (focus) {
        PathFocus.CUSHION -> cushionSteps(cushionNow, Money.ZERO, norms.one, cushionPace(today), norms.step)
        PathFocus.BIG_CUSHION -> cushionSteps(cushionNow, norms.one, norms.three, cushionPace(today), norms.step)
        PathFocus.DEBTS -> debtSteps(loans, today)
        PathFocus.SAVINGS -> null
    }

    val victories = buildList {
        goals.debts.filter { it.closed }.forEach { add(Victory("Закрыт «${it.name}»", it.payoff ?: it.lastPayment)) }
        cushionMoves.filter { it.taken && it.reason != null && it.reason != CushionReason.WANT && it.date <= today }
            .forEach { add(Victory("Подушка сработала: обошлись без кредита", it.date)) }
        if (rank > 0) add(Victory("Ранг «${Ranks.name(rank)}»", path.rankDate))
    }.sortedByDescending { it.date }

    // Норма подушки ранга выросла после его получения: пополнить — последний шаг к следующему.
    val current = Ranks.cushionNorm(rank, norms)
    val topUp = (current - cushionNow).takeIf { rank >= 1 && tasks.isEmpty() && it > Money.ZERO && focus != PathFocus.BIG_CUSHION }
    val task = nextTask(today, tasks, steps, focus, cushionNow, norms, target, topUp)
    return PathView(today, rank, path.rankDate, reached, focus, steps, tasks, victories, cushionNow, norm, levelUp, task, norms, topUp)
}

/**
 * Ближайшая задача: сначала «старые задачи» ранга; потом — вернуть взятое из подушки (за полгода, если ещё не
 * вернули); потом — следующий шаг к рангу (подушка или кредиты).
 */
private fun Budget.nextTask(
    today: LocalDate,
    tasks: List<PathTask>,
    steps: PathSteps?,
    focus: PathFocus,
    cushionNow: Money,
    norms: Norms,
    target: Int,
    topUp: Money? = null,
): NextTask? {
    when (val t = tasks.firstOrNull()) {
        is PathTask.ReturnCushion -> return NextTask(NextTask.Kind.RETURN_CUSHION, have = cushionNow, goal = cushionNow + t.need)
        is PathTask.CloseDebts -> return NextTask(NextTask.Kind.CLOSE_DEBTS, goal = t.left, note = t.names.joinToString(", "))
        null -> Unit
    }
    // Взяли из подушки (не «хочу купить») и ещё не вернули — это первая задача.
    val taken = cushionMoves.filter { it.taken && it.reason != CushionReason.WANT && it.date <= today && it.date > today.plusDays(-183) }
        .maxByOrNull { it.date }
    if (taken != null) {
        val before = cushionOn(taken.date.plusDays(-1))
        if (cushionNow < before) {
            val back = cushionNow - (before - taken.amount)
            return NextTask(NextTask.Kind.RETURN_TAKEN, have = if (back < Money.ZERO) Money.ZERO else back, goal = taken.amount)
        }
    }
    val rankName = Ranks.name(target.coerceAtMost(Ranks.MAX))
    // Шаги пройдены (или их нет), а норма подушки выросла — последний шаг: пополнить подушку.
    if (topUp != null && (steps == null || steps.done >= steps.total)) {
        return NextTask(NextTask.Kind.CUSHION_STEP, have = cushionNow, goal = cushionNow + topUp, stepLeft = topUp, rankName = rankName)
    }
    val s = steps ?: return null
    return when (focus) {
        PathFocus.CUSHION, PathFocus.BIG_CUSHION -> NextTask(
            NextTask.Kind.CUSHION_STEP,
            have = cushionNow,
            goal = if (focus == PathFocus.CUSHION) norms.one else norms.three,
            stepLeft = s.toNext.takeIf { it > Money.ZERO },
            rankName = rankName,
        )
        PathFocus.DEBTS -> NextTask(
            NextTask.Kind.DEBT_STEP,
            stepNo = minOf(s.done + 1, s.total),
            // Вместе с пополнением подушки — то же число шагов, что на «Пути».
            stepTotal = s.total + if (topUp != null) 1 else 0,
            note = s.nextWin,
            rankName = rankName,
        )
        PathFocus.SAVINGS -> null
    }
}

/** Сколько в месяц уходит в подушку по плану (возврат или пополнение за ближайшие 90 дней). */
private fun Budget.cushionPace(today: LocalDate): Money {
    val until = today.plusDays(90)
    val put = -cushionMoves.filter { !it.taken && it.date > today && it.date <= until }.sumOf { it.amount.kopecks }
    return Money(put / 3)
}

/** Размер кубика: темп в месяц, округлённый до 10, 50 или 100 тыс.; без темпа — [fallback]. */
internal fun stepSize(pace: Money, fallback: Money): Money {
    val p = pace.kopecks
    if (p <= 0) return fallback
    val sizes = listOf(10_000L, 50_000L, 100_000L).map { it * 100 }
    return Money(sizes.firstOrNull { it >= p } ?: sizes.last())
}

private fun cushionSteps(now: Money, from: Money, to: Money, pace: Money, fallback: Money): PathSteps {
    val span = (to - from).kopecks
    var size = stepSize(pace, fallback).kopecks
    if (span < size * 2) size = Money.rub(10_000).kopecks
    val total = ((span + size - 1) / size).toInt().coerceAtLeast(1)
    val passed = (now - from).kopecks.coerceIn(0, span)
    val done = (passed / size).toInt()
    val partial = if (done >= total) 0f else (passed % size).toFloat() / size
    return PathSteps(done, total, Money(size), maxOf(Money.ZERO, to - now), partial = partial, start = from, end = to)
}

private fun debtSteps(loans: List<DebtPlan>, today: LocalDate): PathSteps? {
    if (loans.isEmpty()) return null
    val start = loans.sumOf { maxOf(it.debt.startBalance, it.now).kopecks }
    val left = loans.sumOf { it.now.kopecks }
    // Темп — сколько тела уходит в месяц: платежи ближайших 30 дней по открытым кредитам.
    val month = today.plusDays(30)
    val pace = loans.filter { !it.closed }.sumOf { p -> p.points.filter { it.date > today && it.date <= month }.size * (p.next?.amount?.kopecks ?: 0L) }
    var size = stepSize(Money(pace), Money.rub(100_000)).kopecks
    if (start < size * 2) size = Money.rub(10_000).kopecks
    val total = ((start + size - 1) / size).toInt().coerceAtLeast(1)
    val done = ((start - left) / size).toInt().coerceIn(0, total)
    val partial = if (done >= total) 0f else ((start - left).coerceAtLeast(0) % size).toFloat() / size
    val soonest = loans.filter { !it.closed && it.payoff != null }.minByOrNull { it.payoff!! }
    val win = soonest?.let { p ->
        val n = p.points.count { it.date > today && it.date <= p.payoff!! }
        if (n <= 0) null else "через ${Words.payments(n)}: ${p.name}"
    }
    return PathSteps(done, total, Money(size), Money(left), win, partial, start = Money.ZERO, end = Money(start), debts = true)
}

/**
 * Шагов за месяц (этап 21, рейтинг «Шаги за месяц»): сколько кубиков закрыто с 1-го числа. Сменился ранг или
 * фокус — все шаги нового отрезка считаются шагами месяца. Оценка: путь на 1-е считается по тем же данным.
 */
fun Budget.monthSteps(today: LocalDate): Int {
    val now = path(today)
    val first = LocalDate(today.year, today.monthNumber, 1)
    val done = now.steps?.done ?: 0
    if (first >= today) return 0
    val then = path(first)
    if (then.focus != now.focus) return done
    return maxOf(0, done - (then.steps?.done ?: 0))
}
