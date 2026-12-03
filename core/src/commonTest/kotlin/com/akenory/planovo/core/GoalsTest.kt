package com.akenory.planovo.core

import com.akenory.planovo.core.calc.DebtPayment
import com.akenory.planovo.core.calc.Goals
import com.akenory.planovo.core.calc.LevelState
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.deleteDebt
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.kindFromName
import com.akenory.planovo.core.edit.rateFromName
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.edit.setOwnCushion
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.io.PlanovoFileException
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Cushion
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.sync.History
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.Version
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.repair
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** «Цели» (0.12): долги по плану, уровень 2, подушка и лестница; правки, файл и обмен. */
class GoalsTest {
    private val today = d("2026-10-21")
    private val nb = Money.NBSP

    // Статьи как у демо-семьи: раздел «Кредиты и ипотеки», ставка в названии у части кредитов.
    private val base = Budget(
        account = Account(d("2026-10-05"), rub(0)),
        sections = listOf(
            Section(1, "Доходы", SectionKind.INCOME, 0),
            Section(2, "Кредиты и ипотеки", SectionKind.EXPENSE, 1),
            Section(3, "Повседневные", SectionKind.EXPENSE, 2),
        ),
        categories = listOf(
            Category(101, 1, "Зарплата Паша"),
            Category(104, 2, "Кредит наличными 27,9% (Паша)", order = 0),
            Category(106, 2, "Кредитная карта (Паша)", order = 2),
            Category(113, 2, "Рассрочка на технику", order = 9),
            Category(115, 2, "Ипотека новостройки", order = 11),
            Category(301, 3, "Еда домой"),
        ),
        rules = listOf(
            Rule(5, 104, Money(1_082_000), Schedule.MonthlyOnDay(10), d("2026-10-10"), RuleEnd.AfterCount(42)),
            Rule(13, 113, Money(680_000), Schedule.MonthlyOnDay(10), d("2026-10-10"), RuleEnd.OnDate(d("2027-06-10"))),
            Rule(15, 115, Money(2_407_188), Schedule.MonthlyOnDay(10), d("2026-10-10"), RuleEnd.OnDate(d("2055-12-10"))),
            Rule(20, 301, rub(1_500), Schedule.Daily, d("2026-10-05")),
        ),
    )

    @Test
    fun rateAndKindFromCategoryName() {
        assertEquals(2790, rateFromName("Кредит наличными 27,9% (Паша)"))
        assertEquals(2450, rateFromName("Кредит Ани 24,5 %"))
        assertEquals(2100, rateFromName("Потребкредит 21%"))
        assertEquals(890, rateFromName("Автокредит 8.9%"))
        assertNull(rateFromName("Кредит на ремонт (Паша)"))
        assertEquals(DebtKind.MORTGAGE, kindFromName("Ипотека квартиры"))
        assertEquals(DebtKind.LOAN, kindFromName("Рассрочка на технику"))
    }

    @Test
    fun loanIsPaidByPlannedPaymentsWithDailyInterest() {
        val b = base.apply(base.saveDebt(104, rub(280_000), today, 2790, DebtKind.LOAN))
        val loan = b.goals(today).debts.single()
        assertEquals("Кредит наличными 27,9% (Паша)", loan.name)
        assertEquals(rub(280_000), loan.now, "после сверки платежей ещё не было")
        // 10 820 ₽ при 27,9 % почти целиком уходят на проценты: по графику — до весны 2030. По расчёту хватило бы
        // на платёж меньше — это точность расчёта, а не лишний платёж: верим концу регулярной.
        assertEquals(d("2030-03-10"), loan.payoff)
        assertTrue(loan.extra.isEmpty())
        assertEquals(Money(14_760_534), loan.interest)
        assertEquals(DebtPayment(d("2026-11-10"), Money(1_082_000)), loan.next)
        assertEquals(rub(280_000), loan.points.first().amount)

        // Досрочка — разовыми в статье кредита: закрывается на два года раньше.
        val early = b.copy(
            oneOffs = listOf(OneOff(1, d("2027-01-15"), rub(100_000), 104), OneOff(2, d("2027-12-15"), rub(100_000), 104)),
        ).goals(today).debts.single()
        assertEquals(d("2027-12-15"), early.payoff)
        assertEquals(Money(5_006_789), early.interest)
        assertEquals(27, early.extra.size)

        // Через месяц: платёж прошёл — остаток меньше, погашено с первой сверки.
        val later = b.goals(d("2026-11-15")).debts.single()
        // 280 000 + проценты за 20 дней (4 281 ₽) − 10 820 ₽.
        assertTrue(later.now > rub(273_440) && later.now < rub(273_480), "${later.now}")
        assertEquals(rub(280_000) - later.now, later.paid)
        assertTrue(later.progress > 0.02f && later.progress < 0.03f, "${later.progress}")
    }

