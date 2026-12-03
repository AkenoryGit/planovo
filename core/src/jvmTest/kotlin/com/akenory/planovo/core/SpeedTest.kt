package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.bottom
import com.akenory.planovo.core.calc.monthSummary
import com.akenory.planovo.core.calc.months
import com.akenory.planovo.core.calc.purchaseAvailability
import com.akenory.planovo.core.io.PlanovoFile
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** ТЗ 10: пересчёт 3 лет (около 2 500 операций) — быстрее 50 мс. */
class SpeedTest {

    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")).readText(),
    )

    private fun fullRecalc(): Int {
        val f = Forecast(budget, today = budget.account.startDate, horizonEnd = d("2029-10-31"))
        f.bottom()
        f.purchaseAvailability(rub(30_000))
        f.months().forEach { f.monthSummary(it) }
        return f.operations.size
    }

    @Test
    fun threeYearsUnder50ms() {
        repeat(20) { fullRecalc() } // прогрев JVM
        var ops = 0
        val best = (1..10).minOf { measureTime { ops = fullRecalc() } }
        println("Пересчёт 3 лет: $ops операций, ${best.inWholeMilliseconds} мс")
        assertTrue(ops > 2_000, "Ожидалось больше 2 000 операций, а их $ops")
        assertTrue(best.inWholeMilliseconds < 50, "Пересчёт занял $best")
    }
}
