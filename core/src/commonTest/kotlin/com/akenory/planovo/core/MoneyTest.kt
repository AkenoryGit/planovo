package com.akenory.planovo.core

import kotlin.test.Test
import kotlin.test.assertEquals

class MoneyTest {
    private val nb = Money.NBSP
    private val minus = Money.MINUS

    @Test
    fun formatsNegativeWithRealMinusAndThousands() {
        assertEquals("${minus}232${nb}594$nb₽", Money.rub(-232_594).format())
    }

    @Test
    fun formatsZeroAndSmall() {
        assertEquals("0$nb₽", Money.ZERO.format())
        assertEquals("37$nb₽", Money.rub(37).format())
        assertEquals("1${nb}000$nb₽", Money.rub(1000).format())
    }

    @Test
    fun roundsToRubleHalfUp() {
        assertEquals("12${nb}457$nb₽", Money(1_245_678).format())
        assertEquals("1$nb₽", Money(50).format())
        assertEquals("0$nb₽", Money(-49).format())
    }

    @Test
    fun formatsKopecks() {
        assertEquals("12${nb}480,00$nb₽", Money.rub(12_480).format(withKopecks = true))
        assertEquals("${minus}3${nb}208,87$nb₽", Money(-320_887).format(withKopecks = true))
    }

    @Test
    fun plusSignForIncome() {
        assertEquals("+157${nb}000$nb₽", Money.rub(157_000).format(showPlus = true))
    }

    @Test
    fun arithmetic() {
        val salary = Money.rub(157_000)
        val credits = Money(7_125_865)
        assertEquals(Money(8_574_135), salary - credits)
        assertEquals(true, (credits - salary).isNegative)
    }

    @Test
    fun divisionRoundsToKopeck() {
        assertEquals(Money(555_556), Money.rub(150_000).dividedBy(27))
        assertEquals(Money(-555_556), Money.rub(-150_000).dividedBy(27))
        assertEquals(Money(33), Money(100).dividedBy(3))
        assertEquals(Money(67), Money(200).dividedBy(3))
        assertEquals(Money.rub(3_000), Money.rub(1_000) * 3)
    }

    @Test
    fun roundToRuble() {
        assertEquals(Money(1_245_700), Money(1_245_678).roundToRuble())
        assertEquals(Money(-1_245_700), Money(-1_245_678).roundToRuble())
        assertEquals(Money(100), Money(50).roundToRuble())
        assertEquals(Money(0), Money(49).roundToRuble())
    }

    @Test
    fun parsesInput() {
        assertEquals(Money(123_456), Money.parse("1 234,56"))
        assertEquals(Money(123_450), Money.parse("1234.5"))
        assertEquals(Money(-16_898_958), Money.parse("−168${nb}989,58$nb₽"))
        assertEquals(Money(-16_898_958), Money.parse(" -168 989,58 руб. "))
        assertEquals(Money.rub(500), Money.parse("+500"))
        assertEquals(Money.rub(230_000), Money.parse("230000р"))
        assertEquals(Money(50), Money.parse(",5"))
        assertEquals(Money.ZERO, Money.parse("0"))
    }

    @Test
    fun rejectsNotMoney() {
        for (bad in listOf("", "  ", "-", "абв", "1,2,3", "1.234,56", "12,345", "1e5", "12 руб 50")) {
            assertEquals(null, Money.parse(bad), "«$bad» — не сумма")
        }
    }

    @Test
    fun sumOfList() {
        assertEquals(Money(600), listOf(Money(100), Money(200), Money(300)).sum())
    }
}