    @Test
    fun interestByDaysOfItsYear() {
        val b = base.copy(
            categories = base.categories + Category(120, 2, "Тест 12%"),
            oneOffs = listOf(
                OneOff(1, d("2027-03-31"), rub(50_000), 120),
                OneOff(2, d("2028-01-31"), rub(10_000), 120),
            ),
        )
        val plan = b.apply(b.saveDebt(120, rub(100_000), d("2027-03-01"), 1200, DebtKind.LOAN)).goals(today).debts.single()
        // 100 000 × 12 % × 30 / 365 = 986,30 ₽.
        assertEquals(Money(10_000_000 + 98_630 - 5_000_000), plan.points[1].amount)

        // Сверка 31.12.2027, платёж 31.01.2028: 31 день високосного года.
        val c = b.apply(b.saveDebt(120, rub(100_000), d("2027-12-31"), 1000, DebtKind.LOAN)).goals(d("2028-02-01")).debts.single()
        assertEquals(Money(10_000_000 + 84_699 - 1_000_000), c.now)
    }

    @Test
    fun paymentsShortOfDebtLeaveRemainder() {
        // Рассрочка 0 %: 8 платежей по 6 800 ₽ (ноябрь — июнь) — 54 400 ₽. Долг 54 450 ₽ — разница 50 ₽ меньше
        // половины платежа: это точность, последний платёж её закроет.
        val close = base.apply(base.saveDebt(113, rub(54_450), today, null, DebtKind.LOAN)).goals(today).debts.single()
        assertEquals(d("2027-06-10"), close.payoff)
        assertEquals(Money.ZERO, close.leftAfterPlan)
        assertEquals(Money.ZERO, close.points.last().amount)

        // Долг 61 000 ₽ — не хватает 6 600 ₽, почти целого платежа.
        val b = base.apply(base.saveDebt(113, rub(61_000), today, null, DebtKind.LOAN))
        val g = b.goals(today)
        val plan = g.debts.single()
        assertNull(plan.payoff)
        assertEquals(rub(6_600), plan.leftAfterPlan)
        assertEquals(d("2027-06-10"), plan.lastPayment)
        assertEquals(Money.ZERO, plan.interest)
        assertNull(g.levelTwo, "уровень 2 не считается, пока кредит не закрывается планом")
        assertFalse(g.levelTwoComplete)
    }

    @Test
    fun levelTwoIsWhenLastConsumerLoanCloses() {
        var b = base.apply(base.saveDebt(104, rub(280_000), today, 2790, DebtKind.LOAN))
        b = b.apply(b.saveDebt(113, rub(54_400), today, null, DebtKind.LOAN))
        b = b.copy(oneOffs = listOf(OneOff(1, d("2027-01-15"), rub(100_000), 104), OneOff(2, d("2027-12-15"), rub(100_000), 104)))
        var g = b.goals(today)
        assertEquals(listOf(d("2027-06-10"), d("2027-12-15")), g.loans.map { it.payoff }, "по дате закрытия")
        assertEquals(d("2027-12-15"), g.levelTwo)
        // Ипотека ещё не вписана — карточка «впишите остаток», но к уровню 2 она не относится.
        assertEquals(listOf(115L), g.suggestions.map { it.category.id })
        assertEquals(DebtKind.MORTGAGE, g.suggestions.single().kind)
        assertTrue(g.levelTwoComplete)
        assertEquals(rub(280_000 + 54_400), g.loansLeft)

        b = b.apply(b.saveDebt(115, rub(3_900_000), today, 600, DebtKind.MORTGAGE))
        g = b.goals(today)
        assertEquals(d("2027-12-15"), g.levelTwo, "ипотека не двигает уровень 2")
        assertTrue(g.suggestions.isEmpty())
        assertTrue(g.mortgages.single().payoff!! < d("2055-12-31"))
    }

