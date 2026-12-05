package com.akenory.planovo.core

import com.akenory.planovo.core.calc.PathSteps
import kotlin.test.Test
import kotlin.test.assertEquals

// «Все шаги» (05.12): цель каждого шага, последний — ровно цель ранга.
class StepsListTest {
    @Test
    fun targetsEndExactlyAtTheGoal() {
        val s = PathSteps(done = 0, total = 5, size = rub(45_000), left = rub(158_000), start = Money.ZERO, end = rub(187_000))
        assertEquals(listOf(rub(45_000), rub(90_000), rub(135_000), rub(180_000), rub(187_000)), s.targets)
    }

    @Test
    fun bigCushionStartsFromTheFirstNorm() {
        val s = PathSteps(done = 1, total = 3, size = rub(100_000), left = rub(150_000), start = rub(187_000), end = rub(450_000))
        assertEquals(listOf(rub(287_000), rub(387_000), rub(450_000)), s.targets)
    }
}
