package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.HORIZONS
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.addPurchase
import com.akenory.planovo.core.edit.addRule
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.buyPurchase
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.moveTargets
import com.akenory.planovo.core.edit.planPurchase
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setCategory
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.edit.usage
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.io.PlanovoFile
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
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.Version
import com.akenory.planovo.core.sync.merge
import com.akenory.planovo.core.sync.only
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.repair
import com.akenory.planovo.client.Syncer
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Сквозной путь (ТЗ, раздел «Качество»): три телефона одной семьи — два у Димы, один у Марины —
 * делают случайные настоящие правки ядром, обмениваются ими через этот сервер по HTTP (с настоящим
 * PostgreSQL), иногда теряют ответ на отправку и отправляют снова, забирают порциями случайного размера.
 * В конце у всех одинаковый бюджет и прогноз; четвёртый телефон, вошедший последним, собирает тот же
 * бюджет из всего журнала семьи. Семью создаёт Дима из своих данных (снимок — первой записью журнала),
 * остальные телефоны собирают из журнала тот же бюджет. Обмен — настоящим клиентом приложения
 * (`Syncer` + `PlanovoApi`, модуль client), как на телефоне.
 */
class PhonesThroughServerTest {
    private val server = TestServer()
    private val today = LocalDate(2026, 10, 12)

    @AfterTest
    fun close() = server.close()

    /** Случайная настоящая правка на телефоне — как человек в приложении. Невозможная — null. */
    private fun MemoryPhone.randomEdit(random: Random): Change? {
        val b = budget
        val f = Forecast(b, today, horizonEnd = today.plus(DatePeriod(days = 60)))
        val ops = f.operations.filter { it.source != OperationSource.ADJUSTMENT }
        fun op(): Operation = ops.random(random)
        fun leaf(kind: SectionKind? = null) = b.categories.filter { c ->
            !c.archived && (kind == null || b.sectionOf(c.id).kind == kind)
        }.random(random).id
        fun day(spread: Int) = today.plus(DatePeriod(days = random.nextInt(-spread, spread + 1)))
        fun amount() = Money(random.nextLong(100, 500_000))
        return when (random.nextInt(16)) {
            0, 1, 2 -> b.addOneOff(day(10), amount(), leaf(SectionKind.EXPENSE), "", today)
            3, 4 -> b.setStatus(op(), listOf(OpStatus.FACT, OpStatus.PLAN, OpStatus.SKIPPED).random(random))
            5 -> b.setAmount(op(), amount())
            6 -> b.move(op(), op().date.plus(DatePeriod(days = random.nextInt(-3, 4))))
            7 -> b.delete(op())
            8 -> op().takeIf { it.source == OperationSource.RULE }?.let { b.setAmountFrom(it, amount()) }
            9 -> b.setCategory(op(), leaf())
            10 -> b.addCategory(b.sections.random(random).id, "Статья ${random.nextInt(100)}")
            11 -> {
                val c = b.categories.random(random)
                val target = b.moveTargets(c.id).randomOrNull(random)
                if (b.usage(c.id) > 0 && target == null) null else b.deleteCategory(c.id, target?.id)
            }
            12 -> if (random.nextBoolean()) {
                b.addPurchase(Purchase(0, "Покупка", amount(), leaf(SectionKind.EXPENSE)))
            } else {
                b.purchases.randomOrNull(random)?.let { if (random.nextBoolean()) b.planPurchase(it.id, day(20)) else b.buyPurchase(it.id, today) }
            }
            13 -> f.adjust(today.plus(DatePeriod(days = -random.nextInt(0, 5))), Money(random.nextLong(-10_000_000, 10_000_000)))
            14 -> if (random.nextBoolean()) {
                b.updateSettings(HORIZONS.random(random), Money(random.nextLong(0, 1_000_000)), b.account.creditLimit, Money(random.nextLong(1, 2_000_000)))
            } else {
                b.rules.randomOrNull(random)?.let { b.deleteRule(it, if (random.nextBoolean()) null else day(30)) }
                    ?: b.addRule(Rule(0, leaf(), amount(), Schedule.MonthlyOnDay(random.nextInt(1, 29)), day(30)))
            }
            else -> lastInverse // «Отменить»
        }
    }

