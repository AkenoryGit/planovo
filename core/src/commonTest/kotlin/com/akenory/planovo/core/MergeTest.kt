package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.edit.key
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.reorderCategories
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.updateRule
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.TimeIds
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Слияние правок Димы и Марины — по строке на каждое правило таблицы «Правила при одновременных правках»
 * ТЗ «Planovo для двоих» (шаг 9.3). Оба телефона без связи правят, потом обмениваются — итог одинаковый.
 */
class MergeTest {
    private val today = LocalDate(2026, 10, 12)
    private var time = TimeIds.EPOCH_MS + 650L * 86_400_000

    private val base = Budget(
        account = Account(LocalDate(2026, 10, 1), rub(50_000)),
        sections = listOf(Section(1, "Доходы", SectionKind.INCOME, 0), Section(3, "Повседневные", SectionKind.EXPENSE, 1)),
        categories = listOf(Category(10, 1, "Зарплата"), Category(20, 3, "Кредит"), Category(30, 3, "Еда"), Category(32, 3, "Бензин", order = 1)),
        rules = listOf(
            Rule(1, 10, rub(80_000), Schedule.MonthlyOnDay(10), LocalDate(2026, 10, 10)),
            Rule(2, 20, rub(20_000), Schedule.MonthlyOnDay(15), LocalDate(2026, 10, 15)),
        ),
        oneOffs = listOf(OneOff(1, LocalDate(2026, 10, 5), rub(700), 32, OpStatus.FACT)),
    )

    private val server = TestServer()
    private val dima = TestPhone(1, base) { time }
    private val marina = TestPhone(2, base) { time }

    /** Подождать [ms] миллисекунд. */
    private fun later(ms: Long = 1_000) {
        time += ms
    }

    /** Связь появилась у обоих: обмениваются, пока есть новое. Бюджеты должны совпасть. */
    private fun exchange() {
        var rounds = 0
        while ((dima.sync(server) or marina.sync(server)) && ++rounds < 10) later(10)
        assertEquals(dima.budget.normal(), marina.budget.normal(), "у Димы и Марины одинаково")
    }

    private fun Budget.normal() = copy(
        sections = sections.sortedBy { it.id }, categories = categories.sortedBy { it.id }, rules = rules.sortedBy { it.id },
        edits = edits.sortedWith(compareBy({ it.ruleId }, { it.originalDate })), oneOffs = oneOffs.sortedBy { it.id },
        purchases = purchases.sortedBy { it.id }, adjustments = adjustments.sortedBy { it.id },
    )

    private fun TestPhone.op(ruleId: Long, date: String): Operation =
        Forecast(budget, today, today.plus(DatePeriod(days = 90))).operations.single { it.source == OperationSource.RULE && it.sourceId == ruleId && it.date == d(date) }

    private fun TestPhone.oneOff(id: Long): Operation =
        Forecast(budget, today, today.plus(DatePeriod(days = 90))).operations.single { it.source == OperationSource.ONE_OFF && it.sourceId == id }

    @Test
    fun bothChangedOneRecordLaterWins() {
        val loan = base.rules.single { it.id == 2L }
        dima.edit(dima.budget.updateRule(loan, loan.copy(amount = rub(21_000)), from = null))
        later()
        marina.edit(marina.budget.updateRule(loan, loan.copy(amount = rub(22_000)), from = null))
        exchange()
        assertEquals(rub(22_000), dima.budget.rules.single { it.id == 2L }.amount, "осталась более поздняя — Марины")
    }

    @Test
    fun laterThanDeleteBringsRecordBack() {
        dima.edit(dima.budget.delete(dima.oneOff(1)))
        later()
        marina.edit(marina.budget.setAmount(marina.oneOff(1), rub(750)))
        exchange()
        assertEquals(rub(750), dima.budget.oneOffs.single { it.id == 1L }.amount, "изменили позже удаления — запись вернулась")
    }

    @Test
    fun deleteLaterThanChangeWins() {
        marina.edit(marina.budget.setAmount(marina.oneOff(1), rub(750)))
        later()
        dima.edit(dima.budget.delete(dima.oneOff(1)))
        exchange()
        assertTrue(marina.budget.oneOffs.none { it.id == 1L }, "удалили позже — записи нет")
    }

    @Test
    fun bothMarkedDoneOneMark() {
        dima.edit(dima.budget.setStatus(dima.op(2, "2026-10-15"), OpStatus.FACT))
        later()
        marina.edit(marina.budget.setStatus(marina.op(2, "2026-10-15"), OpStatus.FACT))
        exchange()
        assertEquals(1, dima.budget.edits.size, "одна отметка, без дублей")
        assertEquals(1, Forecast(dima.budget, today).operations.count { it.sourceId == 2L && it.date == d("2026-10-15") })
    }

    @Test
    fun categoryDeletedWhileSpendingComesBackToArchive() {
        // Марина без связи заправилась, Дима в это время удалил «Бензин», перенеся траты в «Еду».
        marina.edit(marina.budget.addOneOff(today, rub(2_500), 32, "АЗС", today))
        val fuel = marina.budget.oneOffs.last().id
        later()
        dima.edit(dima.budget.deleteCategory(32, moveTo = 30))
        exchange()
        val category = dima.budget.categories.single { it.id == 32L }
        assertTrue(category.archived, "статья вернулась — в архив")
        assertEquals("Бензин", category.name, "в последнем виде")
        assertEquals(32L, dima.budget.oneOffs.single { it.id == fuel }.categoryId, "трата Марины на месте")
        assertEquals(30L, dima.budget.oneOffs.single { it.id == 1L }.categoryId, "старая трата перенесена, как хотел Дима")
    }

