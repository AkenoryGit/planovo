package com.akenory.planovo.data

import android.content.Context
import android.database.SQLException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.Defaults
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.data.db.PlanovoDatabase
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** База и репозиторий: данные проходят через базу без потерь, прогноз из базы совпадает с Excel. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RepositoryTest {
    private lateinit var db: PlanovoDatabase
    private lateinit var repo: BudgetRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PlanovoDatabase::class.java).allowMainThreadQueries().build()
        repo = BudgetRepository(db) { 1_000L }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun emptyAtFirstStart() = runBlocking {
        assertNull(repo.load())
        assertFalse(repo.hasData())
        assertNull(withTimeout(10_000) { repo.budget.first() })
    }

    @Test
    fun excelTableSurvivesDatabase() = runBlocking {
        val budget = TestFiles.golden().withBuiltInCalendar()
        repo.replaceAll(budget)
        assertTrue(repo.hasData())
        assertEquals(budget, repo.load())
    }

    @Test
    fun everyKindOfDataSurvivesDatabase() = runBlocking {
        val budget = PlanovoFile.decode(TestFiles.everything)
        repo.replaceAll(budget)
        val loaded = repo.load()
        assertEquals(budget, loaded)
        // И обратно в файл — то же самое.
        assertEquals(budget, PlanovoFile.decode(PlanovoFile.encode(loaded!!)))
    }

    @Test
    fun forecastFromDatabaseMatchesExcel() = runBlocking {
        repo.replaceAll(TestFiles.golden().withBuiltInCalendar())
        val budget = assertNotNull(repo.load())
        val expected = Json.parseToJsonElement(TestFiles.resource("golden/demo.expected.json")).jsonObject
        val lastDay = expected.getValue("days").jsonObject.keys.maxOf { LocalDate.parse(it) }
        val forecast = Forecast(budget, today = budget.account.startDate, horizonEnd = lastDay)
        val months = expected.getValue("months").jsonArray.map { it.jsonObject }
        assertEquals(15, months.size)
        for (m in months) {
            fun money(key: String) = Money(m.getValue(key).jsonPrimitive.long)
            val month = m.getValue("month").jsonPrimitive.content
            val s = forecast.monthSummary(YearMonth.parse(month))
            assertEquals(money("income"), s.income, "$month: пришло")
            assertEquals(money("expense"), s.expense, "$month: ушло")
            assertEquals(money("endBalance"), s.endBalance, "$month: остаток на конец")
            assertEquals(money("minBalance"), s.minBalance?.balance, "$month: самый низкий остаток")
        }
    }

    @Test
    fun replaceLeavesNothingOld() = runBlocking {
        repo.replaceAll(PlanovoFile.decode(TestFiles.everything))
        val fresh = Defaults.newBudget(LocalDate.parse("2026-10-08"), Money.rub(-168_990), Money.rub(180_000))
        repo.replaceAll(fresh)
        assertEquals(fresh, repo.load())
    }

    @Test
    fun budgetFlowFollowsChanges() = runBlocking {
        withTimeout(10_000) {
            assertNull(repo.budget.first())
            val budget = PlanovoFile.decode(TestFiles.everything)
            val next = async { repo.budget.first { it != null } }
            repo.replaceAll(budget)
            assertEquals(budget, next.await())
        }
    }

    @Test
    fun forecastFlowCountsFromToday() = runBlocking {
        val budget = TestFiles.golden().withBuiltInCalendar()
        repo.replaceAll(budget)
        val today = LocalDate.parse("2026-10-08")
        val forecast = withTimeout(10_000) { repo.forecast(flowOf(today)).first { it != null } }!!
        assertEquals(today, forecast.today)
        assertEquals(Forecast(budget, today).balanceOn(LocalDate.parse("2026-12-31")), forecast.balanceOn(LocalDate.parse("2026-12-31")))
    }

    @Test
    fun categoryWithOperationsCannotBeDeleted() = runBlocking {
        repo.replaceAll(PlanovoFile.decode(TestFiles.everything))
        // Защита от потери операций: база не даст удалить статью, на которую они ссылаются.
        assertFailsWith<SQLException> {
            db.openHelper.writableDatabase.execSQL("DELETE FROM categories WHERE id = 103")
        }
        assertEquals(PlanovoFile.decode(TestFiles.everything), repo.load())
    }
}
