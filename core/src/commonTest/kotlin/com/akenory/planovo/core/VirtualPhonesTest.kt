package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.edit.deleteDebt
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.HORIZONS
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.addPurchase
import com.akenory.planovo.core.edit.addRule
import com.akenory.planovo.core.edit.addSection
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.buyPurchase
import com.akenory.planovo.core.edit.canDeleteSection
import com.akenory.planovo.core.edit.cancelPurchase
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteAdjustment
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.deletePurchase
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.deleteSection
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.moveTargets
import com.akenory.planovo.core.edit.planPurchase
import com.akenory.planovo.core.edit.renameSection
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setArchived
import com.akenory.planovo.core.edit.setCategory
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.updateCategory
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.edit.usage
import com.akenory.planovo.core.edit.wantPurchase
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.TimeIds
import com.akenory.planovo.core.edit.key
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.Version
import com.akenory.planovo.core.sync.merge
import com.akenory.planovo.core.sync.only
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.repair
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * «Виртуальные телефоны» (шаг 9.3 ТЗ «Planovo для двоих»): три телефона с разными часами делают
 * тысячи случайных настоящих правок без связи и в случайные моменты обмениваются ими через «сервер»
 * (он только хранит и раздаёт по порядку, как настоящий). В конце, когда все всё получили,
 * бюджеты на всех телефонах одинаковые до записи, целые (файл Planovo их принимает) и считаются.
 */
class VirtualPhonesTest {
    private val today = LocalDate(2026, 10, 12)