    @Test
    fun ruleSplitArrivesWhole() {
        // Декабрь уже оплачен заранее; Дима меняет сумму кредита с ноября — правило делится.
        dima.edit(dima.budget.setStatus(dima.op(2, "2026-12-15"), OpStatus.FACT))
        later()
        dima.edit(dima.budget.setAmountFrom(dima.op(2, "2026-11-15"), rub(22_000)))
        exchange()
        assertEquals(3, marina.budget.rules.size, "обе части правила пришли вместе")
        val newRule = marina.budget.rules.single { it.id !in setOf(1L, 2L) }.id
        assertEquals(OpStatus.FACT, marina.op(newRule, "2026-12-15").status, "отметка декабря переехала к новой части")
        assertEquals(rub(22_000), marina.op(newRule, "2026-11-15").amount)
    }

    @Test
    fun twoAdjustmentsOneDayLaterStays() {
        dima.edit(Forecast(dima.budget, today).adjust(today, rub(40_000)))
        later()
        marina.edit(Forecast(marina.budget, today).adjust(today, rub(41_000)))
        exchange()
        assertEquals(rub(41_000), dima.budget.adjustments.single().actual, "в день одна — более поздняя")
    }

    @Test
    fun bothReorderedLaterOrder() {
        dima.edit(dima.budget.reorderCategories(listOf(32, 30, 20)))
        later()
        marina.edit(marina.budget.reorderCategories(listOf(20, 32, 30)))
        exchange()
        val order = dima.budget.categories.filter { it.sectionId == 3L }.sortedWith(compareBy({ it.order }, { it.id })).map { it.id }
        assertEquals(listOf(20L, 32L, 30L), order, "порядок Марины целиком, не смесь двух")
    }

    @Test
    fun settingsEachOwnLaterValue() {
        val b = base
        dima.edit(dima.budget.updateSettings(b.settings.horizonMonths, rub(10_000), b.account.creditLimit, b.settings.largeOperation))
        later()
        marina.edit(marina.budget.updateSettings(36, b.settings.minimum, b.account.creditLimit, b.settings.largeOperation))
        exchange()
        assertEquals(rub(10_000), marina.budget.settings.minimum, "минимум Димы")
        assertEquals(36, dima.budget.settings.horizonMonths, "горизонт Марины")
    }

    @Test
    fun undoTravelsLikeAnyEdit() {
        dima.edit(dima.budget.addOneOff(today, rub(300), 30, "кофе", today))
        exchange()
        assertEquals(2, marina.budget.oneOffs.size)
        later()
        dima.edit(requireNotNull(dima.lastInverse))
        exchange()
        assertEquals(1, marina.budget.oneOffs.size, "«Отменить» дошло до Марины")
    }

    @Test
    fun markMadeBeforeRuleDeletionDoesNotComeBack() {
        // Марина отметила платёж; Дима, не зная об этом, удалил регулярную целиком и тут же отменил.
        marina.edit(marina.budget.setStatus(marina.op(2, "2026-10-15"), OpStatus.FACT))
        later()
        val loan = dima.budget.rules.single { it.id == 2L }
        dima.edit(dima.budget.deleteRule(loan, from = null))
        later()
        dima.edit(requireNotNull(dima.lastInverse))
        exchange()
        assertTrue(dima.budget.rules.any { it.id == 2L }, "регулярная вернулась")
        assertNull(dima.budget.edits.firstOrNull { it.ruleId == 2L }, "отметка, сделанная до удаления, ушла вместе с ним")
    }

    @Test
    fun markOfRuleDeletedLaterIsDropped() {
        dima.edit(dima.budget.deleteRule(dima.budget.rules.single { it.id == 2L }, from = null))
        later()
        // Марина не знает об удалении и отмечает платёж позже — регулярной всё равно нет.
        marina.edit(marina.budget.setStatus(marina.op(2, "2026-10-15"), OpStatus.FACT))
        exchange()
        assertTrue(marina.budget.rules.none { it.id == 2L })
        assertTrue(marina.budget.edits.none { it.key == EditKey(2, d("2026-10-15")) }, "отметка без регулярной не остаётся")
        assertTrue(dima.versions.getValue("edit:2:2026-10-15").deleted)
    }

    @Test
    fun changesArriveInAnyOrder() {
        // Те же правки, разный порядок прихода — итог один.
        dima.edit(dima.budget.addOneOff(today, rub(100), 30, "", today))
        later()
        dima.edit(dima.budget.setAmount(dima.oneOff(dima.budget.oneOffs.last().id), rub(200)))
        later()
        marina.edit(marina.budget.delete(marina.oneOff(1)))
        val third = TestPhone(3, base) { time }
        val entries = dima.outbox + marina.outbox
        third.receive(entries.reversed())
        exchange()
        assertEquals(dima.budget.normal(), third.budget.normal(), "третий телефон получил всё задом наперёд — то же самое")
    }
}
