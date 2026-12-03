package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.withBuiltInCalendar
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Эталонный тест (ТЗ 10, 13): бюджет демо-семьи (`golden/demo.planovo.json`) даёт те же остатки, что
 * независимый расчёт `tools/check_planovo.py --write`, — на каждый день и в итогах каждого месяца, до копейки.
 * Демо-семья выдумана по образцу настоящей таблицы «Финансы по дням»: та же структура (59 регулярных,
 * 70 исключений, сдвиги, «с даты», последние платежи, раз в год, каждые 45 дней, заработок), другие
 * имена и суммы. На настоящей таблице расчёт check_planovo.py совпал с Excel день в день.
 */
class GoldenExcelTest {

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/golden/$name")) { "Нет файла golden/$name" }.readText()

    private val budget = PlanovoFile.decode(resource("demo.planovo.json"))
    private val expected = Json.parseToJsonElement(resource("demo.expected.json")).jsonObject
    private val expectedDays = expected.getValue("days").jsonObject
        .mapKeys { LocalDate.parse(it.key) }
        .mapValues { Money(it.value.jsonPrimitive.long) }
    private val forecast = Forecast(budget, today = budget.account.startDate, horizonEnd = expectedDays.keys.max())

    @Test
    fun everyDayBalanceMatchesExcel() {
        val wrong = expectedDays.filter { (date, excel) -> forecast.balanceOn(date) != excel }
            .map { (date, excel) -> "$date: Excel $excel, Planovo ${forecast.balanceOn(date)}" }
        assertTrue(wrong.isEmpty(), "Не совпало дней: ${wrong.size}\n" + wrong.take(10).joinToString("\n"))
        assertEquals(453, expectedDays.size)
    }

    @Test
    fun monthTotalsMatchExcel() {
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
    fun builtInCalendarDoesNotChangeBalances() {
        // При импорте в приложение подставляется календарь РФ — остатки от этого не меняются.
        val f = Forecast(budget.withBuiltInCalendar(), today = budget.account.startDate, horizonEnd = expectedDays.keys.max())
        val wrong = expectedDays.count { (date, excel) -> f.balanceOn(date) != excel }
        assertEquals(0, wrong, "С календарём РФ не совпало дней: $wrong")
    }

    @Test
    fun importSurvivesSaveAndLoad() {
        val again = PlanovoFile.decode(PlanovoFile.encode(budget))
        assertEquals(budget, again)
    }

    @Test
    fun clarificationsBeyondTheTable() {
        // Уточнения к таблице (при переносе — файл --hints): сроки кредитов и ежегодные траты после декабря 2027.
        val f = Forecast(budget, today = budget.account.startDate, horizonEnd = LocalDate.parse("2028-10-31"))
        fun ops(category: String, month: String) = f.operations.filter { op ->
            val id = op.categoryId
            id != null && budget.category(id).name == category && op.date.yearMonth == YearMonth.parse(month)
        }
        assertEquals(1, ops("Автокредит (Аня)", "2028-02").size)
        assertTrue(ops("Автокредит (Аня)", "2028-03").isEmpty())
        assertEquals(1, ops("Потребкредит (Паша)", "2028-08").size)
        assertTrue(ops("Потребкредит (Паша)", "2028-09").isEmpty())
        assertEquals(1, ops("Кредит наличными 27,9% (Паша)", "2028-10").size)
        // Годовщина и ДР в феврале — каждый год: 2 × 7 700 + воскресенья 4 × 1 500.
        assertEquals(Money.rub(21_400), ops("Развлечения", "2028-02").fold(Money.ZERO) { a, op -> a + op.amount })
        assertEquals(Money.rub(19_400), ops("Авто: ТО и страховка", "2028-04").single().amount)
        assertTrue(budget.earners.single { it.name == "Аня" }.productionCalendar)
    }
}