    private fun start(): Budget = Budget(
        account = Account(LocalDate(2026, 10, 1), rub(50_000), rub(100_000)),
        sections = listOf(
            Section(1, "Доходы", SectionKind.INCOME, 0),
            Section(2, "Обязательные", SectionKind.EXPENSE, 1),
            Section(3, "Повседневные", SectionKind.EXPENSE, 2),
        ),
        categories = listOf(
            Category(10, 1, "Зарплата"),
            Category(20, 2, "Кредит"),
            Category(30, 3, "Еда"),
            Category(31, 3, "Кофе", parentId = 30),
            Category(32, 3, "Бензин", order = 1),
        ),
        rules = listOf(
            Rule(1, 10, rub(80_000), Schedule.MonthlyOnDay(10), LocalDate(2026, 10, 10)),
            Rule(2, 20, rub(20_000), Schedule.MonthlyOnDay(15), LocalDate(2026, 10, 15)),
            Rule(3, 30, rub(1_500), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), LocalDate(2026, 10, 3)),
        ),
        oneOffs = listOf(OneOff(1, LocalDate(2026, 10, 5), rub(700), 32, OpStatus.FACT)),
        purchases = listOf(Purchase(1, "Резина", rub(30_000), 32)),
    )

    private fun Budget.normal() = copy(
        sections = sections.sortedBy { it.id },
        categories = categories.sortedBy { it.id },
        rules = rules.sortedBy { it.id },
        edits = edits.sortedWith(compareBy({ it.ruleId }, { it.originalDate })),
        oneOffs = oneOffs.sortedBy { it.id },
        purchases = purchases.sortedBy { it.id },
        adjustments = adjustments.sortedBy { it.id },
        earners = earners.sortedBy { it.id },
        calendar = calendar.sortedBy { it.date },
        debts = debts.sortedBy { it.id },
    )

    /** Случайная настоящая правка на телефоне — как человек в приложении. Невозможная — null. */
    private fun TestPhone.randomEdit(random: Random): Change? {
        val b = budget
        val f = Forecast(b, today, horizonEnd = today.plus(DatePeriod(days = 60)))
        val ops = f.operations.filter { it.source != OperationSource.ADJUSTMENT }
        fun op(): Operation = ops.random(random)
        fun leaf(kind: SectionKind? = null) = b.categories.filter { c ->
            !c.archived && (kind == null || b.sectionOf(c.id).kind == kind)
        }.random(random).id
        fun day(spread: Int) = today.plus(DatePeriod(days = random.nextInt(-spread, spread + 1)))
        fun amount() = Money(random.nextLong(100, 500_000))
        return when (random.nextInt(27)) {
            0, 1, 2 -> b.addOneOff(day(10), amount(), leaf(SectionKind.EXPENSE), "", today)
            3, 4 -> b.setStatus(op(), listOf(OpStatus.FACT, OpStatus.PLAN, OpStatus.SKIPPED).random(random))
            5 -> b.setAmount(op(), amount())
            6 -> b.move(op(), op().date.plus(DatePeriod(days = random.nextInt(-3, 4))))
            7 -> b.delete(op())
            8 -> op().takeIf { it.source == OperationSource.RULE }?.let { b.setAmountFrom(it, amount()) }
            9 -> b.setCategory(op(), leaf())
            10 -> if (random.nextBoolean()) {
                b.addCategory(b.sections.random(random).id, "Статья ${random.nextInt(100)}")
            } else {
                b.addCategory(0, "Подстатья", parentId = b.categories.filter { it.parentId == null }.random(random).id)
            }
            11 -> {
                val c = b.categories.random(random)
                val target = b.moveTargets(c.id).randomOrNull(random)
                if (b.usage(c.id) > 0 && target == null) null else b.deleteCategory(c.id, target?.id)
            }
            12 -> b.categories.random(random).let { b.updateCategory(it.id, it.name + "!", "pool", null) }
            13 -> b.categories.random(random).let { b.setArchived(it.id, !it.archived) }
            14 -> b.addPurchase(Purchase(0, "Покупка", amount(), leaf(SectionKind.EXPENSE)))
            15 -> b.purchases.randomOrNull(random)?.let { b.planPurchase(it.id, day(20)) }
            16 -> b.purchases.randomOrNull(random)?.let { b.buyPurchase(it.id, today) }
            17 -> b.purchases.randomOrNull(random)?.let {
                when (random.nextInt(3)) {
                    0 -> b.cancelPurchase(it.id)
                    1 -> b.wantPurchase(it.id)
                    else -> b.deletePurchase(it.id)
                }
            }
            18 -> if (random.nextInt(3) == 0 && b.adjustments.isNotEmpty()) {
                b.deleteAdjustment(b.adjustments.random(random).id)
            } else {
                f.adjust(today.plus(DatePeriod(days = -random.nextInt(0, 5))), Money(random.nextLong(-10_000_000, 10_000_000)))
            }
            19 -> b.updateSettings(HORIZONS.random(random), Money(random.nextLong(0, 1_000_000)), b.account.creditLimit, Money(random.nextLong(1, 2_000_000)))
            20 -> b.addRule(Rule(0, leaf(), amount(), Schedule.MonthlyOnDay(random.nextInt(1, 29)), day(30)))
            21 -> b.rules.randomOrNull(random)?.let { b.deleteRule(it, if (random.nextBoolean()) null else day(30)) }
            22 -> if (random.nextBoolean()) {
                b.addSection("Раздел ${random.nextInt(100)}", if (random.nextBoolean()) SectionKind.INCOME else SectionKind.EXPENSE)
            } else {
                b.sections.random(random).let { s ->
                    if (b.canDeleteSection(s.id) && random.nextBoolean()) b.deleteSection(s.id) else b.renameSection(s.id, s.name + "*")
                }
            }
            23 -> b.saveDebt(leaf(SectionKind.EXPENSE), amount(), day(10).let { if (it > today) today else it }, random.nextInt(0, 4000).takeIf { random.nextBoolean() }, DebtKind.entries.random(random))
            24 -> b.debts.randomOrNull(random)?.let { b.deleteDebt(it.id) }
            25 -> b.setCushion(amount(), today)
            else -> lastInverse // «Отменить» — обратная правка последней своей
        }
    }

    private fun simulate(seed: Int, steps: Int, syncChance: Int = 4) {
        val random = Random(seed)
        var time = TimeIds.EPOCH_MS + 650L * 86_400_000
        val savedIds = Ids.source
        Ids.source = TimeIds(now = { time }, random = Random(seed * 31 + 7))
        try {
            val server = TestServer()
            val phones = listOf(
                TestPhone(1, start()) { time },
                TestPhone(2, start()) { time + 3_600_000 }, // часы спешат на час
                TestPhone(3, start()) { time - 300_000 }, // отстают на 5 минут
            )
            repeat(steps) { step ->
                time += random.nextLong(1, 120_000)
                val phone = phones.random(random)
                var action = "обмен на телефоне ${phone.node}"
                if (random.nextInt(syncChance) == 0) {
                    phone.sync(server)
                } else {
                    val change = try {
                        phone.randomEdit(random)
                    } catch (e: IllegalArgumentException) {
                        null // такую правку приложение не дало бы сделать
                    } catch (e: IllegalStateException) {
                        null
                    } catch (e: NoSuchElementException) {
                        null
                    }
                    if (change != null) phone.edit(change)
                    action = "правка на телефоне ${phone.node}: $change"
                }
                phones.forEach { it.invariant("seed=$seed, шаг $step ($action)") }
                // Каждый бюджет всегда целый: считается и сохраняется в файл.
                if (step % 25 == 0) phones.forEach { it.check("seed=$seed, шаг $step") }
            }
            // Связь у всех: обмениваемся, пока есть новое.
            var rounds = 0
            while (phones.map { it.sync(server) }.any { it }) {
                time += 1_000
                if (++rounds > 20) fail("seed=$seed: обмен не заканчивается — починки гоняют друг друга")
            }
            val first = phones.first()
            phones.forEach {
                it.check("seed=$seed, в конце")
                val diff = diff(first, it)
                if (diff.isNotEmpty()) fail("seed=$seed: телефон ${it.node} отличается от телефона 1:\n" + diff.joinToString("\n"))
                assertEquals(first.budget.normal(), it.budget.normal())
            }
            val balances = phones.map { p -> Forecast(p.budget, today).let { f -> f.balanceOn(today.plus(DatePeriod(days = 90))) } }
            assertTrue(balances.distinct().size == 1, "seed=$seed: прогноз одинаковый")
        } finally {
            Ids.source = savedIds
        }
    }

    /** Чем отличаются бюджеты двух телефонов — по записям, с метками. */
    private fun diff(a: TestPhone, b: TestPhone): List<String> {
        val out = mutableListOf<String>()
        fun <T> cmp(what: String, x: List<T>, y: List<T>, id: (T) -> Any, key: (T) -> String) {
            val mx = x.associateBy(id)
            val my = y.associateBy(id)
            for (k in (mx.keys + my.keys)) {
                if (mx[k] != my[k]) {
                    val rk = key((mx[k] ?: my[k])!!)
                    out += "$what $k:\n  1: ${mx[k]} ${a.versions[rk]}\n  ${b.node}: ${my[k]} ${b.versions[rk]}"
                }
            }
        }
        cmp("раздел", a.budget.sections, b.budget.sections, { it.id }) { RecordKey.section(it.id) }
        cmp("статья", a.budget.categories, b.budget.categories, { it.id }) { RecordKey.category(it.id) }
        cmp("регулярная", a.budget.rules, b.budget.rules, { it.id }) { RecordKey.rule(it.id) }
        cmp("отметка", a.budget.edits, b.budget.edits, { it.key }) { RecordKey.edit(it.key) }
        cmp("разовая", a.budget.oneOffs, b.budget.oneOffs, { it.id }) { RecordKey.oneOff(it.id) }
        cmp("покупка", a.budget.purchases, b.budget.purchases, { it.id }) { RecordKey.purchase(it.id) }
        cmp("корректировка", a.budget.adjustments, b.budget.adjustments, { it.id }) { RecordKey.adjustment(it.id) }
        cmp("долг", a.budget.debts, b.budget.debts, { it.id }) { RecordKey.debt(it.id) }
        if (a.budget.cushion != b.budget.cushion) out += "подушка: ${a.budget.cushion} / ${b.budget.cushion}"
        if (a.budget.settings != b.budget.settings) out += "настройки: ${a.budget.settings} / ${b.budget.settings}"
        if (a.budget.account != b.budget.account) out += "счёт: ${a.budget.account} / ${b.budget.account}"
        return out
    }

    /** Метка «жива» — запись есть, «удалена» — записи нет. */
    private fun TestPhone.invariant(where: String) {
        val b = budget
        val present = HashSet<String>()
        b.sections.forEach { present += RecordKey.section(it.id) }
        b.categories.forEach { present += RecordKey.category(it.id) }
        b.rules.forEach { present += RecordKey.rule(it.id) }
        b.edits.forEach { present += RecordKey.edit(it.key) }
        b.oneOffs.forEach { present += RecordKey.oneOff(it.id) }
        b.purchases.forEach { present += RecordKey.purchase(it.id) }
        b.adjustments.forEach { present += RecordKey.adjustment(it.id) }
        b.debts.forEach { present += RecordKey.debt(it.id) }
        for ((k, v) in versions) {
            if (k.startsWith("settings") || k == RecordKey.ACCOUNT || k == RecordKey.CUSHION || v.hlc == com.akenory.planovo.core.sync.Hlc.ZERO) continue
            if (!v.deleted && k !in present) fail("$where: телефон $node: $k жива по метке $v, но её нет")
            if (v.deleted && k in present) fail("$where: телефон $node: $k удалена по метке $v, но есть")
        }
    }

    private fun TestPhone.check(where: String) {
        try {
            PlanovoFile.decode(PlanovoFile.encode(budget))
            Forecast(budget, today, horizonEnd = today.plus(DatePeriod(days = 60))).operations
            budget.goals(today)
        } catch (e: Exception) {
            fail("$where: телефон $node — бюджет не целый: ${e.message}")
        }
    }

    @Test
    fun threePhonesConverge() {
        // 40 случайных историй по 400 шагов; перед выпуском гоняли 400 историй и 150 длинных — расхождений нет.
        for (seed in 1..40) simulate(seed, steps = 400)
    }

    @Test
    fun longOfflineThenSync() {
        // Долго без связи (обмен редко) — конфликтов больше.
        for (seed in 100..119) simulate(seed, steps = 800, syncChance = 60)
    }
}
