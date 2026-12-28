package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.bottom
import com.akenory.planovo.core.calc.dailyAllowance
import com.akenory.planovo.core.calc.daysUntil
import com.akenory.planovo.core.calc.hardDay
import com.akenory.planovo.core.calc.isNotable
import com.akenory.planovo.core.calc.monthAgo
import com.akenory.planovo.core.calc.monthChange
import com.akenory.planovo.core.calc.monthResults
import com.akenory.planovo.core.calc.monthResultsCard
import com.akenory.planovo.core.calc.monthResultsReminder
import com.akenory.planovo.core.calc.weekReviewReminder
import com.akenory.planovo.core.calc.search
import com.akenory.planovo.core.calc.unchecked
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.editAll
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.calc.weekReview
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.Settings
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Новая главная (этап 15а): сумма на день, лучше ли, чем месяц назад, трудный день, неделя, итоги месяца, поиск. */
class NewHomeTest {
    private val sections = listOf(
        Section(1, "Доходы", SectionKind.INCOME, 0),
        Section(2, "Кредиты и ипотеки", SectionKind.EXPENSE, 1),
        Section(3, "Повседневные", SectionKind.EXPENSE, 2),
        Section(4, "Разовые покупки", SectionKind.EXPENSE, 3),
    )
    private val categories = listOf(
        Category(SALARY, 1, "Зарплата"),
        Category(LOAN, 2, "Кредит на ремонт"),
        Category(FOOD, 3, "Еда домой"),
        Category(CAFE, 3, "Кафе"),
        Category(THINGS, 4, "Вещи"),
    )

    private fun budget(
        balance: Long = 50_000,
        rules: List<Rule> = emptyList(),
        edits: List<OccurrenceEdit> = emptyList(),
        oneOffs: List<OneOff> = emptyList(),
        creditLimit: Long = 0,
        debts: List<Debt> = emptyList(),
        adjustments: List<Adjustment> = emptyList(),
    ) = Budget(
        account = Account(d("2026-10-01"), rub(balance), rub(creditLimit)),
        sections = sections,
        categories = categories,
        rules = rules,
        edits = edits,
        oneOffs = oneOffs,
        debts = debts,
        adjustments = adjustments,
        settings = Settings(),
    )

    private val salary = Rule(1, SALARY, rub(100_000), Schedule.MonthlyOnDay(10), d("2026-10-10"))
    private val food = Rule(2, FOOD, rub(7_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), d("2026-10-01"))
    private val birthday = Rule(3, CAFE, rub(5_000), Schedule.Yearly(10, 20), d("2026-10-20"))

    /** Октябрь: зарплата 10-го, еда по субботам, день рождения 20-го; 10.10 еда — 8 000 вместо 7 000. */
    private val everyday = budget(
        rules = listOf(salary, food, birthday),
        edits = listOf(OccurrenceEdit(2, d("2026-10-10"), newAmount = rub(8_000), status = OpStatus.FACT)),
        oneOffs = listOf(
            OneOff(11, d("2026-10-12"), rub(1_000), CAFE, OpStatus.FACT),
            OneOff(12, d("2026-10-13"), rub(3_000), CAFE, OpStatus.FACT, plannedAmount = rub(3_000)),
            OneOff(13, d("2026-10-14"), rub(1_500), CAFE, OpStatus.FACT),
            OneOff(14, d("2026-10-12"), rub(2_000), THINGS, OpStatus.FACT),
        ),
    )

