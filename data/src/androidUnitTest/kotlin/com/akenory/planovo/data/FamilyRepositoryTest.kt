package com.akenory.planovo.data

import com.akenory.planovo.core.sync.FamilyLink
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.addPurchase
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.buyPurchase
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.moveTargets
import com.akenory.planovo.core.edit.planPurchase
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setCategory
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.edit.usage
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.SyncStore
import com.akenory.planovo.core.sync.snapshotKeys
import com.akenory.planovo.core.wire.StoredChange
import com.akenory.planovo.data.db.PlanovoDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Телефон в семье на настоящей базе Room (шаг 11.1): создать семью из своих данных, собрать данные семьи
 * на другом телефоне, обмениваться правками. Сервер здесь — список в памяти с номерами 1, 2, 3…
 * (настоящий сервер и клиент — в сборке «Сервер»); проверяется база: транзакции, связи, метки, «к отправке».
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FamilyRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbs = mutableListOf<PlanovoDatabase>()
    private var time = 1_791_800_000_000L
    private val today = LocalDate(2026, 10, 12)

    private val family = 7L
    private val dima = 42L
    private val marina = 43L

    @After
    fun tearDown() = dbs.forEach { it.close() }

    private fun phone(node: Long, data: Budget? = TestFiles.golden().withBuiltInCalendar(), skew: Long = 0): BudgetRepository {
        val db = Room.inMemoryDatabaseBuilder(context, PlanovoDatabase::class.java).allowMainThreadQueries().build()
        dbs += db
        val repo = BudgetRepository(db, device = { node }) { time + skew }
        if (data != null) runBlocking { repo.replaceAll(data) }
        return repo
    }

    /** Сервер в памяти: журнал семьи с номерами без пропусков, повтор — тот же номер. */
    private class Server {
        val log = mutableListOf<StoredChange>()

        suspend fun push(store: SyncStore, author: Long): Int {
            val batch = store.pending(1_000)
            for (c in batch) if (log.none { it.id == c.id }) log += StoredChange(log.size + 1L, c.id, c.hlc, c.keys, c.payload, author, at = "")
            store.sent(batch.map { it.id })
            return batch.size
        }

        suspend fun pull(store: SyncStore, page: Int = 1_000): Int {
            var got = 0
            while (true) {
                val since = store.cursor()
                val part = log.filter { it.seq > since }.take(page)
                if (part.isEmpty()) return got
                store.receive(part, part.last().seq)
                got += part.size
            }
        }

        /** Как Syncer: отдать, забрать; починка после приёма — снова отдать. */
        suspend fun sync(store: SyncStore, author: Long, page: Int = 1_000): Boolean {
            val sent = push(store, author)
            val got = pull(store, page)
            val more = push(store, author)
            if (more > 0) pull(store, page)
            return sent + got + more > 0
        }
    }

    @Test
    fun createFamilyFromOwnData() = runBlocking<Unit> {
        val repo = phone(1)
        assertNull(repo.family(), "без семьи")
        assertTrue(repo.pending(10).isEmpty())
        val before = assertNotNull(repo.load())

        repo.startFamily(family, dima)
        assertEquals(FamilyLink(family, dima), repo.family())
        assertEquals(before, repo.load(), "данные не меняются")
        val snap = repo.pending(10).single()
        assertEquals(before.snapshotKeys().toSet(), snap.keys.toSet())
        assertEquals(dima, assertNotNull(repo.version(RecordKey.ACCOUNT)).author)

        // Правка в семье — автор человек, ждёт отправки.
        val b = assertNotNull(repo.load())
        repo.apply(b.addOneOff(today, Money.rub(350), food(b), "кофе", today))
        val pending = repo.pending(10)
        assertEquals(2, pending.size)
        assertEquals(snap.id, pending.first().id, "старые — первыми")
        assertEquals(dima, repo.journal().first().author)
        assertEquals(1L, repo.journal().first().hlc.node, "метка — по номеру телефона")

        repo.sent(pending.map { it.id })
        assertTrue(repo.pending(10).isEmpty())
        assertEquals(2, repo.journal().size, "отправленное остаётся историей")
    }

    @Test
    fun newPhoneGetsFamilyData() = runBlocking<Unit> {
        val server = Server()
        val a = phone(1)
        a.startFamily(family, dima)
        server.push(a, dima)

        // У Марины в телефоне что-то своё — оно заменяется данными семьи (копию делает Backups).
        val b = phone(2, data = TestFiles.golden().copy(rules = emptyList(), edits = emptyList()))
        b.joinFamily(family, marina, server.log)
        assertEquals(norm(a.load()), norm(b.load()))
        assertEquals(1L, b.cursor())
        assertEquals(FamilyLink(family, marina), b.family())
        assertTrue(b.pending(10).isEmpty(), "нечего отправлять")

        // Телефон без данных (первый запуск) — тоже.
        val c = phone(3, data = null)
        c.joinFamily(family, marina, server.log)
        assertEquals(norm(a.load()), norm(c.load()))

        // Пустая семья: на телефоне ничего не меняется.
        val d = phone(4)
        val mine = d.load()
        assertFailsWith<IllegalStateException> { d.joinFamily(family, marina, emptyList()) }
        assertEquals(mine, d.load())
        assertNull(d.family())
    }

    @Test
    fun editsReachTheOtherPhone() = runBlocking<Unit> {
        val server = Server()
        val a = phone(1)
        a.startFamily(family, dima)
        server.sync(a, dima)
        val b = phone(2, data = null, skew = 3_600_000)
        b.joinFamily(family, marina, server.log)

        time += 60_000
        val bb = assertNotNull(b.load())
        b.apply(bb.addOneOff(today, Money.rub(1_200), food(bb), "Пятёрочка", today))
        server.sync(b, marina)
        server.sync(a, dima)
        val got = assertNotNull(a.load()).oneOffs.single { it.note == "Пятёрочка" }
        assertEquals(Money.rub(1_200), got.amount)
        assertEquals(marina, assertNotNull(a.version(RecordKey.oneOff(got.id))).author, "внесла Марина")
        assertEquals(marina, a.journal().first().author, "чужая правка — в истории")

        // Повтор той же порции — без дублей и без изменений.
        val before = a.load()
        a.receive(server.log, server.log.last().seq)
        assertEquals(before, a.load())
        assertTrue(a.pending(10).isEmpty())
    }

    /** Шаг 11.3: вышли из семьи — данные и история остаются, обмен выключен; «История» — страницами. */
    @Test
    fun leaveFamilyKeepsDataAndHistory() = runBlocking<Unit> {
        val server = Server()
        val a = phone(1)
        a.startFamily(family, dima)
        server.sync(a, dima)
        time += 60_000
        val aa = assertNotNull(a.load())
        a.apply(aa.addOneOff(today, Money.rub(700), food(aa), "не успела уйти", today))
        assertEquals(1, a.pending(10).size)
        val before = a.load()

        a.leaveFamily()
        assertNull(a.family())
        assertEquals(0L, a.cursor())
        assertTrue(a.pending(10).isEmpty(), "неотправленное — просто история")
        assertEquals(before, a.load(), "данные на месте")
        // Чужое больше не принимается, своё не ждёт отправки.
        val b = phone(2, data = null)
        b.joinFamily(family, marina, server.log)
        val bb = assertNotNull(b.load())
        b.apply(bb.addOneOff(today, Money.rub(5_000), food(bb), "после выхода", today))
        server.sync(b, marina)
        a.receive(server.log, server.log.last().seq)
        assertEquals(before, a.load())
        time += 1_000
        a.apply(assertNotNull(a.load()).addOneOff(today, Money.rub(100), food(aa), "уже без семьи", today))
        assertTrue(a.pending(10).isEmpty())
        a.leaveFamily() // второй раз — ничего

        // «История изменений»: новые первыми, следующая страница — старше последней показанной.
        val first = a.history(2)
        assertEquals(listOf("уже без семьи", "не успела уйти"), first.map { it.change.oneOffs.values.single()!!.note })
        val next = a.history(10, before = first.last().hlc)
        assertTrue(next.isNotEmpty() && next.all { it.hlc < first.last().hlc })
        assertEquals(a.journal(100).size, first.size + next.size)
    }

    /** Шаг 11.2: что пришло от других — для виджетов, «Угрозы» и уведомления о крупной трате партнёра. */
    @Test
    fun receivedSpendsOfPartner() = runBlocking<Unit> {
        val server = Server()
        val a = phone(1)
        a.startFamily(family, dima)
        server.sync(a, dima)
        val b = phone(2, data = null, skew = 3_600_000)
        b.joinFamily(family, marina, server.log)
        assertEquals(Received(0, emptyList()), b.takeReceived(), "загрузка данных семьи — не «чужие правки»")

        time += 60_000
        val bb = assertNotNull(b.load())
        b.apply(bb.addOneOff(today, Money.rub(12_000), food(bb), "диван", today))
        b.apply(assertNotNull(b.load()).addOneOff(today, Money.rub(300), food(bb), "кофе", today))
        server.sync(b, marina)
        assertEquals(0, b.takeReceived().changes, "свои правки не считаются")
        server.sync(a, dima)
        val got = a.takeReceived()
        assertEquals(2, got.changes)
        val spend = got.spends.single()
        assertEquals(marina, spend.author)
        assertEquals(Money.rub(12_000), spend.amount)
        assertEquals(today, spend.date)
        assertEquals(Received(0, emptyList()), a.takeReceived(), "забрали — пусто")
    }

    @Test
    fun replaceInFamilyIsAnEdit() = runBlocking<Unit> {
        val server = Server()
        val a = phone(1)
        a.startFamily(family, dima)
        server.sync(a, dima)
        val b = phone(2, data = null)
        b.joinFamily(family, marina, server.log)

        // Дима загружает файл (или восстанавливает копию): в семье это обычная правка — её получит Марина.
        val file = assertNotNull(a.load()).let { b ->
            val gone = b.rules.take(5).map { it.id }.toSet()
            // Файл целый: без регулярных нет и их отметок.
            b.copy(rules = b.rules.drop(5), edits = b.edits.filter { it.ruleId !in gone }, oneOffs = b.oneOffs.drop(3))
        }
        a.replaceAll(file)
        assertEquals(norm(file), norm(a.load()))
        assertTrue(a.pending(10).isNotEmpty(), "замена ждёт отправки")
        server.sync(a, dima)
        server.sync(b, marina)
        assertEquals(norm(file), norm(b.load()))
    }

    @Test
    fun outsideFamilyNothingIsReceived() = runBlocking<Unit> {
        val server = Server()
        val a = phone(1)
        a.startFamily(family, dima)
        server.push(a, dima)
        val loner = phone(2)
        val mine = loner.load()
        loner.receive(server.log, 1)
        assertEquals(mine, loner.load())
        assertEquals(0L, loner.cursor())
    }

    @Test
    fun twoPhonesConvergeOnRealDatabase() = runBlocking<Unit> {
        for (seed in 1..3) {
            val server = Server()
            val random = Random(seed)
            val a = phone(10L + seed)
            a.startFamily(family, dima)
            server.sync(a, dima)
            val b = phone(20L + seed, data = null, skew = -300_000)
            b.joinFamily(family, marina, server.log)
            val phones = listOf(a to dima, b to marina)
            repeat(160) { step ->
                time += random.nextLong(1, 90_000)
                val (p, who) = phones.random(random)
                if (random.nextInt(6) == 0) {
                    server.sync(p, who, page = 1 + random.nextInt(20))
                } else {
                    val change = try {
                        randomEdit(assertNotNull(p.load()), random)
                    } catch (e: IllegalArgumentException) {
                        null
                    } catch (e: IllegalStateException) {
                        null
                    } catch (e: NoSuchElementException) {
                        null
                    }
                    if (change != null) {
                        try {
                            p.apply(change)
                        } catch (e: Exception) {
                            throw AssertionError("seed=$seed, шаг $step: правка не записалась: ${e.message}", e)
                        }
                    }
                }
            }
            var rounds = 0
            while (phones.map { (p, who) -> server.sync(p, who) }.any { it }) {
                time += 1_000
                check(++rounds < 20) { "seed=$seed: обмен не заканчивается" }
            }
            assertEquals(norm(a.load()), norm(b.load()), "seed=$seed: у Димы и Марины одинаково")
            val horizon = today.plus(DatePeriod(days = 120))
            assertEquals(
                Forecast(assertNotNull(a.load()), today).balanceOn(horizon),
                Forecast(assertNotNull(b.load()), today).balanceOn(horizon),
                "seed=$seed: прогноз одинаковый",
            )
            // Новый телефон собирает из журнала то же самое.
            val c = phone(30L + seed, data = null)
            c.joinFamily(family, marina, server.log)
            assertEquals(norm(a.load()), norm(c.load()), "seed=$seed: новый телефон")
        }
    }

    private fun food(b: Budget) = b.categories.first { !it.archived && b.kindOf(it.id) == SectionKind.EXPENSE }.id

    /** Случайная настоящая правка — как человек в приложении; невозможная — исключение или null. */
    private fun randomEdit(b: Budget, random: Random): Change? {
        val f = Forecast(b, today, horizonEnd = today.plus(DatePeriod(days = 60)))
        val ops = f.operations.filter { it.source != OperationSource.ADJUSTMENT }
        fun op(): Operation = ops.random(random)
        fun leaf(kind: SectionKind? = null) = b.categories.filter { c ->
            !c.archived && (kind == null || b.sectionOf(c.id).kind == kind)
        }.random(random).id
        fun day(spread: Int) = today.plus(DatePeriod(days = random.nextInt(-spread, spread + 1)))
        fun amount() = Money(random.nextLong(100, 500_000))
        return when (random.nextInt(13)) {
            0, 1, 2 -> b.addOneOff(day(10), amount(), leaf(SectionKind.EXPENSE), "", today)
            3, 4 -> b.setStatus(op(), listOf(OpStatus.FACT, OpStatus.PLAN, OpStatus.SKIPPED).random(random))
            5 -> b.setAmount(op(), amount())
            6 -> b.move(op(), op().date.plus(DatePeriod(days = random.nextInt(-3, 4))))
            7 -> b.delete(op())
            8 -> b.setCategory(op(), leaf())
            9 -> b.addCategory(b.sections.random(random).id, "Статья ${random.nextInt(100)}")
            10 -> {
                val c = b.categories.random(random)
                val target = b.moveTargets(c.id).randomOrNull(random)
                if (b.usage(c.id) > 0 && target == null) null else b.deleteCategory(c.id, target?.id)
            }
            11 -> if (random.nextBoolean()) {
                b.addPurchase(Purchase(0, "Покупка", amount(), leaf(SectionKind.EXPENSE)))
            } else {
                b.purchases.randomOrNull(random)?.let { if (random.nextBoolean()) b.planPurchase(it.id, day(20)) else b.buyPurchase(it.id, today) }
            }
            else -> when (random.nextInt(3)) {
                0 -> f.adjust(today.plus(DatePeriod(days = -random.nextInt(0, 5))), Money(random.nextLong(-10_000_000, 10_000_000)))
                1 -> b.updateSettings(b.settings.horizonMonths, Money(random.nextLong(0, 1_000_000)), b.account.creditLimit, b.settings.largeOperation)
                else -> b.rules.randomOrNull(random)?.let { b.deleteRule(it, if (random.nextBoolean()) null else day(30)) }
            }
        }
    }

    private fun norm(b: Budget?): Budget = assertNotNull(b).let {
        it.copy(
            sections = it.sections.sortedBy { s -> s.id },
            categories = it.categories.sortedBy { c -> c.id },
            rules = it.rules.sortedBy { r -> r.id },
            edits = it.edits.sortedWith(compareBy({ e -> e.ruleId }, { e -> e.originalDate })),
            oneOffs = it.oneOffs.sortedBy { o -> o.id },
            purchases = it.purchases.sortedBy { p -> p.id },
            adjustments = it.adjustments.sortedBy { a -> a.id },
            earners = it.earners.sortedBy { e -> e.id },
            calendar = it.calendar.sortedBy { d -> d.date },
        )
    }
}
