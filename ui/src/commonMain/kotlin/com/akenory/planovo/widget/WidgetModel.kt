package com.akenory.planovo.widget

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.DailyAllowance
import com.akenory.planovo.core.calc.bottom
import com.akenory.planovo.core.calc.dailyAllowance
import com.akenory.planovo.core.calc.dayOperations
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.calc.onCards
import com.akenory.planovo.core.calc.upcoming
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.components.labelOf
import com.akenory.planovo.ui.components.signed
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.edit.find
import kotlinx.datetime.LocalDate

// Что показывает виджет (ТЗ 8, ТЗ дизайна 10) — общее для Android (Glance) и iPhone (WidgetKit, шаг 12.6):
// на картах, сумма на день (этап 15а), трудный день (самый низкий остаток), конец месяца, три ближайшие крупные,
// сегодняшние операции с «прошло», график на полгода.

/** Строка «ближайших»: крупные одного раздела за день — одной строкой (как на главной). */
data class WidgetLine(val date: LocalDate, val title: String, val amount: Money, val income: Boolean)

/**
 * Сегодняшняя операция с квадратиком: [ref] — по нему касание отмечает «прошло». [running] — начатый бюджет периода
 * (этап 25): потратили остаток или нет, одним касанием не ответить, поэтому квадратик открывает Planovo.
 */
data class WidgetOp(
    val ref: String,
    val title: String,
    val amount: Money,
    val income: Boolean,
    val done: Boolean,
    val running: Boolean = false,
)