    @Test
    fun dailyAllowanceUntilNextIncome() {
        val a = Forecast(everyday, d("2026-10-14")).dailyAllowance()!!
        assertEquals(d("2026-10-10"), a.from)
        assertEquals(d("2026-11-09"), a.until)
        assertEquals(d("2026-11-10"), a.nextIncome)
        assertEquals(27, a.daysLeft)
        assertEquals(27, a.daysToIncome)
        // Субботы 10, 17, 24, 31 октября и 7 ноября по 7 000; день рождения (раз в год) не входит.
        assertEquals(rub(35_000), a.plan)
        // 8 000 еды 10-го и 1 000 кафе без плана 12-го; разовая по плану 13-го и вещи — не повседневное.
        assertEquals(rub(9_000), a.spentBefore)
        assertEquals(rub(1_500), a.spentToday)
        // По плану: (35 000 − 9 000) / 27 = 962,96 → вниз до 10 ₽.
        assertEquals(rub(960), a.planDay)
        assertFalse(a.overPlan)
        // Самый низкий день впереди выше минимума — запас сверх плана делится на дни до него (не меньше 27).
        val f = Forecast(everyday, d("2026-10-14"))
        val low = f.bottom()!!
        assertEquals(low.date, a.low)
        assertTrue(a.adjust > Money.ZERO && !a.short)
        val days = maxOf(27, d("2026-10-14").daysUntil(low.date) + 1)
        assertEquals((low.balance + rub(1_500)).dividedBy(days), a.adjust)
        assertTrue(a.perDay > a.planDay)
    }

    @Test
    fun dailyAllowanceShrinksBeforeAHardDay() {
        // Ремонт машины 200 000 ₽ 25 октября — остаток уходит ниже нуля: сумма на день меньше плана.
        val b = everyday.copy(oneOffs = everyday.oneOffs + OneOff(20, d("2026-10-25"), rub(200_000), THINGS))
        val a = Forecast(b, d("2026-10-14")).dailyAllowance()!!
        assertTrue(a.short)
        assertTrue(a.low != null && a.low!! >= d("2026-10-25"))
        assertTrue(a.perDay < a.planDay)
        assertTrue(a.perDay >= Money.ZERO)
    }

    @Test
    fun dailyAllowanceNeedsEverydaySection() {
        val plain = everyday.copy(sections = everyday.sections.map { if (it.id == 3L) it.copy(name = "Траты") else it })
        assertNull(Forecast(plain, d("2026-10-14")).dailyAllowance())
    }

    @Test
    fun dailyAllowanceWithoutIncomeRunsToMonthEnd() {
        val b = everyday.copy(rules = listOf(food))
        val a = Forecast(b, d("2026-10-14")).dailyAllowance()!!
        assertNull(a.nextIncome)
        assertEquals(d("2026-10-01"), a.from)
        assertEquals(d("2026-10-31"), a.until)
        assertEquals(18, a.daysLeft)
    }

    @Test
    fun monthAgoClampsDay() {
        assertEquals(d("2027-02-28"), d("2027-03-31").monthAgo())
        assertEquals(d("2026-10-14"), d("2026-11-14").monthAgo())
    }

    @Test
    fun monthChangeCountsCardsAndDebts() {
        val loanRule = Rule(4, LOAN, rub(10_000), Schedule.MonthlyOnDay(15), d("2026-10-15"))
        val b = budget(
            rules = listOf(salary, loanRule),
            debts = listOf(Debt(1, LOAN, rub(100_000), d("2026-10-01"))),
        )
        val f = Forecast(b, d("2026-11-14"))
        val c = f.monthChange(b.goals(d("2026-11-14")))!!
        assertEquals(d("2026-10-14"), c.since)
        // 14.10 → 14.11: зарплата 10.11 (+100 000), кредит 15.10 (−10 000) → на картах +90 000; долг меньше на 10 000.
        assertEquals(rub(90_000), c.cards)
        assertEquals(rub(10_000), c.debts)
        assertEquals(rub(100_000), c.total)
        assertTrue(c.better)
        // Месяц назад расчёта ещё не было.
        assertNull(Forecast(b, d("2026-10-14")).monthChange())
    }

