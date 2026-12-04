package com.akenory.planovo.core.model

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calendar.WorkCalendar
import com.akenory.planovo.core.daysInMonth
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

// Сущности ТЗ 4.1. Суммы операций — положительные числа; доход это или расход,
// определяет раздел категории. Отрицательная сумма в расходной категории — возврат.

/** Тип раздела: доход прибавляется к остатку, расход вычитается. */
enum class SectionKind { INCOME, EXPENSE }

/** Раздел: «Доходы», «Кредиты и ипотеки», «Обязательные», «Повседневные», «Разовые покупки». */
data class Section(
    val id: Long,
    val name: String,
    val kind: SectionKind,
    val order: Int = 0,
)

/** Категория (статья) или подкатегория — если задан [parentId]. */
data class Category(
    val id: Long,
    val sectionId: Long,
    val name: String,
    val parentId: Long? = null,
    val icon: String? = null,
    val color: Long? = null,
    val order: Int = 0,
    val archived: Boolean = false,
)

/** План — ожидаемая операция, факт — подтверждённая, пропущено — не будет. */
enum class OpStatus { PLAN, FACT, SKIPPED }

/** Расписание регулярной операции (ТЗ 4.2). */
sealed interface Schedule {
    /** Каждый месяц в число [day]; нет такого числа — последний день месяца. */
    data class MonthlyOnDay(val day: Int) : Schedule {
        init {
            require(day in 1..31) { "Число месяца должно быть от 1 до 31, а не $day" }
        }
    }

    /** В последний день месяца. */
    data object LastDayOfMonth : Schedule

    /** По дням недели: один или несколько. */
    data class Weekly(val days: Set<DayOfWeek>) : Schedule {
        init {
            require(days.isNotEmpty()) { "Нужен хотя бы один день недели" }
        }
    }

    /** Каждый день. */
    data object Daily : Schedule

    /** Каждые [n] дней, отсчёт от даты начала. */
    data class EveryNDays(val n: Int) : Schedule {
        init {
            require(n >= 1) { "Интервал должен быть не меньше 1 дня" }
        }
    }

    /** Раз в год [day].[month]; 29.02 в невисокосный год — 28.02. */
    data class Yearly(val month: Int, val day: Int) : Schedule {
        init {
            require(month in 1..12) { "Нет месяца с номером $month" }
            require(day in 1..daysInMonth(2000, month)) { "В месяце $month нет числа $day" }
        }
    }
}

/** Конец регулярной операции: без конца, в дату или после N раз. */
sealed interface RuleEnd {
    data object Never : RuleEnd
    data class OnDate(val date: LocalDate) : RuleEnd
    data class AfterCount(val count: Int) : RuleEnd {
        init {
            require(count >= 1) { "Число раз должно быть не меньше 1" }
        }
    }
}

/** Что делать, если дата выпала на выходной или праздник. */
enum class WeekendShift {
    NONE,

    /** На предыдущий рабочий день («на пятницу»). */
    PREVIOUS_WORKDAY,

    /** На следующий рабочий день («на понедельник»). */
    NEXT_WORKDAY,
}

/** Регулярная операция: шаблон, который сам расставляет вхождения по датам. */
data class Rule(
    val id: Long,
    val categoryId: Long,
    val amount: Money,
    val schedule: Schedule,
    val start: LocalDate,
    val end: RuleEnd = RuleEnd.Never,
    /** Последний раз другой суммой (как последний платёж по кредиту). */
    val lastAmount: Money? = null,
    val weekendShift: WeekendShift = WeekendShift.NONE,
    val title: String = "",
    val note: String = "",
    /**
     * Запас (04.12): деньги, отложенные на непредвиденное. В прогнозе — на сегодня и вперёд; прошедший день без
     * отметки «прошло» исчезает сам (не потратили — деньги остались). Сами траты — разовыми, своей суммой.
     */
    val reserve: Boolean = false,
) {
    init {
        val e = end
        if (e is RuleEnd.OnDate) require(e.date >= start) { "Конец правила раньше начала" }
    }
}

/**
 * Исключение вхождения (ТЗ 4.1): одно конкретное вхождение правила поменяли или отметили.
 * Ключ — правило и номинальная дата вхождения по расписанию (до сдвига с выходных).
 */
data class OccurrenceEdit(
    val ruleId: Long,
    val originalDate: LocalDate,
    val newDate: LocalDate? = null,
    val newAmount: Money? = null,
    val status: OpStatus = OpStatus.PLAN,
    val note: String? = null,
)