    @Test
    fun suggestionsAreDebtCategoriesWithPaymentsAhead() {
        val g = base.goals(today)
        // У кредитной карты платежей впереди нет, еда — не долг.
        assertEquals(listOf(104L, 113L, 115L), g.suggestions.map { it.category.id })
        val cash = g.suggestions.first()
        assertEquals(2790, cash.rate)
        assertEquals(DebtKind.LOAN, cash.kind)
        assertEquals(DebtPayment(d("2026-11-10"), Money(1_082_000)), cash.next)
        assertFalse(g.started, "ничего не вписано — строки на «Сегодня» нет")
        assertEquals(LevelState.NOW, g.levels[0])
        assertEquals(LevelState.LATER, g.levels[1], "кредиты не вписаны — уровень 2 не взят")
    }

    @Test
    fun ladderFollowsCushionAndLoans() {
        // Прежние нормы (100 тыс. и 1,1 млн) — своими суммами, как у бюджетов до этапа 20.
        var b = base.apply(base.setOwnCushion(rub(100_000), rub(1_100_000)))
        b = b.apply(b.setCushion(rub(100_000), today))
        b = b.apply(b.saveDebt(104, rub(280_000), today, 2790, DebtKind.LOAN))
        var g = b.goals(today)
        assertTrue(g.started)
        assertEquals(listOf(LevelState.DONE, LevelState.NOW) + List(8) { LevelState.LATER }, g.levels)
        assertEquals(2, g.current)
        assertEquals(rub(550_000), g.cushionTarget)

        // Все потребкредиты закрыты — идём к уровню 3: подушка 550 тыс, затем 1,1 млн.
        b = b.apply(b.saveDebt(104, Money.ZERO, today, 2790, DebtKind.LOAN))
        b = b.apply(b.saveDebt(113, Money.ZERO, today, null, DebtKind.LOAN))
        b = b.apply(b.saveDebt(115, rub(3_900_000), today, 600, DebtKind.MORTGAGE))
        g = b.goals(today)
        assertTrue(g.loans.all { it.closed })
        assertEquals(today, g.loans.first().payoff, "вписан ноль — закрыт в день сверки")
        assertEquals(3, g.current)
        assertEquals(LevelState.DONE, g.levels[1])

        b = b.apply(b.setCushion(rub(600_000), today))
        assertEquals(rub(1_100_000), b.goals(today).cushionTarget)
        b = b.apply(b.setCushion(rub(1_100_000), today))
        assertEquals(4, b.goals(today).current, "дальше — копилки, их Planovo не меряет")
    }