    @Test
    fun hardDayBelowCreditLimitAsksToMovePurchase() {
        val b = budget(
            balance = 10_000,
            creditLimit = 20_000,
            rules = listOf(Rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(25), d("2026-10-25"))),
            oneOffs = listOf(OneOff(21, d("2026-10-20"), rub(35_000), THINGS, plannedAmount = rub(35_000))),
        )
        val h = Forecast(b, d("2026-10-14")).hardDay()!!
        assertEquals(d("2026-10-20"), h.date)
        assertEquals(rub(-25_000), h.balance)
        assertEquals(Zone.BELOW_LIMIT, h.zone)
        assertTrue(h.critical)
        assertEquals(rub(5_000), h.belowLimitBy)
        assertEquals(rub(25_000), h.shortfall)
        assertEquals(listOf(YearMonth(2026, 10)), h.months)
        assertEquals(rub(5_000), h.setAside)
        assertEquals(21L, h.movable?.sourceId)
        assertTrue(h.movingFixes)
        assertEquals(6, h.daysUntil)
    }

    @Test
    fun hardDayWithinCreditLimitSplitsByMonths() {
        val b = budget(
            balance = 10_000,
            creditLimit = 50_000,
            rules = listOf(Rule(1, SALARY, rub(20_000), Schedule.MonthlyOnDay(25), d("2026-10-25"))),
            oneOffs = listOf(OneOff(21, d("2026-11-20"), rub(60_000), CAFE, plannedAmount = rub(60_000))),
        )
        val h = Forecast(b, d("2026-10-14")).hardDay()!!
        assertEquals(d("2026-11-20"), h.date)
        assertEquals(rub(-30_000), h.balance)
        assertFalse(h.critical)
        assertEquals(Zone.BELOW_MINIMUM, h.zone)
        // Трудный день в ноябре — откладывать в октябре: все 30 000 ₽.
        assertEquals(listOf(YearMonth(2026, 10)), h.months)
        assertEquals(rub(30_000), h.setAside)
        assertEquals("в октябре", Words.inMonths(h.months))
        assertEquals("в декабре и январе", Words.inMonths(listOf(YearMonth(2026, 12), YearMonth(2027, 1))))
        assertEquals("в октябре, ноябре и декабре", Words.inMonths(listOf(YearMonth(2026, 10), YearMonth(2026, 11), YearMonth(2026, 12))))
        // Повседневная разовая — не покупка: переносить не предлагаем.
        assertNull(h.movable)
    }

    @Test
    fun noHardDayWhenAboveMinimum() {
        assertNull(Forecast(budget(rules = listOf(salary)), d("2026-10-14")).hardDay())
    }

    @Test
    fun weekReviewSplitsUncheckedAndDifferent() {
        val w = Forecast(everyday, d("2026-10-14")).weekReview()
        assertEquals(d("2026-10-08"), w.from)
        // Зарплата 10.10 не отмечена — платёж; еда на неделю 03–09.10 — бюджет, вопрос к нему «сколько ушло».
        assertEquals(listOf(1L), w.waiting.payments.map { it.sourceId })
        assertEquals(listOf(FOOD), w.waiting.budgets.map { it.categoryId })
        assertEquals(d("2026-10-03") to d("2026-10-09"), w.waiting.budgets.single().let { it.from to it.to })
        assertTrue(w.unverified.isEmpty, "сверок не было")
        // Вещи без плана — «отличается»; еда другой суммой — конверт, она в итоге повседневного.
        assertEquals(listOf(14L), w.different.map { it.sourceId })
        assertEquals(rub(7_000), w.everydayPlan)
        assertEquals(rub(10_500), w.everydaySpent)
        assertEquals(rub(3_500), w.everydayDifference)
        assertFalse(w.clean)
        assertFalse(w.lastCheck.isAdjustment)
    }

    @Test
    fun notableDeviation() {
        assertFalse(isNotable(rub(400), rub(100_000)), "меньше 500 ₽")
        assertFalse(isNotable(rub(4_000), rub(100_000)), "меньше 5 %")
        assertTrue(isNotable(rub(5_000), rub(100_000)))
        assertTrue(isNotable(rub(-600), rub(6_000)))
        assertTrue(isNotable(rub(600), Money.ZERO))
    }

    @Test
    fun monthResultsForOctober() {
        val loanRule = Rule(4, LOAN, rub(10_000), Schedule.MonthlyOnDay(15), d("2026-10-15"))
        val b = everyday.copy(
            rules = everyday.rules + loanRule,
            debts = listOf(Debt(1, LOAN, rub(100_000), d("2026-10-01"))),
        )
        // Три недели еды и кредит без отметки — больше половины трат: месяц не хвалим и с планом не сравниваем.
        // Неделя с 31.10 ещё идёт — её деньги пока на картах.
        val blank = Forecast(b, d("2026-11-02")).monthResults(YearMonth(2026, 10), b.goals(d("2026-11-02")))
        assertTrue(blank.unconfirmed)
        assertEquals(rub(36_000), blank.unchecked, "еда 3 × 7 000, кредит и ужин по плану")
        assertEquals(5, blank.uncheckedCount)
        assertTrue(blank.thought.startsWith("Большая часть трат не подтверждена"), blank.thought)
        assertTrue(blank.notificationText.startsWith("Не подтверждено 36"), blank.notificationText)

        val marked = b.apply(b.editAll(Forecast(b, d("2026-11-02")).unchecked()) { setStatus(it, OpStatus.FACT) })
        val f = Forecast(marked, d("2026-11-02"))
        val r = f.monthResults(YearMonth(2026, 10), marked.goals(d("2026-11-02")))
        assertFalse(r.unconfirmed)
        assertEquals("Октябрь позади", r.title)
        assertEquals(rub(10_000), r.debtsPaid)
        // Главные траты — без кредита: еда (8 000 + 3 недели по 7 000), кафе (1 000 + 3 000 + 1 500 + 5 000), вещи.
        assertEquals(listOf(FOOD, CAFE, THINGS), r.top.map { it.categoryId })
        assertEquals(rub(29_000), r.top.first().amount)
        assertTrue(r.entered > 0, "внесённые траты")
        // Кафе: план — день рождения и разовая (8 000), прошло 10 500 → больше на 2 500; вещи без плана — 2 000.
        assertEquals(listOf(CAFE, THINGS), r.over.map { it.categoryId })
        assertTrue(r.thought.contains("Кафе"), r.thought)
        assertTrue(r.notificationText.startsWith("Долги меньше на 10"), r.notificationText)
        // Карточка — 1–3 числа.
        assertEquals(YearMonth(2026, 10), f.monthResultsCard()?.month)
        assertNull(Forecast(b, d("2026-11-04")).monthResultsCard())
        assertNull(Forecast(b, d("2026-10-02")).monthResultsCard(), "сентябрь — раньше старта")
    }

    @Test
    fun weekAndMonthReminders() {
        // 18.10.2026 — воскресенье: «Неделя позади»; в субботу — нет.
        val sunday = Forecast(everyday, d("2026-10-18")).weekReviewReminder(7)!!
        assertEquals("Неделя позади", sunday.title)
        assertEquals("Осталось ответить на 2 вопроса и сверить остаток с банком. Пара минут.", sunday.text)
        assertNull(Forecast(everyday, d("2026-10-17")).weekReviewReminder(7))
        assertTrue(Forecast(everyday, d("2026-10-17")).weekReviewReminder(6) != null, "день — из настроек")
        // 1 ноября — итоги октября; 2-го уведомления нет (карточка на главной ещё видна).
        val month = Forecast(everyday, d("2026-11-01")).monthResultsReminder()!!
        assertEquals("Октябрь позади", month.title)
        assertNull(Forecast(everyday, d("2026-11-02")).monthResultsReminder())
    }

    @Test
    fun searchByCategoryNoteAndAmount() {
        val b = everyday.copy(
            oneOffs = everyday.oneOffs + OneOff(15, d("2026-10-11"), rub(1_250), THINGS, OpStatus.FACT, note = "Зонтик"),
            adjustments = listOf(Adjustment(1, d("2026-10-12"), rub(1), rub(0))),
        )
        val f = Forecast(b, d("2026-10-14"))
        val cafe = f.search("кафе")
        assertEquals(listOf(13L, 12L, 11L), cafe.past.map { it.sourceId }, "новые первыми")
        assertEquals(listOf(d("2026-10-20")), cafe.upcoming.map { it.date })
        assertEquals(listOf(15L), f.search("ЗОНТ").past.map { it.sourceId })
        assertEquals(listOf(15L), f.search("1250").past.map { it.sourceId })
        assertEquals(listOf(15L), f.search("1 250,00").past.map { it.sourceId })
        assertTrue(f.search("1 250,50").isEmpty)
        assertEquals(OperationSource.ADJUSTMENT, f.search("сверка").past.single().source)
        assertTrue(f.search("  ").isEmpty)
    }

    private companion object {
        const val SALARY = 10L
        const val LOAN = 20L
        const val FOOD = 30L
        const val CAFE = 31L
        const val THINGS = 40L
    }
}