/** Разовая операция. */
data class OneOff(
    val id: Long,
    val date: LocalDate,
    val amount: Money,
    val categoryId: Long,
    val status: OpStatus = OpStatus.PLAN,
    /** Сумма, как её планировали; null — операцию не планировали (трата «по факту»). */
    val plannedAmount: Money? = null,
    val note: String = "",
    val purchaseId: Long? = null,
)

enum class PurchaseStatus { WANT, PLANNED, BOUGHT, CANCELLED }

/**
 * Покупка с приоритетом 1 (обязательно) … 4 (мечта).
 * «В плане» и «Куплено» — это разовая операция с [OneOff.purchaseId]; в расчёт входит именно она.
 */
data class Purchase(
    val id: Long,
    val title: String,
    val amount: Money,
    val categoryId: Long,
    val priority: Int = 3,
    val status: PurchaseStatus = PurchaseStatus.WANT,
    val desiredDate: LocalDate? = null,
    val note: String = "",
) {
    init {
        require(priority in 1..4) { "Приоритет покупки — от 1 до 4" }
    }
}

/** Корректировка счёта: реальная сумма против расчётной; в расчёт идёт разница. */
data class Adjustment(
    val id: Long,
    val date: LocalDate,
    val actual: Money,
    val calculated: Money,
    val note: String = "",
) {
    val difference: Money get() = actual - calculated
}

/**
 * Заработок человека — только для наглядности, на остаток не влияет.
 * Рабочие дни — по производственному календарю ([productionCalendar], как у Марины)
 * или по дням недели [workdays] (как у Димы: все, кроме понедельника).
 * [monthly] — заработок по месяцам; для месяца без записи берётся последняя более ранняя.
 */
data class Earner(
    val id: Long,
    val name: String,
    val workdays: Set<DayOfWeek>,
    val productionCalendar: Boolean = false,
    val monthly: Map<YearMonth, Money> = emptyMap(),
    val dailyFacts: Map<LocalDate, Money> = emptyMap(),
)

/**
 * День производственного календаря: праздник или перенесённый выходной ([workday] = false)
 * либо рабочий выходной — суббота, ставшая рабочей из-за переноса ([workday] = true).
 */
data class CalendarDay(val date: LocalDate, val name: String, val workday: Boolean = false)

data class Settings(
    val horizonMonths: Int = 24,
    val minimum: Money = Money.ZERO,
    /** Порог крупной операции (ТЗ 5.1: «Ближайшие 7 дней» — от 5 000 ₽). */
    val largeOperation: Money = Money.rub(5_000),
)

/**
 * Вид долга на экране «Цели»: потребкредиты закрываются к уровню 2, ипотеки — к уровню 7, долги родным — отдельно.
 * [CARD] — кредитка (этап 17): её долг уже внутри «на картах», платежа в плане нет; нужна для переплаты, советов
 * и ранга «Без долгов».
 */
enum class DebtKind { LOAN, MORTGAGE, FAMILY, CARD }

/**
 * Долг (экран «Цели», 0.12): кредит, рассрочка, ипотека или долг родным. Платежи по нему — операции статьи
 * [categoryId] (обычно в разделе «Кредиты и ипотеки»): по ним ядро считает остаток вперёд и месяц закрытия.
 * [balance] — остаток по банку (сумма для полного погашения) на конец дня [date]: последняя сверка.
 * [startBalance] и [startDate] — первая сверка: от неё считается «погашено». [rate] — годовая ставка
 * в сотых долях процента (27,9 % — 2790); null — не указана, проценты не считаются (рассрочка, долг родным).
 */
data class Debt(
    val id: Long,
    val categoryId: Long,
    val balance: Money,
    val date: LocalDate,
    val rate: Int? = null,
    val kind: DebtKind = DebtKind.LOAN,
    val startBalance: Money = balance,
    val startDate: LocalDate = date,
    /** Договор (этап 17, по желанию): сумма кредита, дата выдачи, срок в месяцах, платёж по банку. */
    val amount: Money? = null,
    val issued: LocalDate? = null,
    val months: Int? = null,
    val payment: Money? = null,
) {
    init {
        require(!balance.isNegative && !startBalance.isNegative) { "Остаток долга не бывает меньше нуля" }
        require(months == null || months in 1..600) { "Срок кредита — от 1 до 600 месяцев" }
        require(rate == null || rate in 0..MAX_RATE) { "Ставка — от 0 до 100 %" }
    }

    companion object {
        /** 100 % годовых — больше не бывает даже у микрозаймов, это опечатка. */
        const val MAX_RATE = 10_000
    }
}