    @Test
    fun reconcileKeepsFirstEntryAndUndoWorks() {
        val first = base.saveDebt(104, rub(280_000), today, 2790, DebtKind.LOAN)
        var b = base.apply(first)
        val id = b.debts.single().id
        // Поправка в тот же день — это всё ещё первая сверка.
        b = b.apply(b.saveDebt(104, rub(279_500), today, 2790, DebtKind.LOAN))
        assertEquals(Debt(id, 104, rub(279_500), today, 2790), b.debts.single())
        // Сверка через месяц: первая остаётся — от неё «погашено».
        val reconcile = b.saveDebt(104, rub(274_000), d("2026-11-20"), 2790, DebtKind.LOAN)
        val after = b.apply(reconcile)
        assertEquals(Debt(id, 104, rub(274_000), d("2026-11-20"), 2790, startBalance = rub(279_500), startDate = today), after.debts.single())
        assertEquals(b, after.apply(b.inverse(reconcile)))
        assertTrue(b.saveDebt(104, rub(279_500), today, 2790, DebtKind.LOAN).isEmpty, "без изменений — пустая правка")

        assertEquals(base, b.apply(b.deleteDebt(id)).copy(debts = emptyList()))
        assertFailsWith<IllegalArgumentException> { base.saveDebt(104, rub(-1), today, null, DebtKind.LOAN) }
        assertFailsWith<IllegalArgumentException> { base.saveDebt(104, rub(1), today, 10_001, DebtKind.LOAN) }

        // Удалили статью — её долг уходит вместе с ней.
        val gone = after.apply(after.deleteCategory(104, 301))
        assertTrue(gone.debts.isEmpty())

        val cushion = after.setCushion(rub(100_000), today)
        assertEquals(after, after.apply(cushion).apply(after.inverse(cushion)))
        assertEquals(mapOf(RecordKey.CUSHION to false), cushion.records(after))
        assertEquals(mapOf(RecordKey.debt(id) to false), reconcile.records(b))
        assertEquals(
            listOf("Долг «Кредит наличными 27,9% (Паша)»: 274${nb}000$nb₽ на 20.11"),
            History.items(reconcile, b) { it.format() },
        )
        assertEquals(listOf("Подушка: 100${nb}000$nb₽"), History.items(cushion, after) { it.format() })
    }

    @Test
    fun fileAndJournalKeepGoals() {
        var b = base.apply(base.saveDebt(104, rub(280_000), today, 2790, DebtKind.LOAN))
        b = b.apply(b.saveDebt(104, rub(274_000), d("2026-11-20"), 2790, DebtKind.LOAN))
        b = b.apply(b.setCushion(rub(100_000), today))
        val text = PlanovoFile.encode(b)
        assertTrue(text.contains("\"version\": 2"), "с «Целями» — версия 2")
        assertEquals(b, PlanovoFile.decode(text))
        assertTrue(PlanovoFile.encode(base).contains("\"version\": 1"), "без «Целей» файл читают и прежние версии")

        val change = b.saveDebt(104, rub(300_000), d("2026-12-20"), 3300, DebtKind.LOAN) + b.setCushion(rub(120_000), d("2026-12-20"))
        val wire = ChangeCodec.encode(change)
        assertTrue(wire.startsWith("{\"v\":2"), wire)
        assertEquals(change, ChangeCodec.decode(wire))
        assertTrue(ChangeCodec.encode(b.deleteDebt(b.debts.single().id)).startsWith("{\"v\":2"))
        // Обычная правка — по-прежнему версия 1: телефон со старым приложением продолжает обмен.
        assertTrue(ChangeCodec.encode(Change(oneOffs = mapOf(1L to OneOff(1, today, rub(5), 301)))).startsWith("{\"v\":1"))

        // Статьи у долга нет — файл не читается.
        val broken = text.replace("\"category\": 104,\n            \"balance\"", "\"category\": 999,\n            \"balance\"")
        assertTrue(broken != text)
        assertFailsWith<PlanovoFileException> { PlanovoFile.decode(broken) }
    }

    @Test
    fun twoPhonesWritingDebtForSameCategoryKeepTheLater() {
        val a = Debt(1, 104, rub(280_000), today, 2790)
        val c = Debt(2, 104, rub(279_000), today, 2790)
        val both = base.copy(debts = listOf(a, c))
        val versions = mapOf(RecordKey.debt(1) to Version(Hlc(100, 0, 1)), RecordKey.debt(2) to Version(Hlc(200, 0, 2)))
        assertEquals(Change(debts = mapOf(1L to null)), both.repair(versions))

        // Статью удалили на одном телефоне, а на другом в это время вписали долг — статья возвращается в архив.
        val orphan = base.copy(categories = base.categories.filter { it.id != 104L }, rules = base.rules.filter { it.categoryId != 104L }, debts = listOf(a))
        val fix = orphan.repair(emptyMap())
        assertTrue(fix.categories[104L]?.archived == true)
    }

    @Test
    fun cushionCannotBeNegative() {
        assertFailsWith<IllegalArgumentException> { base.setCushion(rub(-1), today) }
        assertEquals(Cushion(rub(5), today), base.apply(base.setCushion(rub(5), today)).cushion)
    }
}
