package com.akenory.planovo.core

import com.akenory.planovo.core.statement.BankNotice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Уведомления банков (этап 19): выдуманные тексты в духе настоящих — без названий банков.
class BankNoticeTest {
    private val day = d("2026-10-08")

    private fun spend(title: String, text: String) = assertNotNull(BankNotice.parse(title, text, day), "$title / $text")

    @Test
    fun purchasesAreExpensesWithMerchant() {
        val a = spend("Покупка", "Карта *1234. Покупка 1 234,50 ₽ ПРОДУКТЫ У ДОМА. Баланс 10 000 ₽")
        assertEquals(Money(-123_450), a.amount)
        assertTrue("ПРОДУКТЫ У ДОМА" in a.text, a.text)
        assertTrue("Баланс" !in a.text && "1234" !in a.text, a.text)

        val b = spend("Оплата", "Оплата 350 р. КОФЕЙНЯ НА УГЛУ, доступно 4 120,00 р.")
        assertEquals(Money(-35_000), b.amount)
        assertTrue("КОФЕЙНЯ НА УГЛУ" in b.text, b.text)

        val c = spend("", "MIR-5678 08.10 14:32 списание 2 400 рублей АПТЕКА ЗДОРОВЬЕ")
        assertEquals(Money(-240_000), c.amount)
        assertTrue("АПТЕКА ЗДОРОВЬЕ" in c.text, c.text)
        assertEquals(day, c.date)
    }

    @Test
    fun incomeIsPositive() {
        val a = spend("Зачисление", "Зачисление 60 000 ₽ от ООО РАБОТА. Баланс 75 300 ₽")
        assertEquals(Money.rub(60_000), a.amount)
        val b = spend("Перевод", "Перевод от Анна К. +1 500 ₽")
        assertEquals(Money.rub(1_500), b.amount)
    }

    @Test
    fun codesDeclinesAndAdsAreNotSpends() {
        assertNull(BankNotice.parse("Код", "Код для оплаты 1 200 ₽: 4821. Никому не сообщайте", day))
        assertNull(BankNotice.parse("Операция отклонена", "Покупка 5 000 ₽ — недостаточно средств", day))
        assertNull(BankNotice.parse("Кредит одобрен", "Вам одобрен кредит до 300 000 ₽ — выгодно!", day))
        assertNull(BankNotice.parse("Новое сообщение", "Добрый день! Как дела?", day))
        assertNull(BankNotice.parse("Баланс", "Баланс 10 000 ₽", day))
    }

    @Test
    fun queueKeepsOnlyParsedSpendAndDropsDuplicates() {
        val a = spend("Покупка", "Покупка 500 ₽ ХЛЕБ")
        val encoded = BankNotice.encode(a)
        assertEquals(a, BankNotice.decode(encoded))
        val st = BankNotice.statement(listOf(a, a, spend("Покупка", "Покупка 200 ₽ МОЛОКО")))
        assertEquals(2, st.lines.size)
        assertEquals(Money.rub(700), st.expense)
        assertEquals(false, st.checked)
        assertEquals(BankNotice.NAME, st.name)
    }
}
