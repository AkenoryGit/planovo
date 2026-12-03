package com.akenory.planovo.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.data.db.PlanovoDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Журнал изменений в базе (шаг 9.2): каждая правка — запись с меткой, автором и ключами записей. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class JournalRepositoryTest {
    private lateinit var db: PlanovoDatabase
    private lateinit var repo: BudgetRepository
    private var clock = 1_000L
    private val today = LocalDate(2026, 10, 8)
    private val phone = 77L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PlanovoDatabase::class.java).allowMainThreadQueries().build()
        repo = BudgetRepository(db, device = { phone }) { clock }
        runBlocking { repo.replaceAll(TestFiles.golden().withBuiltInCalendar()) }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun budget(): Budget = assertNotNull(repo.load())

    private fun Budget.food() = categories.single { it.name == "Еда домой" }.id

    @Test
    fun editGoesToJournal() = runBlocking<Unit> {
        assertTrue(repo.journal().isEmpty(), "после загрузки данных история пустая")
        val change = budget().let { it.addOneOff(today, Money.rub(350), it.food(), "кофе", today) }
        repo.apply(change)
        val entry = repo.journal().single()
        val id = change.oneOffs.keys.single()
        assertEquals(listOf(RecordKey.oneOff(id)), entry.keys)
        assertEquals(change, entry.change, "правка читается из журнала такой же")
        assertEquals(phone, entry.author)
        assertEquals(phone, entry.hlc.node)
        val version = assertNotNull(repo.version(RecordKey.oneOff(id)))
        assertEquals(entry.hlc, version.hlc)
        assertEquals(phone, version.createdBy)
        assertFalse(version.deleted)
    }

    @Test
    fun deleteLeavesMarkAndUndoBringsRecordBack() = runBlocking<Unit> {
        val start = budget()
        repo.apply(start.addOneOff(today, Money.rub(350), start.food(), "кофе", today))
        val added = budget().oneOffs.last()
        val key = RecordKey.oneOff(added.id)
        val created = assertNotNull(repo.version(key))
        val op = Forecast(budget(), today).operations.single { it.source == OperationSource.ONE_OFF && it.sourceId == added.id }
        val undo = repo.apply(budget().delete(op))
        val deleted = assertNotNull(repo.version(key))
        assertTrue(deleted.deleted, "удалённая запись остаётся отметкой")
        assertEquals(added, deleted.lastValue?.oneOffs?.get(added.id), "и помнит свой последний вид")
        assertTrue(deleted.hlc > created.hlc)
        repo.apply(undo)
        val back = assertNotNull(repo.version(key))
        assertFalse(back.deleted)
        assertTrue(back.hlc > deleted.hlc, "«Отменить» — обычная правка, тоже в журнале")
        assertEquals(3, repo.journal().size)
    }

    @Test
    fun marksGrowEvenIfClockStandsStill() = runBlocking<Unit> {
        repeat(5) {
            val b = budget()
            repo.apply(b.addOneOff(today, Money.rub(100L + it), b.food(), "", today))
        }
        val marks = repo.journal().map { it.hlc }.reversed()
        assertTrue(marks.zipWithNext().all { (a, b) -> b > a })
        assertTrue(marks.all { it.millis == 1_000L })
    }

    @Test
    fun clockContinuesAfterRestart() = runBlocking<Unit> {
        val b = budget()
        repo.apply(b.addOneOff(today, Money.rub(100), b.food(), "", today))
        val last = repo.journal().single().hlc
        clock = 500L // после перезапуска часы телефона «отстали»
        val again = BudgetRepository(db, device = { phone }) { clock }
        val b2 = budget()
        again.apply(b2.addOneOff(today, Money.rub(200), b2.food(), "", today))
        assertTrue(again.journal().first().hlc > last)
    }

    @Test
    fun onlyChangedSettingsAreRecorded() = runBlocking<Unit> {
        val b = budget()
        repo.apply(b.updateSettings(b.settings.horizonMonths, Money.rub(10_000), b.account.creditLimit, b.settings.largeOperation))
        assertEquals(listOf(RecordKey.MINIMUM), repo.journal().single().keys)
        repo.apply(Change(settings = budget().settings))
        assertEquals(1, repo.journal().size, "правка без изменений в журнал не идёт")
    }

    @Test
    fun ruleOccurrenceMarkHasItsKey() = runBlocking<Unit> {
        val b = budget()
        val busCategory = b.categories.single { it.name == "Автобус" }.id
        val bus = Forecast(b, today).operations.first { it.categoryId == busCategory && it.date == today }
        assertEquals(OperationSource.RULE, bus.source)
        repo.apply(b.setStatus(bus, OpStatus.FACT))
        val key = RecordKey.edit(EditKey(bus.sourceId, bus.nominalDate ?: bus.date))
        assertEquals(listOf(key), repo.journal().single().keys)
        assertNotNull(repo.version(key))
    }

    @Test
    fun deletedRuleRemembersWhen() = runBlocking<Unit> {
        val b = budget()
        val rule = b.rules.first()
        repo.apply(b.deleteRule(rule, from = null))
        val v = assertNotNull(repo.version(RecordKey.rule(rule.id)))
        assertTrue(v.deleted)
        assertEquals(v.hlc, v.clearedAt, "когда удалили — отметки до этого не вернутся")
        assertEquals(rule, v.lastValue?.rules?.get(rule.id))
        val entry = repo.journal().first()
        assertTrue(entry.keys.all { it == RecordKey.rule(rule.id) || it.startsWith("edit:${rule.id}:") }, "с регулярной уходят и её отметки")
    }

    @Test
    fun replaceAllStartsHistoryOver() = runBlocking<Unit> {
        val b = budget()
        repo.apply(b.addOneOff(today, Money.rub(100), b.food(), "", today))
        val before = repo.journal().single().hlc
        repo.replaceAll(TestFiles.golden())
        assertTrue(repo.journal().isEmpty())
        val b2 = budget()
        repo.apply(b2.addOneOff(today, Money.rub(100), b2.food(), "", today))
        assertTrue(repo.journal().single().hlc > before, "часы после замены данных не откатываются")
    }

    @Test
    fun historyIsTrimmed() = runBlocking<Unit> {
        val small = BudgetRepository(db, device = { phone }, historyLimit = 10) { clock }
        repeat(25) {
            val b = budget()
            small.apply(b.addOneOff(today, Money.rub(100L + it), b.food(), "", today))
        }
        val left = small.journal(limit = 100)
        assertTrue(left.size in 10..11, "хранится не больше лимита с небольшим запасом: ${left.size}")
        assertEquals(Money.rub(124), left.first().change.oneOffs.values.single()?.amount, "новые остаются")
    }

    @Test
    fun deviceIdIsStableAndOwnPerPhone() {
        val dir = Files.createTempDirectory("device").toFile()
        val first = DeviceId.load(dir, Random(1))
        assertEquals(first, DeviceId.load(dir, Random(2)), "второй раз — тот же номер")
        val other = DeviceId.load(File(dir, "other"), Random(3))
        assertNotEquals(first, other)
        assertTrue(first > 0 && other > 0)
    }
}
