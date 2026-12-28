package com.akenory.planovo.core.calc

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.sumOfMoney
import kotlinx.datetime.LocalDate

// Главная (ТЗ 5.1) и общие для экранов правила: зона остатка, порядок операций в дне,
// сворачивание длинного дня, ближайшие крупные платежи.

/** Зона остатка (ТЗ 7): от неё зависит цвет суммы. */
enum class Zone {
    /** Не ниже минимума — зелёный. */
    OK,

    /** Ниже минимума (обычно — ниже нуля): живём в долг по кредиткам — оранжевый. */
    BELOW_MINIMUM,

    /** Ниже «минус лимит кредиток»: денег нет даже в долг — красный. */
    BELOW_LIMIT,
}

fun Budget.zoneOf(balance: Money): Zone = when {
    balance < -account.creditLimit -> Zone.BELOW_LIMIT
    balance < settings.minimum -> Zone.BELOW_MINIMUM
    else -> Zone.OK
}

/** Сколько дней от [this] до [other] (отрицательное — [other] раньше). */
fun LocalDate.daysUntil(other: LocalDate): Int = other.epochDay - epochDay

/**
 * Порядок операций внутри дня: доходы и расходы по порядку разделов и статей, внутри статьи —
 * крупные выше; корректировки счёта — в конце.
 */
fun Budget.dayOrder(): Comparator<Operation> = compareBy<Operation>(
    { if (it.categoryId == null) 1 else 0 },
    { op -> op.categoryId?.let { sectionOf(it).order } ?: 0 },
    { op -> op.categoryId?.let { sectionOf(it).id } ?: 0L },
    { op -> op.categoryId?.let { category(it).order } ?: 0 },
    { op -> op.categoryId ?: 0L },
    { op -> -op.amount.kopecks },
    { it.source.ordinal },
    { it.sourceId },
)

/**
 * Операции дня [date] в порядке для экрана. Пропущенных и удалённых «только этот раз» здесь нет (решение 04.12):
 * трата либо есть, либо её нет — зачёркнутых строк в ленте не держим. Вернуть такой раз — в «Плане». Израсходованного
 * бюджета (этап 25) тоже нет: видны сами покупки.
 */
fun Forecast.dayOperations(date: LocalDate): List<Operation> =
    operationsOn(date).filter { it.status != OpStatus.SKIPPED && !it.isUsedUp }.sortedWith(budget.dayOrder())

/** Длинный день, свёрнутый для ленты: [visible] видны, [hidden] — строкой «ещё 3 · −1 574». */
data class CollapsedDay(val visible: List<Operation>, val hidden: List<Operation>) {
    val isCollapsed: Boolean get() = hidden.isNotEmpty()

    /** Сколько свёрнутые операции меняют остаток (пропущенные — 0). */
    val hiddenEffect: Money get() = hidden.sumOfMoney { it.effect }
}

/**
 * Сворачивание дня (ТЗ 5.2): до [limit] операций видны все; если больше — видны крупные
 * (сумма от [large]), но не меньше [minVisible] самых больших; остальные свёрнуты.
 * Свернуть ровно одну операцию смысла нет — тогда видны все. Порядок дня сохраняется.
 */
fun collapseDay(ops: List<Operation>, large: Money, limit: Int = 4, minVisible: Int = 3): CollapsedDay {
    if (ops.size <= limit) return CollapsedDay(ops, emptyList())
    val keep = BooleanArray(ops.size) { ops[it].amount.abs() >= large }
    var count = keep.count { it }
    if (count < minVisible) {
        ops.indices.filter { !keep[it] }
            .sortedByDescending { ops[it].amount.abs().kopecks }
            .take(minVisible - count)
            .forEach { keep[it] = true; count++ }
    }
    if (ops.size - count <= 1) return CollapsedDay(ops, emptyList())
    return CollapsedDay(ops.filterIndexed { i, _ -> keep[i] }, ops.filterIndexed { i, _ -> !keep[i] })
}

