package com.akenory.planovo.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addPurchase
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.buyPurchase
import com.akenory.planovo.core.edit.deleteAdjustment
import com.akenory.planovo.core.edit.planPurchase
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.addRule
import com.akenory.planovo.core.edit.addSection
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.edit.updateRule
import com.akenory.planovo.core.edit.usage
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.deleteEarner
import com.akenory.planovo.core.edit.setCalendarDay
import com.akenory.planovo.core.edit.setDailyFact
import com.akenory.planovo.core.edit.setMonthly
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.CalendarDay
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.data.db.PlanovoDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Правки через базу: записываются одной транзакцией, отменяются обратной правкой (ТЗ 6). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EditsRepositoryTest {
    private lateinit var db: PlanovoDatabase
    private lateinit var repo: BudgetRepository
    private var clock = 1_000L
    private val today = LocalDate(2026, 10, 8)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PlanovoDatabase::class.java).allowMainThreadQueries().build()
        repo = BudgetRepository(db) { clock }
        runBlocking { repo.replaceAll(TestFiles.golden().withBuiltInCalendar()) }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun budget(): Budget = assertNotNull(repo.load())

    private fun Budget.op(categoryName: String, date: String): Operation {
        val category = categories.single { it.name == categoryName }.id
        return Forecast(this, today).operations.first { it.categoryId == category && it.date == LocalDate.parse(date) }
    }

    @Test
    fun markDoneAndUndo() = runBlocking<Unit> {
        val before = budget()
        val credit = before.op("Кредит на мебель (Паша)", "2026-10-09")
        val change = before.setStatus(credit, OpStatus.FACT)
        val undo = repo.apply(change)
        val after = budget()
        assertEquals(before.apply(change), after, "в базе — то же, что посчитало ядро")
        assertEquals(OpStatus.FACT, after.op("Кредит на мебель (Паша)", "2026-10-09").status)
        repo.apply(undo)
        assertEquals(before, budget(), "«Отменить» возвращает как было")
    }

    @Test
    fun splitRuleAndUndoKeepsIds() = runBlocking<Unit> {
        val before = budget()
        val nov = before.op("Кредит на мебель (Паша)", "2026-11-10")
        val change = before.setAmountFrom(nov, Money.rub(30_000))
        val undo = repo.apply(change)
        val after = budget()
        assertEquals(before.rules.size + 1, after.rules.size, "правило разделилось на два")
        assertEquals(before.apply(change).rules.sortedBy { it.id }, after.rules.sortedBy { it.id })
        repo.apply(undo)
        assertEquals(before.rules.sortedBy { it.id }, budget().rules.sortedBy { it.id })
        assertEquals(before.edits.toSet(), budget().edits.toSet())
    }

    @Test
    fun deleteRuleWithExceptionsAndUndo() = runBlocking<Unit> {
        val before = budget()
        // У правила есть исключения из таблицы — удалим его с первого вхождения и вернём.
        val ruleId = before.edits.first().ruleId
        val rule = before.rules.single { it.id == ruleId }
        val first = Forecast(before, before.account.startDate).operations
            .filter { it.source == OperationSource.RULE && it.sourceId == ruleId }
            .minBy { it.nominalDate!! }
        val change = before.delete(first)
        val undo = repo.apply(change)
        val after = budget()
        assertTrue(after.rules.none { it.id == ruleId }, "с первого вхождения — правила не остаётся")
        assertTrue(after.edits.none { it.ruleId == ruleId }, "и его исключений")
        repo.apply(undo)
        assertEquals(before.rules.single { it.id == ruleId }, budget().rules.single { it.id == rule.id })
        assertEquals(before.edits.toSet(), budget().edits.toSet(), "исключения вернулись вместе с правилом")
    }

    @Test
    fun newOneOffKeepsCreationDateWhenChanged() = runBlocking<Unit> {
        val before = budget()
        val food = before.categories.single { it.name == "Еда домой" }.id
        clock = 5_000L
        repo.apply(before.addOneOff(today, Money.rub(350), food, "кофе", today))
        val added = budget().oneOffs.last()
        assertEquals("кофе", added.note)
        assertEquals(OpStatus.FACT, added.status)

        clock = 9_000L
        val op = Forecast(budget(), today).operations.single { it.source == OperationSource.ONE_OFF && it.sourceId == added.id }
        repo.apply(budget().setAmount(op, Money.rub(470)))
        val row = db.budgetDao().oneOffs().single { it.id == added.id }
        assertEquals(47_000L, row.amount)
        assertEquals(5_000L, row.createdAt, "дата создания не меняется")
        assertEquals(9_000L, row.updatedAt)
    }

    @Test
    fun flowEmitsAfterEdit() = runBlocking<Unit> {
        val before = budget()
        val bus = before.op("Автобус", "2026-10-08")
        val change = before.setStatus(bus, OpStatus.FACT)
        repo.apply(change)
        val expected = before.apply(change)
        val emitted = withTimeout(10_000) { repo.budget.first { it == expected } }
        assertEquals(OpStatus.FACT, assertNotNull(emitted).op("Автобус", "2026-10-08").status)
    }

    @Test
    fun categoriesThroughDatabaseAndUndo() = runBlocking<Unit> {
        // Новый раздел, статья, подкатегория и регулярная в ней — каждое отдельной правкой.
        repo.apply(budget().addSection("Дети", SectionKind.EXPENSE))
        val section = budget().sections.last()
        repo.apply(budget().addCategory(section.id, "Секции"))
        val category = budget().categories.last()
        repo.apply(budget().addCategory(0, "Плавание", parentId = category.id))
        val sub = budget().categories.last()
        repo.apply(budget().addRule(Rule(0, sub.id, Money.rub(4_000), Schedule.MonthlyOnDay(5), LocalDate(2026, 11, 5))))
        val before = budget()
        assertEquals(1, before.usage(category.id))

        // Удалить «Секции» с переносом операций в «Развлечения» — и отменить.
        val target = before.categories.single { it.name == "Развлечения" }.id
        val change = before.deleteCategory(category.id, target)
        val undo = repo.apply(change)
        val after = budget()
        assertEquals(before.apply(change), after)
        assertTrue(after.categories.none { it.id == category.id || it.id == sub.id })
        repo.apply(undo)
        assertEquals(before, budget(), "статья и подкатегория вернулись, регулярная — снова в «Плавании»")
    }

    @Test
    fun updateRuleFromDateAndUndo() = runBlocking<Unit> {
        val before = budget()
        val credit = before.rules.single { r -> before.category(r.categoryId).name == "Кредит на мебель (Паша)" }
        val change = before.updateRule(credit, credit.copy(amount = Money.rub(30_000)), from = LocalDate(2026, 11, 1))
        val undo = repo.apply(change)
        val after = budget()
        assertEquals(before.apply(change).rules.sortedBy { it.id }, after.rules.sortedBy { it.id })
        assertEquals(Money.rub(17_247).kopecks / 100, after.op("Кредит на мебель (Паша)", "2026-10-09").amount.kopecks / 100)
        assertEquals(Money.rub(30_000), after.op("Кредит на мебель (Паша)", "2026-11-10").amount)
        repo.apply(undo)
        assertEquals(before, budget())
    }

    @Test
    fun purchasePlanBuyAndUndo() = runBlocking<Unit> {
        val start = budget()
        val food = start.categories.single { it.name == "Еда домой" }.id
        repo.apply(start.addPurchase(Purchase(0, "Зимняя резина", Money.rub(30_000), food, priority = 2)))
        val before = budget()
        val id = before.purchases.single().id
        val planned = before.planPurchase(id, LocalDate(2026, 12, 1))
        val undoPlan = repo.apply(planned)
        val afterPlan = budget()
        assertEquals(before.apply(planned), afterPlan)
        assertEquals(id, afterPlan.oneOffs.single { it.purchaseId != null }.purchaseId)
        val bought = afterPlan.buyPurchase(id, today)
        val undoBuy = repo.apply(bought)
        assertEquals(afterPlan.apply(bought), budget())
        assertEquals(PurchaseStatus.BOUGHT, budget().purchases.single().status)
        repo.apply(undoBuy)
        repo.apply(undoPlan)
        assertEquals(before, budget(), "«Отменить» возвращает «Хочу» без операции")
    }

    @Test
    fun adjustmentAndUndo() = runBlocking<Unit> {
        val before = budget()
        val f = Forecast(before, today)
        val change = f.adjust(today, Money.rub(-143_210), "сверка")
        val undo = repo.apply(change)
        val after = budget()
        assertEquals(before.apply(change), after)
        assertEquals(Money.rub(-143_210), Forecast(after, today).balanceOn(today))
        val again = Forecast(after, today).adjust(today, Money.rub(-150_000))
        repo.apply(again)
        assertEquals(1, budget().adjustments.size, "в один день — одна корректировка")
        val current = budget()
        repo.apply(current.deleteAdjustment(current.adjustments.single().id))
        assertTrue(budget().adjustments.isEmpty())
        repo.apply(undo)
        assertEquals(before, budget())
    }

    @Test
    fun settingsAndUndo() = runBlocking<Unit> {
        val before = budget()
        val change = before.updateSettings(36, Money.rub(-10_000), Money.rub(250_000), Money.rub(7_000))
        clock = 5_000L
        val undo = repo.apply(change)
        val after = budget()
        assertEquals(before.apply(change), after)
        assertEquals(36, after.settings.horizonMonths)
        assertEquals(Money.rub(250_000), after.account.creditLimit)
        repo.apply(undo)
        assertEquals(before, budget())
    }

    @Test
    fun lastEditedAtFollowsMarks() = runBlocking<Unit> {
        assertEquals(1_000L, repo.lastEditedAt(), "после загрузки — время загрузки")
        clock = 9_000L
        val before = budget()
        repo.apply(before.setStatus(before.op("Кредит на мебель (Паша)", "2026-10-09"), OpStatus.FACT))
        assertEquals(9_000L, repo.lastEditedAt())
    }

    @Test
    fun earningsCalendarAndUndo() = runBlocking<Unit> {
        val before = budget()
        val first = before.earners.first()
        val change = before.setMonthly(first.id, YearMonth(2026, 11), Money.rub(160_000)) +
            before.setDailyFact(first.id, LocalDate(2026, 10, 8), Money.rub(7_000)) +
            before.setCalendarDay(CalendarDay(LocalDate(2026, 12, 31), "Выходной"))
        val undo = repo.apply(change)
        assertEquals(before.apply(change), budget())
        repo.apply(undo)
        assertEquals(before, budget(), "«Отменить» возвращает и месяцы, и факты, и календарь")
        val removed = before.deleteEarner(first.id)
        val undoRemove = repo.apply(removed)
        assertTrue(budget().earners.none { it.id == first.id })
        repo.apply(undoRemove)
        assertEquals(before, budget(), "человек вернулся со всеми месяцами")
    }

    @Test
    fun goalsAreStoredAndLeaveWithTheirCategory() = runBlocking<Unit> {
        val before = budget()
        val loan = before.categories.first { it.name.startsWith("Кредит наличными") }
        val other = before.categories.first { it.name.startsWith("Кредит Ани") }
        val change = before.saveDebt(loan.id, Money.rub(280_000), today, 2790, DebtKind.LOAN) + before.setCushion(Money.rub(100_000), today)
        val undo = repo.apply(change)
        val withGoals = budget()
        assertEquals(before.apply(change), withGoals)
        assertEquals(Money.rub(100_000), withGoals.cushion.amount)

        // Статью удалили (операции — в другую): долг уходит вместе с ней, «Отменить» возвращает обоих.
        val removal = withGoals.deleteCategory(loan.id, other.id)
        val undoRemoval = repo.apply(removal)
        assertTrue(budget().debts.isEmpty())
        repo.apply(undoRemoval)
        assertEquals(withGoals, budget())
        repo.apply(undo)
        assertEquals(before, budget())

        // Замена данных целиком (копия, файл) — с долгами.
        repo.replaceAll(withGoals)
        assertEquals(withGoals.debts, budget().debts)
        assertEquals(withGoals.cushion, budget().cushion)
    }
}