/** Что показать в виджете — одним снимком. null — данных ещё нет. */
data class WidgetModel(
    val today: LocalDate,
    val hide: Boolean,
    val balance: Money?,
    val balanceZone: Zone,
    val bottom: Money?,
    val bottomDate: LocalDate?,
    val bottomZone: Zone,
    val monthEnd: Money?,
    val monthEndZone: Zone,
    val nextTitle: String?,
    val nextAmount: Money?,
    val nextDate: LocalDate?,
    /** Три ближайшие крупные (ТЗ 10). */
    val upcoming: List<WidgetLine> = emptyList(),
    /** Сегодняшние операции (без корректировок и пропущенных). */
    val todayOps: List<WidgetOp> = emptyList(),
    /** Остаток на конец каждого дня на полгода вперёд, копейки; null — за горизонтом. */
    val chart: List<Long?> = emptyList(),
    /** «Минус лимит» — граница красной зоны. */
    val limitLine: Money = Money.ZERO,
    /** Сумма на день (этап 15а); null — нет раздела повседневных трат. */
    val daily: DailyAllowance? = null,
) {
    /** Самый низкий остаток ниже минимума — «трудный день», иначе просто «самый низкий». */
    val bottomWord: String get() = if (bottomZone == Zone.OK) "самый низкий" else "трудный день"

    /**
     * Строка суммы на день: «на день 2 150 · до дохода 11 дн»; сегодня больше — «сегодня больше на 300 · завтра 1 150»;
     * план до дохода потрачен — «повседневное сверх плана». null — суммы на день нет.
     */
    fun dailyLine(): String? {
        val d = daily ?: return null
        return when {
            d.overPlan -> "повседневное сверх плана"
            d.overToday -> "сегодня больше на ${money(-d.todayLeft).noRub()}" +
                (d.tomorrow?.let { " · завтра ${money(it).noRub()}" } ?: "")
            else -> "на день ${money(d.perDay).noRub()}" + (d.daysToIncome?.let { " · до дохода $it дн" } ?: "")
        }
    }

    /** То же для TalkBack и VoiceOver — словами. */
    fun dailySpoken(): String? {
        val d = daily ?: return null
        fun say(m: Money) = if (hide) "скрыто" else Spoken.money(m)
        return when {
            d.overPlan -> "План повседневных трат до дохода уже потрачен"
            d.overToday -> "Сегодня потрачено больше суммы на день на ${say(-d.todayLeft)}" +
                (d.tomorrow?.let { ". Завтра — ${say(it)}" } ?: "")
            else -> "На день — ${say(d.perDay)}" + (d.daysToIncome?.let { ". До дохода ${Words.days(it)}" } ?: "")
        }
    }

    companion object {
        /** Дней на графике виджета — полгода. */
        const val CHART_DAYS = 183

        fun of(f: Forecast, hide: Boolean): WidgetModel {
            val budget = f.budget
            val today = f.today
            // Как на главной: сегодняшние планы ещё не потрачены — эти деньги на картах.
            val balance = f.onCards()
            val bottom = f.bottom()
            val monthEnd = f.balanceOn(today.yearMonth.lastDay)
            val large = budget.settings.largeOperation
            // Ближайшая крупная: сегодняшняя ещё не прошедшая или из будущих дней.
            val next = f.operations.firstOrNull { op ->
                op.categoryId != null && op.status != OpStatus.SKIPPED && op.amount.abs() >= large &&
                    (op.date > today || (op.date == today && op.status == OpStatus.PLAN))
            }
            // Как «Ближайшая крупная» в 0.7: ищем далеко вперёд, показываем три первые.
            val upcoming = f.upcoming(days = 120).take(3).map { line ->
                val section = budget.section(line.sectionId)
                val single = line.single
                WidgetLine(
                    date = line.date,
                    title = if (single != null) budget.labelOf(single).title else section.name,
                    amount = line.effect,
                    income = section.kind == SectionKind.INCOME,
                )
            }
            val todayOps = f.dayOperations(today)
                .filter { it.source != OperationSource.ADJUSTMENT && it.status != OpStatus.SKIPPED && it.categoryId != null }
                .take(3)
                .map { op ->
                    WidgetOp(
                        ref = encodeRef(OpRef.of(op)),
                        title = budget.labelOf(op).title,
                        amount = op.signed(),
                        income = op.kind == SectionKind.INCOME,
                        done = op.status == OpStatus.FACT,
                        running = op.isRunning,
                    )
                }
            return WidgetModel(
                today = today,
                hide = hide,
                balance = balance,
                balanceZone = balance?.let { budget.zoneOf(it) } ?: Zone.OK,
                bottom = bottom?.balance,
                bottomDate = bottom?.date,
                bottomZone = bottom?.let { budget.zoneOf(it.balance) } ?: Zone.OK,
                monthEnd = monthEnd,
                monthEndZone = monthEnd?.let { budget.zoneOf(it) } ?: Zone.OK,
                nextTitle = next?.let { op -> op.title.ifBlank { budget.category(op.categoryId!!).name } },
                nextAmount = next?.let { op -> if (op.kind == SectionKind.INCOME) op.amount else -op.amount },
                nextDate = next?.date,
                upcoming = upcoming,
                todayOps = todayOps,
                chart = List(CHART_DAYS) { i -> f.balanceOn(today.plusDays(i))?.kopecks },
                limitLine = -budget.account.creditLimit,
                daily = f.dailyAllowance(),
            )
        }
    }

    /** «−264 тыс ₽» (ТЗ 7: на виджете — коротко) или точки. */
    fun money(m: Money?, showPlus: Boolean = false): String = when {
        m == null -> "—"
        hide -> "•••••"
        showPlus && m.kopecks > 0 -> "+" + m.formatCompact()
        else -> m.formatCompact()
    }

    /** Главная сумма — полностью: «−232 594 ₽» (ТЗ дизайна 10). */
    fun full(m: Money?): String = when {
        m == null -> "—"
        hide -> "•••••"
        else -> m.format()
    }
}

/** Сумма без «₽» — в строках виджета им тесно. */
private fun String.noRub(): String = removeSuffix("${Money.NBSP}₽").removeSuffix(" ₽")

/** Ссылка на операцию для касания квадратика: «RULE:12:20371». */
fun encodeRef(r: OpRef): String = "${r.source.name}:${r.sourceId}:${r.nominalDate?.toEpochDays() ?: ""}"

/**
 * «Прошло» из уведомления (этап 25): отмечает названные в нём платежи [refs] одной правкой. Уже отмеченные, убранные
 * и пропущенные за это время не трогает — человек отвечал на то, что видел.
 */
fun Forecast.markPassed(refs: List<String>): Change =
    budget.editAll(refs.mapNotNull { ref -> decodeRef(ref)?.let { find(it) } }.filter { it.status == OpStatus.PLAN }) { setStatus(it, OpStatus.FACT) }

fun decodeRef(s: String): OpRef? = runCatching {
    val p = s.split(':')
    OpRef(OperationSource.valueOf(p[0]), p[1].toLong(), p.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let { LocalDate.fromEpochDays(it.toInt()) })
}.getOrNull()
