package com.akenory.planovo.core.text

import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calc.daysUntil
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

/**
 * Даты и числа словами по-русски (ТЗ 6: «Сегодня», «завтра», «вт 14 окт» — в списках,
 * полностью 14.10.2026 — в карточках). Без java.*, чтобы работало и на iOS.
 */
object Words {
    private val MONTHS = listOf(
        "январь", "февраль", "март", "апрель", "май", "июнь",
        "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь",
    )
    private val MONTHS_GENITIVE = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря",
    )
    private val MONTHS_SHORT = listOf(
        "янв", "фев", "мар", "апр", "мая", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек",
    )

    private val MONTHS_AXIS = listOf(
        "янв", "фев", "мар", "апр", "май", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек",
    )

    private val MONTHS_PREPOSITIONAL = listOf(
        "январе", "феврале", "марте", "апреле", "мае", "июне",
        "июле", "августе", "сентябре", "октябре", "ноябре", "декабре",
    )

    /** «ноября» — месяц [month] (1–12) в родительном падеже: «к концу ноября». */
    fun monthGenitive(month: Int): String = MONTHS_GENITIVE[month - 1]

    /** «ноябрь» — название месяца [month] (1–12) строчными, без года. */
    fun monthName(month: Int): String = MONTHS[month - 1]

    /** «в декабре», «в декабре и январе», «в октябре, ноябре и декабре» — без года. */
    fun inMonths(months: List<YearMonth>): String {
        val names = months.map { MONTHS_PREPOSITIONAL[it.month - 1] }
        return "в " + if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " и " + names.last()
    }

    /** «в декабре 2027». */
    fun inMonth(m: YearMonth): String = "в ${MONTHS_PREPOSITIONAL[m.month - 1]} ${m.year}"

    /** «апрель 2028» — месяц строчными, для середины фразы. */
    fun monthLower(m: YearMonth): String = MONTHS[m.month - 1] + " ${m.year}"

    /** «с октября 2026». */
    fun fromMonth(m: YearMonth): String = "с ${MONTHS_GENITIVE[m.month - 1]} ${m.year}"

    /** Отрезок месяцев: «октябрь 2026», «окт – дек 2026», «дек 2026 – фев 2027»; без конца — «с октября 2026». */
    fun monthRange(from: YearMonth, to: YearMonth?): String = when {
        to == null -> fromMonth(from)
        to == from -> MONTHS[from.month - 1] + " ${from.year}"
        to.year == from.year -> "${MONTHS_AXIS[from.month - 1]} – ${MONTHS_AXIS[to.month - 1]} ${to.year}"
        else -> "${MONTHS_AXIS[from.month - 1]} ${from.year} – ${MONTHS_AXIS[to.month - 1]} ${to.year}"
    }

    /** Месяц на оси графика: «окт», «май». */
    fun monthAxis(month: Int): String = MONTHS_AXIS[month - 1]

    /** Понедельник первым, как в российском календаре. */
    val WEEKDAYS_SHORT = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")
    private val WEEKDAYS = listOf("понедельник", "вторник", "среда", "четверг", "пятница", "суббота", "воскресенье")
    private val WEEKDAYS_DATIVE = listOf("понедельникам", "вторникам", "средам", "четвергам", "пятницам", "субботам", "воскресеньям")

    private fun two(n: Int) = n.toString().padStart(2, '0')

    /** 1 → «день», 3 → «дня», 5 → «дней». */
    fun plural(n: Int, one: String, few: String, many: String): String {
        val a = if (n < 0) -n else n
        val last2 = a % 100
        val last = a % 10
        return when {
            last2 in 11..14 -> many
            last == 1 -> one
            last in 2..4 -> few
            else -> many
        }
    }

    fun days(n: Int): String = "$n ${plural(n, "день", "дня", "дней")}"

    fun weekdayShort(d: DayOfWeek): String = WEEKDAYS_SHORT[d.isoDayNumber - 1]

    fun weekday(d: DayOfWeek): String = WEEKDAYS[d.isoDayNumber - 1]

    /** Для карточки дня: «четверг, 8 октября 2026». */
    fun fullDate(d: LocalDate): String = "${weekday(d.dayOfWeek)}, ${dayMonth(d, withYear = true)}"

    /** «Октябрь 2026». */
    fun month(m: YearMonth): String = MONTHS[m.month - 1].replaceFirstChar { it.uppercaseChar() } + " ${m.year}"

    /** «08.10.2026». */
    fun date(d: LocalDate): String = "${two(d.dayOfMonth)}.${two(d.monthNumber)}.${d.year}"

    /** «08.10». */
    fun short(d: LocalDate): String = "${two(d.dayOfMonth)}.${two(d.monthNumber)}"

    /** «8 октября», с годом — «8 октября 2027». */
    fun dayMonth(d: LocalDate, withYear: Boolean = false): String =
        "${d.dayOfMonth} ${MONTHS_GENITIVE[d.monthNumber - 1]}" + if (withYear) " ${d.year}" else ""

    /** Дни с [from] по [to]: «1–27 декабря», «28 ноября – 4 декабря»; один день — «14 октября». */
    fun period(from: LocalDate, to: LocalDate): String = when {
        from == to -> dayMonth(from)
        from.year == to.year && from.monthNumber == to.monthNumber -> "${from.dayOfMonth}–${dayMonth(to)}"
        else -> "${dayMonth(from)} – ${dayMonth(to)}"
    }

    /** «вт 14 окт»; другой год, чем [today], — «вт 14 окт 2027». */
    fun weekdayDate(d: LocalDate, today: LocalDate? = null): String {
        val base = "${weekdayShort(d.dayOfWeek)} ${d.dayOfMonth} ${MONTHS_SHORT[d.monthNumber - 1]}"
        return if (today != null && d.year != today.year) "$base ${d.year}" else base
    }

    /** «сегодня», «завтра», «вчера», иначе «вт 14 окт». */
    fun relativeDay(d: LocalDate, today: LocalDate): String = when (today.daysUntil(d)) {
        0 -> "сегодня"
        1 -> "завтра"
        -1 -> "вчера"
        else -> weekdayDate(d, today)
    }

    /** «сегодня», «вчера», «3 дня назад». */
    fun daysAgo(n: Int): String = when (n) {
        0 -> "сегодня"
        1 -> "вчера"
        else -> "${days(n)} назад"
    }

    /** «сегодня», «завтра», «через 5 дней». */
    fun inDays(n: Int): String = when (n) {
        0 -> "сегодня"
        1 -> "завтра"
        else -> "через ${days(n)}"
    }

    /** «3 платежа», «5 платежей». */
    fun payments(n: Int): String = "$n ${plural(n, "платёж", "платежа", "платежей")}"

    /** «2 поступления», «5 поступлений». */
    fun incomes(n: Int): String = "$n ${plural(n, "поступление", "поступления", "поступлений")}"

    /** «3 операции», «5 операций». */
    fun operations(n: Int): String = "$n ${plural(n, "операция", "операции", "операций")}"

    /** Названия одной строкой: до трёх — все («Ипотека, Квартплата и Интернет»), больше — два первых и «и ещё 12». */
    fun names(all: List<String>): String {
        val names = all.distinct()
        return when {
            names.size == 1 -> names[0] + if (all.size > 1) " (${all.size})" else ""
            names.size <= 3 && names.size == all.size -> names.dropLast(1).joinToString(", ") + " и " + names.last()
            else -> names.take(2).let { shown -> shown.joinToString(", ") + " и ещё ${all.size - all.count { it in shown }}" }
                .removeSuffix(" и ещё 0")
        }
    }

    /** «3 раза», «5 раз». */
    fun times(n: Int): String = "$n ${plural(n, "раз", "раза", "раз")}"

    /**
     * Расписание словами (ТЗ 5.3, 5.4): «каждое 10-е», «по субботам», «пн–сб», «раз в 45 дней»,
     * «каждый год 10 ноября»; конец — «, до 08.02.2028» или «, 42 раза».
     */
    fun schedule(rule: Rule): String {
        val base = when (val s = rule.schedule) {
            is Schedule.MonthlyOnDay -> "каждое ${s.day}-е"
            Schedule.LastDayOfMonth -> "в последний день месяца"
            Schedule.Daily -> "каждый день"
            is Schedule.EveryNDays -> if (s.n == 1) "каждый день" else "раз в ${days(s.n)}"
            is Schedule.Yearly -> "каждый год ${s.day} ${MONTHS_GENITIVE[s.month - 1]}"
            is Schedule.Weekly -> weekly(s.days.map { it.isoDayNumber }.sorted())
        }
        val end = when (val e = rule.end) {
            RuleEnd.Never -> ""
            is RuleEnd.OnDate -> ", до ${date(e.date)}"
            is RuleEnd.AfterCount -> ", ${times(e.count)}"
        }
        return base + end
    }

    /** Рабочие дни человека: «каждый день», «вт–вс», «пн, ср, пт». */
    fun weekdays(days: Set<DayOfWeek>): String = if (days.isEmpty()) "нет" else weekly(days.map { it.isoDayNumber }.sorted())

    /** Дни недели 1–7: «каждый день», «по субботам», «пн–сб», «пн, ср, пт». */
    private fun weekly(days: List<Int>): String = when {
        days.size == 7 -> "каждый день"
        days.size == 1 -> "по ${WEEKDAYS_DATIVE[days[0] - 1]}"
        days.size >= 3 && days.last() - days.first() == days.size - 1 ->
            "${WEEKDAYS_SHORT[days.first() - 1]}–${WEEKDAYS_SHORT[days.last() - 1]}"
        else -> days.joinToString(", ") { WEEKDAYS_SHORT[it - 1] }
    }
}