/**
 * Подушка безопасности (экран «Цели»): деньги вне счёта Planovo — конверт, вклад. Сколько в ней на день [date];
 * null — ещё не вписывали. На остаток не влияет.
 */
data class Cushion(val amount: Money = Money.ZERO, val date: LocalDate? = null) {
    init {
        require(!amount.isNegative) { "Подушка не бывает меньше нуля" }
    }
}

/** Зачем взяли из подушки (этап 15б): первые четыре — сразу; «хочу купить» — после охлаждения. */
enum class CushionReason { HEALTH, BREAKDOWN, ESSENTIAL, INCOME, WANT }

/**
 * Движение подушки (этап 15б): [amount] больше нуля — взяли (деньги пришли на карты), меньше — положили в подушку
 * (возврат или пополнение). На «на картах» влияет, в доходы и расходы отчётов не входит. Дата позже сегодня — план
 * (возврат по темпу). [reason] — только у «взяли».
 */
data class CushionMove(
    val id: Long,
    val date: LocalDate,
    val amount: Money,
    val reason: CushionReason? = null,
    val note: String = "",
) {
    init {
        require(amount != Money.ZERO) { "Движение подушки — не ноль" }
    }

    val taken: Boolean get() = amount > Money.ZERO
}

/**
 * Путь семьи (этап 15б): достигнутый ранг 0–10 и когда; хранится, а не вычисляется — взятая подушка его не снимает.
 * [coolingDays] — «подумать» перед «хочу купить» из подушки (общий для семьи, по умолчанию 7 дней).
 */
data class PathState(
    val rank: Int = 0,
    val rankDate: LocalDate? = null,
    val coolingDays: Int = DEFAULT_COOLING,
    /** Свои суммы подушки (этап 20): первая ступень и «на 3–6 месяцев»; null — по расчёту от трат. Не ниже расчётных. */
    val cushionOne: Money? = null,
    val cushionThree: Money? = null,
) {
    init {
        require(rank in 0..10) { "Ранг — от 0 до 10" }
        require(coolingDays in 0..90) { "Срок на подумать — от 0 до 90 дней" }
        require(cushionOne?.isNegative != true && cushionThree?.isNegative != true) { "Сумма подушки не бывает меньше нуля" }
    }

    companion object {
        const val DEFAULT_COOLING = 7
    }
}

/** Общий счёт: остаток [startBalance] на конец дня [startDate] и лимиты кредиток одной суммой. */
data class Account(
    val startDate: LocalDate,
    val startBalance: Money,
    val creditLimit: Money = Money.ZERO,
)

/** Все данные бюджета, из которых ядро строит прогноз. */
data class Budget(
    val account: Account,
    val sections: List<Section>,
    val categories: List<Category>,
    val rules: List<Rule> = emptyList(),
    val edits: List<OccurrenceEdit> = emptyList(),
    val oneOffs: List<OneOff> = emptyList(),
    val purchases: List<Purchase> = emptyList(),
    val adjustments: List<Adjustment> = emptyList(),
    val earners: List<Earner> = emptyList(),
    /** Производственный календарь (праздники и переносы); пусто — выходные только сб и вс. */
    val calendar: List<CalendarDay> = emptyList(),
    val settings: Settings = Settings(),
    /** Долги для экрана «Цели»: не больше одного на статью. */
    val debts: List<Debt> = emptyList(),
    val cushion: Cushion = Cushion(),
    /** Движения подушки (этап 15б). */
    val cushionMoves: List<CushionMove> = emptyList(),
    /** Ранг семьи и срок «подумать» (этап 15б). */
    val path: PathState = PathState(),
) {
    private val sectionById by lazy { sections.associateBy { it.id } }
    private val categoryById by lazy { categories.associateBy { it.id } }

    val workCalendar: WorkCalendar by lazy { WorkCalendar(calendar) }

    fun category(id: Long): Category =
        categoryById[id] ?: throw IllegalArgumentException("Нет категории с id=$id")

    fun section(id: Long): Section =
        sectionById[id] ?: throw IllegalArgumentException("Нет раздела с id=$id")

    fun sectionOf(categoryId: Long): Section = section(category(categoryId).sectionId)

    fun kindOf(categoryId: Long): SectionKind = sectionOf(categoryId).kind
}
