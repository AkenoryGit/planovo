package com.akenory.planovo.core

import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.TimeIds
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/** Номера записей для двух телефонов (шаг 9.1): уникальны, растут, больше старых. */
class IdsTest {
    private val oct12 = TimeIds.EPOCH_MS + 650L * 24 * 3600 * 1000

    @Test
    fun layoutIsTimeThenRandom() {
        val id = TimeIds(now = { oct12 }, random = Random(7)).next()
        assertTrue(id > 0, "номер положительный")
        assertEquals(oct12 - TimeIds.EPOCH_MS, id shr TimeIds.RANDOM_BITS, "старшие биты — миллисекунды с 2025 года")
    }

    @Test
    fun batchInOneMillisecondGrowsWithoutRepeats() {
        val ids = TimeIds(now = { oct12 }, random = Random(1))
        val batch = List(10_000) { ids.next() }
        assertTrue(batch.zipWithNext().all { (a, b) -> b > a }, "в одну миллисекунду номера всё равно растут")
    }

    @Test
    fun laterTimeGivesBiggerNumber() {
        var now = oct12
        val ids = TimeIds(now = { now }, random = Random(2))
        val first = ids.next()
        now += 1
        assertTrue(ids.next() > first)
    }

    @Test
    fun newNumbersAreAboveOldOnes() {
        // Сбитые часы (1970 год) — номер всё равно больше любого старого номера 1, 2, 3…
        val wrongClock = TimeIds(now = { 0L }, random = Random(3))
        assertTrue(List(1_000) { wrongClock.next() }.all { it >= TimeIds.FIRST })
        assertTrue(TimeIds.FIRST > 4_000_000, "столько записей в одном бюджете не бывает")
    }

    @Test
    fun twoPhonesDoNotCollide() {
        // Два телефона два месяца создают записи; каждый пятый раз — в ту же миллисекунду, что и другой.
        val times = Random(42)
        var clockA = oct12
        var clockB = oct12
        val a = TimeIds(now = { clockA }, random = Random(100))
        val b = TimeIds(now = { clockB }, random = Random(200))
        val all = HashSet<Long>()
        var count = 0
        repeat(20_000) { i ->
            clockA += times.nextLong(1, 600_000)
            clockB = if (i % 5 == 0) clockA else clockB + times.nextLong(1, 600_000)
            repeat(times.nextInt(1, 4)) {
                all += a.next()
                all += b.next()
                count += 2
            }
        }
        assertEquals(count, all.size, "ни одного совпадения")
    }

    @Test
    fun twoPhonesEditOneBudget() {
        // Оба телефона начали с одного бюджета (старые номера 1, 2) и вносят траты без связи.
        val base = Budget(
            Account(LocalDate(2026, 10, 1), Money.rub(10_000)),
            sections = listOf(Section(1, "Повседневные", SectionKind.EXPENSE)),
            categories = listOf(Category(2, 1, "Еда")),
        )
        val today = LocalDate(2026, 10, 12)
        val saved = Ids.source
        try {
            Ids.source = TimeIds(now = { oct12 }, random = Random(1))
            var phoneA = base
            repeat(50) { phoneA = phoneA.apply(phoneA.addOneOff(today, Money.rub(100L + it), 2, "", today)) }
            Ids.source = TimeIds(now = { oct12 }, random = Random(2))
            var phoneB = base
            repeat(50) { phoneB = phoneB.apply(phoneB.addOneOff(today, Money.rub(200L + it), 2, "", today)) }
            val ids = (phoneA.oneOffs + phoneB.oneOffs).map { it.id }
            assertEquals(100, ids.toSet().size, "сто трат — сто разных номеров")
            assertTrue(ids.none { it == 1L || it == 2L }, "не совпадают со старыми номерами")
        } finally {
            Ids.source = saved
        }
    }
}