/** Строка «Ближайшие дни»: крупные операции одного раздела в один день — вместе. */
data class UpcomingLine(val date: LocalDate, val sectionId: Long, val operations: List<Operation>) {
    val effect: Money get() = operations.sumOfMoney { it.effect }

    /** Если операция одна — она сама (строка показывает её статью). */
    val single: Operation? get() = operations.singleOrNull()
}

/**
 * Ближайшие [days] дней после [from] (ТЗ 5.1): только крупные операции (от порога в настройках),
 * без пропущенных и корректировок; платежи одного раздела в один день — одной строкой.
 */
fun Forecast.upcoming(days: Int = 7, from: LocalDate = today): List<UpcomingLine> {
    val large = budget.settings.largeOperation
    val result = ArrayList<UpcomingLine>()
    for (i in 1..days) {
        val date = from.plusDays(i)
        if (date !in this) break
        dayOperations(date)
            .filter { it.categoryId != null && it.status != OpStatus.SKIPPED && it.amount.abs() >= large }
            .groupBy { budget.sectionOf(it.categoryId!!).id }
            .forEach { (sectionId, ops) -> result += UpcomingLine(date, sectionId, ops) }
    }
    return result
}

/** Последняя сверка с банком: корректировка счёта или сумма на старте. */
data class LastCheck(val date: LocalDate, val isAdjustment: Boolean, val daysAgo: Int)

/** Дно с подробностями (ТЗ 5.1): сколько дней до него и на сколько оно ниже лимитов кредиток. */
data class BottomInfo(val point: BalancePoint, val daysUntil: Int, val belowLimitBy: Money?)

/** Всё для главной одним снимком. */
data class Home(
    val today: LocalDate,
    /** Сколько на картах сейчас ([onCards]); null — сегодня раньше даты старта. */
    val balance: Money?,
    val lastCheck: LastCheck,
    val bottom: BottomInfo?,
    val extra: ExtraSpending?,
    val todayOperations: List<Operation>,
    /** Ждёт ответа: прошло после последней сверки, но не отмечено. */
    val waiting: UncheckedList,
    /** «Не проверено»: было до последней сверки — остаток уже верен, ответы нужны только отчётам. */
    val unverified: UncheckedList,
    val upcoming: List<UpcomingLine>,
    /** Заработано сегодня; null — заработок не ведётся. */
    val earnings: DayEarnings?,
    /** Сумма на день (этап 15а); null — нет раздела повседневных трат. */
    val daily: DailyAllowance? = null,
    /** Лучше или хуже, чем месяц назад (этап 15а); null — месяц назад расчёта не было. */
    val change: MonthChange? = null,
    /** Трудный день впереди (вместо «дна», этап 15а); null — остаток нигде не ниже минимума. */
    val hardDay: HardDay? = null,
    /** Итоги прошлого месяца — карточка 1–3 числа (этап 15а). */
    val results: MonthResults? = null,
    /** Перерыв в записях (этап 25): вместо горы неотмеченного — «Начать с сегодня». */
    val pause: Pause? = null,
    /** Ближайший день с платежами (этап 25). */
    val next: PaymentDay? = null,
)

/** Главная на сегодня; [goals] — «Цели» на сегодня: с ними «лучше, чем месяц назад» и итоги месяца видят долги. */
fun Forecast.home(upcomingDays: Int = 7, goals: Goals? = null): Home {
    val lastCheck = lastCheck()
    val bottom = bottom()?.let { p ->
        val limit = -budget.account.creditLimit
        BottomInfo(p, today.daysUntil(p.date), if (p.balance < limit) limit - p.balance else null)
    }
    return Home(
        today = today,
        balance = onCards(),
        lastCheck = lastCheck,
        bottom = bottom,
        extra = extraSpending(),
        todayOperations = dayOperations(today),
        waiting = waiting(),
        unverified = unverified(),
        upcoming = upcoming(upcomingDays),
        earnings = if (budget.earners.isEmpty()) null else earningsOn(today),
        daily = dailyAllowance(),
        change = monthChange(goals),
        hardDay = hardDay(),
        results = monthResultsCard(goals),
        pause = pause(),
        next = nextPayments(),
    )
}