    private fun start(): Budget = Budget(
        account = Account(LocalDate(2026, 10, 1), Money.rub(50_000), Money.rub(100_000)),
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
            Rule(1, 10, Money.rub(80_000), Schedule.MonthlyOnDay(10), LocalDate(2026, 10, 10)),
            Rule(2, 20, Money.rub(20_000), Schedule.MonthlyOnDay(15), LocalDate(2026, 10, 15)),
            Rule(3, 30, Money.rub(1_500), Schedule.Weekly(setOf(DayOfWeek.SATURDAY)), LocalDate(2026, 10, 3)),
        ),
        oneOffs = listOf(OneOff(1, LocalDate(2026, 10, 5), Money.rub(700), 32, OpStatus.FACT)),
        purchases = listOf(Purchase(1, "Резина", Money.rub(30_000), 32)),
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
    )

    /** Итог одной истории: изменений в журнале семьи, отправлено повторно, починок. */
    private data class Stats(val changes: Long, val resent: Int, val repairs: Int)

    private fun simulate(seed: Int, steps: Int, syncChance: Int): Stats {
        val family = server.family(people = 2, phones = 2)
        var stats: Stats? = null
        // Токены: Дима — телефоны 1 и 2, Марина — 3 и 4 (четвёртый войдёт в конце).
        server.withApp { _ ->
            // Клиент как в приложении — без своих настроек: JSON и ошибки берёт на себя PlanovoApi.
            val http = createClient { }
            val random = Random(seed)
            var time = 1_790_000_000_000L
            val dima = MemoryPhone(101, start()) { time }
            val phones = listOf(
                dima,
                MemoryPhone(102) { time + 3_600_000 }, // часы спешат на час
                MemoryPhone(201) { time - 300_000 }, // отстают на 5 минут
            )
            val tokens = mapOf(101L to family.tokens[0], 102L to family.tokens[1], 201L to family.tokens[2])
            suspend fun MemoryPhone.exchange(lose: Boolean = true) = also { loseAnswers = if (lose) random else null }
                .sync(http, tokens.getValue(node), pullLimit = 1 + random.nextInt(40))

            // Дима создаёт семью из своих данных; второй его телефон и телефон Марины собирают их из журнала.
            dima.startFamily()
            dima.exchange(lose = false)
            for (p in phones.drop(1)) p.join(MemoryPhone.api(http, tokens.getValue(p.node)).let { Syncer(it, p, pullLimit = 7).journal() })
            for (p in phones) assertEquals(start().normal(), p.budget.normal(), "seed=$seed: у телефона ${p.node} данные Димы")

            repeat(steps) { step ->
                time += random.nextLong(1, 120_000)
                val phone = phones.random(random)
                if (random.nextInt(syncChance) == 0) {
                    phone.exchange()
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
                    if (change != null) {
                        try {
                            phone.edit(change)
                        } catch (e: Exception) {
                            fail("seed=$seed, шаг $step: правка не применилась: ${e.message}")
                        }
                    }
                }
            }
            // Связь у всех: обмениваемся, пока есть новое (ответы больше не теряются).
            var rounds = 0
            while (phones.map { it.exchange(lose = false) }.any { it.sent > 0 || it.received > 0 }) {
                time += 1_000
                if (++rounds > 20) fail("seed=$seed: обмен не заканчивается")
            }
            val first = phones.first()
            for (p in phones) {
                PlanovoFile.decode(PlanovoFile.encode(p.budget)) // бюджет целый
                assertEquals(first.budget.normal(), p.budget.normal(), "seed=$seed: телефон ${p.node} отличается")
            }
            val horizon = today.plus(DatePeriod(days = 90))
            val balances = phones.map { Forecast(it.budget, today).balanceOn(horizon) }.distinct()
            assertEquals(1, balances.size, "seed=$seed: прогноз одинаковый на всех телефонах")

            // Новый телефон Марины: собирает бюджет из всего журнала семьи с первого номера.
            val late = MemoryPhone(202) { time }
            late.join(Syncer(MemoryPhone.api(http, family.tokens[3]), late, pullLimit = 1 + random.nextInt(40)).journal())
            assertEquals(first.budget.normal(), late.budget.normal(), "seed=$seed: новый телефон собрал другой бюджет")
            assertEquals(0, late.outbox.size, "seed=$seed: новому телефону нечего чинить")
            stats = Stats(late.cursor, phones.sumOf { it.resent }, phones.sumOf { it.repairs })
        }
        return stats!!
    }

    private fun report(name: String, all: List<Stats>) {
        val line = "$name — историй: ${all.size}, изменений через сервер: ${all.sumOf { it.changes }}, " +
            "отправлено повторно: ${all.sumOf { it.resent }}, починок: ${all.sumOf { it.repairs }}"
        println("Сквозной путь, $line")
        // Сборка «Сервер» показывает эти строки в итоге тестов.
        java.io.File("build/sync-report.txt").appendText(line + "\n")
    }

    @Test
    fun threePhonesConverge() {
        report("часто на связи", (1..6).map { simulate(it, steps = 250, syncChance = 4) })
    }

    @Test
    fun longOfflineThenSync() {
        report("долго без связи", (100..103).map { simulate(it, steps = 400, syncChance = 50) })
    }
}
