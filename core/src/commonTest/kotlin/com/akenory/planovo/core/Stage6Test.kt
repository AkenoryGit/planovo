package com.akenory.planovo.core

import com.akenory.planovo.core.TestData.FOOD
import com.akenory.planovo.core.TestData.LOAN
import com.akenory.planovo.core.TestData.SALARY
import com.akenory.planovo.core.TestData.rule
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.MonthState
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.PurchaseAnswer
import com.akenory.planovo.core.calc.answerFor
import com.akenory.planovo.core.calc.monthReport
import com.akenory.planovo.core.calc.purchaseList
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addPurchase
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.buyPurchase
import com.akenory.planovo.core.edit.calculatedWithout
import com.akenory.planovo.core.edit.cancelPurchase
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteAdjustment
import com.akenory.planovo.core.edit.deletePurchase
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.planPurchase
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.updateAdjustment
import com.akenory.planovo.core.edit.updatePurchase
import com.akenory.planovo.core.edit.wantPurchase
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.TimeIds
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.Schedule
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Этап 6: покупки «можно с даты», корректировка счёта, отчёт месяца (ТЗ 4.5, 4.6, 5.4, 5.5). */
class Stage6Test {

    // Старт 05.10.2026 с 10 000 ₽; сегодня 12.10. Зарплата 50 000 10-го, кредит 20 000 15-го,
    // еда 1 000 по субботам с 10.10. Остаток: 12.10 — 59 000, ниже всего — 35 000 на 07.11.
    private val base = TestData.budget(
        "2026-10-05", rub(10_000),
        rules = listOf(
            rule(1, SALARY, rub(50_000), Schedule.MonthlyOnDay(10), "2026-10-10"),
            rule(2, LOAN, rub(20_000), Schedule.MonthlyOnDay(15), "2026-10-15"),
            rule(3, FOOD, rub(1_000), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), "2026-10-10"),
        ),
    )
    private val today = d("2026-10-12")

    private fun forecast(b: Budget, on: String = "2026-10-12") = Forecast(b, d(on), horizonEnd = d("2027-01-31"))

    private fun roundTrip(change: Change, b: Budget): Budget {
        val after = b.apply(change)
        val back = after.apply(b.inverse(change))
        assertEquals(b.oneOffs.sortedBy { it.id }, back.oneOffs.sortedBy { it.id })
        assertEquals(b.purchases.sortedBy { it.id }, back.purchases.sortedBy { it.id })
        assertEquals(b.adjustments.sortedBy { it.id }, back.adjustments.sortedBy { it.id })
        return after
    }

    private fun purchase(amount: Long, title: String = "Покупка", desired: String? = null, priority: Int = 2) =
        Purchase(0, title, rub(amount), FOOD, priority, desiredDate = desired?.let(::d))

    private fun Budget.with(vararg ps: Purchase): Budget = ps.fold(this) { b, p -> b.apply(b.addPurchase(p)) }

    // ——— Покупки ———

    @Test
    fun wantAnswersCanFromOrNotEnough() {
        val f = forecast(base)
        assertEquals(rub(59_000), f.balanceOn(today))
        assertEquals(rub(35_000), f.balanceOn(d("2026-11-07")))
        val b = base.with(purchase(40_000, "Резина"), purchase(100_000, "Ноутбук"), purchase(200_000, "Отпуск"), purchase(30_000, "Куртка", desired = "2026-12-20"))
        val list = forecast(b).purchaseList()
        val answers = list.active.associate { it.purchase.title to it.answer }
        // 40 000: до 07.11 остаток опустится до 35 000 — можно после зарплаты 10.11 (дальше не ниже 61 000).
        assertEquals(PurchaseAnswer.CanFrom(d("2026-11-10")), answers["Резина"])
        // 100 000: до конца горизонта ниже 100 000 впервые не опускается с зарплаты 10.01.
        assertEquals(PurchaseAnswer.CanFrom(d("2027-01-10")), answers["Ноутбук"])
        // 200 000: на конец горизонта 113 000 — не хватает 87 000.
        assertEquals(rub(113_000), forecast(b).balanceOn(d("2027-01-31")))
        assertEquals(PurchaseAnswer.NotEnough(rub(87_000)), answers["Отпуск"])
        // Желаемая дата позже — не раньше неё.
        assertEquals(PurchaseAnswer.CanFrom(d("2026-12-20")), answers["Куртка"])
        // По приоритету (все 2), затем по дате «можно с»; не хватает — в конце.
        assertEquals(listOf("Резина", "Куртка", "Ноутбук", "Отпуск"), list.active.map { it.purchase.title })
        assertTrue(list.done.isEmpty())
    }

    @Test
    fun planBuyCancelAndBack() {
        val b = base.with(purchase(40_000, "Резина"))
        val id = b.purchases.single().id

        // В план на 20.11 — разовая операция; после неё остаток не ниже 21 000 — хватает.
        val planned = roundTrip(b.planPurchase(id, d("2026-11-20")), b)
        val op = planned.oneOffs.single()
        assertEquals(OneOff(op.id, d("2026-11-20"), rub(40_000), FOOD, OpStatus.PLAN, rub(40_000), "", purchaseId = id), op)
        assertTrue(op.id >= TimeIds.FIRST && op.id != id, "у операции свой новый номер")
        assertEquals(PurchaseStatus.PLANNED, planned.purchases.single().status)
        assertEquals(PurchaseAnswer.Planned(d("2026-11-20"), Money.ZERO), forecast(planned).purchaseList().active.single().answer)
        assertEquals("Резина", forecast(planned).operationsOn(d("2026-11-20")).single { it.source == OperationSource.ONE_OFF }.title)

        // На 20.10, до зарплаты, — к 07.11 остаток уйдёт в −5 000: не хватает 5 000.
        val early = roundTrip(planned.planPurchase(id, d("2026-10-20")), planned)
        assertEquals(1, early.oneOffs.size, "перенос, а не вторая операция")
        assertEquals(PurchaseAnswer.Planned(d("2026-10-20"), rub(5_000)), forecast(early).purchaseList().active.single().answer)

        // Куплено: дата плана ещё впереди — значит, сегодня; плановая сумма остаётся.
        val bought = roundTrip(planned.buyPurchase(id, today), planned)
        assertEquals(OpStatus.FACT, bought.oneOffs.single().status)
        assertEquals(today, bought.oneOffs.single().date)
        assertEquals(PurchaseStatus.BOUGHT, bought.purchases.single().status)
        assertEquals(PurchaseAnswer.Bought(today, rub(40_000)), forecast(bought).purchaseList().done.single().answer)

        // Отменить запланированную — операция уходит из расчёта.
        val cancelled = roundTrip(planned.cancelPurchase(id), planned)
        assertTrue(cancelled.oneOffs.isEmpty())
        assertEquals(PurchaseStatus.CANCELLED, cancelled.purchases.single().status)
        // Вернуть в «Хочу».
        assertEquals(PurchaseStatus.WANT, cancelled.apply(cancelled.wantPurchase(id)).purchases.single().status)
        assertTrue(planned.apply(planned.wantPurchase(id)).oneOffs.isEmpty())
    }

    @Test
    fun boughtWithoutPlanIsByFact() {
        val b = base.with(purchase(3_000, "Чайник"))
        val after = roundTrip(b.buyPurchase(b.purchases.single().id, today), b)
        val op = after.oneOffs.single()
        assertEquals(OpStatus.FACT, op.status)
        assertNull(op.plannedAmount, "не планировали — «по факту»")
        assertEquals(rub(56_000), forecast(after).balanceOn(today))
    }

    @Test
    fun editingOperationUpdatesPurchase() {
        val b = base.with(purchase(40_000, "Резина"))
        val id = b.purchases.single().id
        val planned = b.apply(b.planPurchase(id, d("2026-11-20")))
        val op = forecast(planned).operationsOn(d("2026-11-20")).single { it.purchaseId == id }
        // Свайп «прошло» — куплено; сумма плана в карточке — и у покупки; пропуск — отменено; удаление — снова «Хочу».
        assertEquals(PurchaseStatus.BOUGHT, roundTrip(planned.setStatus(op, OpStatus.FACT), planned).purchases.single().status)
        val cheaper = roundTrip(planned.setAmount(op, rub(35_000)), planned).purchases.single()
        assertEquals(PurchaseStatus.PLANNED, cheaper.status)
        assertEquals(rub(35_000), cheaper.amount)
        assertEquals(PurchaseStatus.CANCELLED, planned.apply(planned.setStatus(op, OpStatus.SKIPPED)).purchases.single().status)
        val deleted = roundTrip(planned.delete(op), planned)
        assertEquals(PurchaseStatus.WANT, deleted.purchases.single().status)
        assertTrue(deleted.oneOffs.isEmpty())
    }

    @Test
    fun updateAndDeletePurchase() {
        val b = base.with(purchase(40_000, "Резина"))
        val id = b.purchases.single().id
        val planned = b.apply(b.planPurchase(id, d("2026-11-20")))
        val p = planned.purchases.single()
        val edited = roundTrip(planned.updatePurchase(p.copy(amount = rub(45_000), title = " Зимняя резина ", priority = 1)), planned)
        assertEquals("Зимняя резина", edited.purchases.single().title)
        assertEquals(PurchaseStatus.PLANNED, edited.purchases.single().status, "статус правкой не меняется")
        assertEquals(rub(45_000), edited.oneOffs.single().amount)
        assertEquals(rub(45_000), edited.oneOffs.single().plannedAmount)
        assertTrue(planned.updatePurchase(p).isEmpty)

        // Удалить запланированную — уходит и операция; купленную — операция остаётся в истории.
        assertTrue(roundTrip(planned.deletePurchase(id), planned).oneOffs.isEmpty())
        val bought = planned.apply(planned.buyPurchase(id, today))
        val gone = roundTrip(bought.deletePurchase(id), bought)
        assertTrue(gone.purchases.isEmpty())
        assertEquals(null, gone.oneOffs.single().purchaseId)
        assertEquals("Резина", gone.oneOffs.single().note)
    }

    // ——— Корректировка счёта ———

    @Test
    fun adjustmentAnchorsBalance() {
        // «По расчёту 59 000, у вас 55 000, разница −4 000».
        val f = forecast(base)
        val change = f.adjust(today, rub(55_000), " сверка ")
        val adjusted = roundTrip(change, base)
        val adj = adjusted.adjustments.single()
        assertEquals(rub(59_000), adj.calculated)
        assertEquals(rub(-4_000), adj.difference)
        assertEquals("сверка", adj.note)
        val g = forecast(adjusted)
        assertEquals(rub(55_000), g.balanceOn(today))
        assertEquals(rub(35_000), g.balanceOn(d("2026-10-15")))
        val op = g.operationsOn(today).single()
        assertEquals(OperationSource.ADJUSTMENT, op.source)
        assertEquals(rub(-4_000), op.effect)

        // Забытая трата до сверки не сдвигает прогноз после неё — банк её уже учёл; разница меньше.
        val forgotten = adjusted.copy(oneOffs = listOf(OneOff(1, d("2026-10-11"), rub(500), LOAN, OpStatus.FACT)))
        val h = forecast(forgotten)
        assertEquals(rub(55_000), h.balanceOn(today))
        assertEquals(rub(-3_500), h.operationsOn(today).single { it.source == OperationSource.ADJUSTMENT }.effect)
        assertEquals(rub(58_500), h.calculatedOn(today))
    }

    @Test
    fun oneAdjustmentPerDayEditAndDelete() {
        val first = base.apply(forecast(base).adjust(today, rub(55_000)))
        // Повторная в тот же день заменяет.
        val again = roundTrip(forecast(first).adjust(today, rub(56_000)), first)
        assertEquals(1, again.adjustments.size)
        assertEquals(rub(56_000), forecast(again).balanceOn(today))
        // На другую дату — переезжает.
        val id = again.adjustments.single().id
        val moved = roundTrip(forecast(again).updateAdjustment(id, d("2026-10-11"), rub(58_000)), again)
        assertEquals(d("2026-10-11"), moved.adjustments.single().date)
        assertEquals(rub(58_000), forecast(moved).balanceOn(d("2026-10-11")))
        assertEquals(rub(58_000), forecast(moved).balanceOn(today))
        // Удалить — снова по расчёту.
        val deleted = roundTrip(moved.deleteAdjustment(moved.adjustments.single().id), moved)
        assertEquals(rub(59_000), forecast(deleted).balanceOn(today))
        // На дату старта — заменяет сумму на старте.
        val atStart = base.apply(forecast(base).adjust(d("2026-10-05"), rub(12_000)))
        assertEquals(rub(12_000), forecast(atStart).balanceOn(d("2026-10-05")))
        assertEquals(rub(61_000), forecast(atStart).balanceOn(today))
    }

    // ——— Отчёт месяца ———

    @Test
    fun currentMonthPlanToDateAndFact() {
        val coffee = Category(22, 2, "Кофе", parentId = FOOD)
        val b = base.copy(
            categories = base.categories + coffee,
            oneOffs = listOf(OneOff(1, d("2026-10-11"), rub(300), 22, OpStatus.FACT)),
        )
        val f = forecast(b)
        val salaryOp = f.operationsOn(d("2026-10-10")).single { it.categoryId == SALARY }
        val marked = b.apply(b.setAmount(salaryOp, rub(48_000))).let { it.apply(it.setStatus(salaryOp, OpStatus.FACT)) }
        val r = forecast(marked).monthReport(YearMonth(2026, 10))
        assertEquals(MonthState.CURRENT, r.state)
        assertEquals(today, r.asOf)

        val income = r.sections[0].lines.single()
        assertEquals(rub(50_000), income.plan)
        assertEquals(rub(48_000), income.fact)
        assertEquals(rub(-2_000), income.difference)
        assertEquals(Money.ZERO, income.unchecked)

        val expenses = r.sections[1].lines.associateBy { it.categoryId }
        val loan = expenses.getValue(LOAN)
        assertEquals(rub(20_000), loan.plan)
        assertEquals(Money.ZERO, loan.planToDate, "15.10 ещё впереди")
        val food = expenses.getValue(FOOD)
        assertEquals(rub(4_000), food.plan, "4 субботы")
        assertEquals(rub(1_000), food.planToDate)
        assertEquals(rub(300), food.fact, "кофе — подкатегория еды")
        assertEquals(Money.ZERO, food.unchecked, "неделя 10–16.10 ещё идёт: из неё взято 300, остальное впереди")
        assertEquals(listOf(22L), food.subs.map { it.categoryId })
        assertEquals(rub(300), food.subs.single().fact)
        assertEquals(rub(24_000), r.sections[1].plan)
    }

    @Test
    fun pastAndFutureMonths() {
        val adjusted = base.apply(forecast(base).adjust(today, rub(55_000)))
        // Ноябрь 12.11: октябрь прошёл — сравниваем с планом целиком.
        val f = forecast(adjusted, on = "2026-11-12")
        val october = f.monthReport(YearMonth(2026, 10))
        assertEquals(MonthState.PAST, october.state)
        assertEquals(d("2026-10-31"), october.asOf)
        assertEquals(october.sections[1].plan, october.sections[1].planToDate)
        assertEquals(listOf(rub(-4_000)), october.adjustments.map { it.effect })
        val december = f.monthReport(YearMonth(2026, 12))
        assertEquals(MonthState.FUTURE, december.state)
        assertNull(december.asOf)
        assertEquals(Money.ZERO, december.sections[1].planToDate)
    }

    // ——— Замечания проверки этапа 6 ———

    @Test
    fun operationNoteSurvivesPurchaseEdits() {
        val b = base.with(purchase(40_000, "Резина"))
        val id = b.purchases.single().id
        val planned = b.apply(b.planPurchase(id, d("2026-11-20")))
        val withNote = planned.copy(oneOffs = planned.oneOffs.map { it.copy(note = "шиномонтаж на Мельникайте") })
        val p = withNote.purchases.single()
        val reprioritized = withNote.apply(withNote.updatePurchase(p.copy(priority = 1)))
        assertEquals("шиномонтаж на Мельникайте", reprioritized.oneOffs.single().note)
        val moved = withNote.apply(withNote.planPurchase(id, d("2026-11-25")))
        assertEquals("шиномонтаж на Мельникайте", moved.oneOffs.single().note)
        val renoted = withNote.apply(withNote.updatePurchase(p.copy(note = "R16")))
        assertEquals("R16", renoted.oneOffs.single().note, "поменяли заметку покупки — и у операции")
    }

    @Test
    fun boughtAmountFollowsOperation() {
        val b = base.with(purchase(40_000, "Резина"))
        val id = b.purchases.single().id
        val bought = b.apply(b.buyPurchase(id, today))
        val op = forecast(bought).operationsOn(today).single { it.purchaseId == id }
        val cheaper = roundTrip(bought.setAmount(op, rub(37_500)), bought)
        assertEquals(rub(37_500), cheaper.purchases.single().amount)
        val edited = roundTrip(bought.updatePurchase(bought.purchases.single().copy(amount = rub(38_000))), bought)
        assertEquals(rub(38_000), edited.oneOffs.single().amount)
    }

    @Test
    fun desiredDateBeyondHorizon() {
        val f = forecast(base)
        assertEquals(PurchaseAnswer.CanFrom(d("2027-03-01")), f.answerFor(purchase(1_000, desired = "2027-03-01").copy(id = 9)))
        assertEquals(PurchaseAnswer.NotEnough(rub(87_000)), f.answerFor(purchase(200_000, desired = "2027-03-01").copy(id = 9)))
    }

    @Test
    fun adjustmentEditFallbacks() {
        val adjusted = base.apply(forecast(base).adjust(d("2026-10-11"), rub(50_000)))
        val f = forecast(adjusted)
        val id = adjusted.adjustments.single().id
        // Перенос на 12.10: расчёт без самой корректировки — 59 000, а не 50 000 − 0.
        assertEquals(rub(50_000), f.calculatedOn(today))
        assertEquals(rub(59_000), f.calculatedWithout(id, today))
        assertEquals(rub(59_000), f.calculatedWithout(id, d("2026-10-11")), "тот же день — расчёт без неё и так")
        // Корректировку удалили, а правку сохраняют — записывается новая.
        val gone = adjusted.apply(adjusted.deleteAdjustment(id))
        val saved = gone.apply(forecast(gone).updateAdjustment(id, today, rub(55_000)))
        assertEquals(rub(55_000), forecast(saved).balanceOn(today))
    }

    @Test
    fun reportCountsStartDayAsHistory() {
        // Старт 05.10; в день старта из таблицы — трата фактом без плана и правило с 01.10 без отметок.
        val b = base.copy(
            rules = base.rules + rule(4, LOAN, rub(3_000), Schedule.MonthlyOnDay(1), "2026-10-01"),
            oneOffs = listOf(OneOff(1, d("2026-10-05"), rub(700), FOOD, OpStatus.FACT)),
        )
        val r = forecast(b).monthReport(YearMonth(2026, 10)).sections[1].lines.associateBy { it.categoryId }
        val food = r.getValue(FOOD)
        assertEquals(rub(700), food.fact)
        assertEquals(rub(700) + rub(1_000), food.planToDate, "трата в день старта — как в плане, плюс суббота 10.10")
        val loan = r.getValue(LOAN)
        assertEquals(rub(3_000), loan.fact, "01.10 — до старта: уже в сумме на старте")
        assertEquals(Money.ZERO, loan.unchecked)
    }

    @Test
    fun paidEarlyCountsAsDueMovedLaterDoesNot() {
        // Кредит 15.10 оплатили заранее 11.10 — к сегодня (12.10) он «прошёл как в плане», не перерасход.
        val f = forecast(base)
        val loanOp = f.operationsOn(d("2026-10-15")).single { it.categoryId == LOAN }
        val early = base.apply(base.move(loanOp, d("2026-10-11"))).let { b ->
            val op = forecast(b).operationsOn(d("2026-10-11")).single { it.categoryId == LOAN }
            b.apply(b.setStatus(op, OpStatus.FACT))
        }
        val loan = forecast(early).monthReport(YearMonth(2026, 10)).sections[1].lines.single { it.categoryId == LOAN }
        assertEquals(rub(20_000), loan.planToDate)
        assertEquals(Money.ZERO, loan.difference)
        // Еду 10.10 перенесли на 20.10 — к сегодня её ещё не должно было быть.
        val foodOp = f.operationsOn(d("2026-10-10")).single { it.categoryId == FOOD }
        val later = base.apply(base.move(foodOp, d("2026-10-20")))
        val food = forecast(later).monthReport(YearMonth(2026, 10)).sections[1].lines.single { it.categoryId == FOOD }
        assertEquals(Money.ZERO, food.planToDate)
    }
}

