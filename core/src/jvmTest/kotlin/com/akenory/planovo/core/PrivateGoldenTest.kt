package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.io.PlanovoFile
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Закрытая проверка (шаг 14.7): тот же эталонный расчёт, что [GoldenExcelTest], но на настоящей таблице. Её файлов
 * (`*.planovo.json` и `*.expected.json` из `tools/excel_to_planovo.py`) в открытом репозитории нет — их подкладывает
 * workflow «Настоящие данные» закрытого архива: папка — в переменной `PLANOVO_PRIVATE_GOLDEN`. Без неё тест молчит.
 *
 * В журнал и в текст ошибки — только «сошлось / не сошлось», даты и названия строк, без сумм.
 */
class PrivateGoldenTest {
    @Test
    fun realTableMatchesExcel() {
        val dir = System.getenv("PLANOVO_PRIVATE_GOLDEN")?.let(::File) ?: return
        val files = dir.listFiles { f -> f.name.endsWith(".planovo.json") }.orEmpty().sortedBy { it.name }
        assertTrue(files.isNotEmpty(), "В $dir нет файлов *.planovo.json")
        val problems = files.flatMap { check(it) }
        assertTrue(problems.isEmpty(), "Не сошлось:\n" + problems.joinToString("\n"))
    }

    /** Одна таблица: каждый день и итоги каждого месяца. Возвращает, что не сошлось (без сумм). */
    private fun check(file: File): List<String> {
        val name = file.name.removeSuffix(".planovo.json")
        val expectedFile = File(file.parentFile, "$name.expected.json")
        if (!expectedFile.exists()) return listOf("$name: нет $name.expected.json")
        val budget = PlanovoFile.decode(file.readText())
        val expected = Json.parseToJsonElement(expectedFile.readText()).jsonObject
        val days = expected.getValue("days").jsonObject
            .mapKeys { LocalDate.parse(it.key) }
            .mapValues { Money(it.value.jsonPrimitive.long) }
        val forecast = Forecast(budget, today = budget.account.startDate, horizonEnd = days.keys.max())
        val wrongDays = days.filter { (date, excel) -> forecast.balanceOn(date) != excel }.keys.sorted()
        val months = expected.getValue("months").jsonArray.map { it.jsonObject }
        val wrongMonths = months.mapNotNull { m ->
            fun money(key: String) = Money(m.getValue(key).jsonPrimitive.long)
            val month = m.getValue("month").jsonPrimitive.content
            val s = forecast.monthSummary(YearMonth.parse(month))
            val fields = buildList {
                if (money("income") != s.income) add("пришло")
                if (money("expense") != s.expense) add("ушло")
                if (money("endBalance") != s.endBalance) add("остаток на конец")
                if (money("minBalance") != s.minBalance?.balance) add("самый низкий остаток")
            }
            if (fields.isEmpty()) null else "$month (${fields.joinToString()})"
        }
        println(
            "Настоящие данные «$name»: дней сошлось ${days.size - wrongDays.size} из ${days.size}, " +
                "месяцев — ${months.size - wrongMonths.size} из ${months.size}",
        )
        return buildList {
            if (wrongDays.isNotEmpty()) {
                add("$name: дни (${wrongDays.size}) — " + wrongDays.take(20).joinToString() + if (wrongDays.size > 20) "…" else "")
            }
            if (wrongMonths.isNotEmpty()) add("$name: месяцы — " + wrongMonths.joinToString("; "))
        }
    }
}
