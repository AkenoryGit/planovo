package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.model.Defaults
import com.akenory.planovo.core.model.Demo
import com.akenory.planovo.core.model.StartAnswers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Первый запуск (этап 20): ответы — в регулярные, пример — от сегодняшнего дня.
class FirstRunTest {
    private val today = d("2026-12-03")

    @Test
    fun answersBecomeRules() {
        val b = Defaults.newBudget(today, StartAnswers(rub(30_000), income = rub(90_000), spend = rub(60_000), loanPayment = rub(8_000)))
        assertEquals(3, b.rules.size)
        val salary = b.rules.single { it.categoryId == 101L }
        assertEquals(d("2026-12-10"), salary.start)
        assertEquals(d("2026-12-15"), b.rules.single { it.categoryId == 201L }.start)
        val week = b.rules.single { it.categoryId == 403L }
        // (60 000 − 8 000) × 12 / 52 ≈ 12 000 в неделю, с понедельника.
        assertEquals(rub(12_000), week.amount)
        assertEquals(d("2026-12-07"), week.start)
        assertFalse(Demo.isDemo(b))

        val empty = Defaults.newBudget(today, StartAnswers(rub(0)))
        assertTrue(empty.rules.isEmpty())
    }

    @Test
    fun demoIsAliveFromToday() {
        val b = Demo.budget(today)
        assertTrue(Demo.isDemo(b))
        val f = Forecast(b, today)
        // Месяц вперёд остаток не уходит ниже минус лимита — пример не пугает.
        assertTrue(f.days.filter { it.date > today && it.date <= today.plusDays(60) }.all { it.balance > -rub(50_000) })
        val g = b.goals(today)
        assertEquals(2, g.debts.size)
        // Подушка 60 тыс. при тратах ≈ 110 тыс. — можно отпраздновать первый ранг.
        assertEquals(1, b.path(today, g).levelUp)
    }
}
