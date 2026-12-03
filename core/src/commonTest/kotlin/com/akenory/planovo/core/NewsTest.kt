package com.akenory.planovo.core

import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.PartnerSpend
import com.akenory.planovo.core.sync.partnerNotice
import com.akenory.planovo.core.sync.partnerSpends
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** «Траты партнёра» (шаг 11.2): что из чужих правок показать уведомлением и каким текстом. */
class NewsTest {
    private val today = d("2026-10-12")
    private val base = TestData.budget("2026-10-01", rub(100_000))
    private val dima = 1L
    private val marina = 2L
    private var seq = 0L

    private fun entry(author: Long, change: Change) =
        JournalEntry(++seq, Hlc(1_790_000_000_000 + seq, 0, author), author, emptyList(), change)

    @Test
    fun onlyNewLargeExpensesOfOthers() {
        val big = base.addOneOff(today, rub(12_000), TestData.FOOD, "", today)
        val small = base.addOneOff(today, rub(350), TestData.FOOD, "кофе", today)
        val income = base.addOneOff(today, rub(50_000), TestData.SALARY, "", today)
        val mine = base.addOneOff(today, rub(9_000), TestData.LOAN, "", today)
        val entries = listOf(entry(marina, big), entry(marina, small), entry(marina, income), entry(dima, mine))
        val after = entries.fold(base) { b, e -> b.apply(e.change) }
        val news = partnerSpends(base, after, entries, me = dima)
        assertEquals(1, news.size, "мелкая, доход и своя — не новости")
        val spend = news.single()
        assertEquals(marina, spend.author)
        assertEquals(rub(12_000), spend.amount)
        assertEquals("Еда домой", spend.category)
    }

    @Test
    fun changesOfOldOperationsAreNotNews() {
        val add = base.addOneOff(today, rub(12_000), TestData.FOOD, "", today)
        val before = base.apply(add)
        val op = before.oneOffs.single()
        // Марина поправила сумму уже известной траты — это не новая трата.
        val edit = Change(oneOffs = mapOf(op.id to op.copy(amount = rub(15_000))))
        assertEquals(emptyList(), partnerSpends(before, before.apply(edit), listOf(entry(marina, edit)), me = dima))
    }

    @Test
    fun skippedOrGoneAfterMergeAreNotNews() {
        val add = base.addOneOff(today, rub(12_000), TestData.FOOD, "", today)
        val op = add.oneOffs.values.single()!!
        val skipped = Change(oneOffs = mapOf(op.id to op.copy(status = OpStatus.SKIPPED)))
        assertEquals(emptyList(), partnerSpends(base, base.apply(skipped), listOf(entry(marina, skipped)), me = dima))
        // Внесла и тут же удалила (в той же пачке) — после слияния её нет.
        val removed = Change(oneOffs = mapOf(op.id to null))
        val entries = listOf(entry(marina, add), entry(marina, removed))
        assertEquals(emptyList(), partnerSpends(base, base.apply(add).apply(removed), entries, me = dima))
    }

    @Test
    fun thresholdIsTheLargeOperationSetting() {
        val custom = base.copy(settings = base.settings.copy(largeOperation = rub(20_000)))
        val add = custom.addOneOff(today, rub(12_000), TestData.FOOD, "", today)
        assertEquals(emptyList(), partnerSpends(custom, custom.apply(add), listOf(entry(marina, add)), me = dima))
    }

    @Test
    fun noticeTexts() {
        val names = mapOf(marina to "Марина", 3L to "Аня")
        val name = { id: Long -> names[id] ?: "Участник семьи" }
        val one = PartnerSpend(marina, 1, today, rub(12_000), "Ремонт")
        val n1 = partnerNotice(listOf(one), today, name)!!
        assertEquals("Марина: −12 000 ₽", n1.title.replace(Money.NBSP, " "))
        assertEquals("Ремонт", n1.text)
        assertEquals("Новая трата в семье", n1.publicText)
        assertEquals(today, n1.date)

        val later = partnerNotice(listOf(one.copy(date = d("2026-10-16"))), today, name)!!
        assertEquals("Ремонт · пт 16 окт", later.text)
        val tomorrow = partnerNotice(listOf(one.copy(date = d("2026-10-13"))), today, name)!!
        assertEquals("Ремонт · завтра", tomorrow.text)

        val many = listOf(
            one,
            PartnerSpend(marina, 2, today, rub(20_000), "Отпуск"),
            PartnerSpend(3, 3, today, rub(8_500), "Подарки"),
            PartnerSpend(marina, 4, today, rub(6_000), "Ремонт"),
            PartnerSpend(marina, 5, today, rub(5_000), "Аптека"),
        )
        val n = partnerNotice(many, today, name)!!
        assertEquals("Марина и Аня: 5 крупных трат", n.title)
        assertEquals("−51 500 ₽: Ремонт, Отпуск, Подарки и ещё 1", n.text.replace(Money.NBSP, " "))
        assertEquals("Новые траты в семье", n.publicText)
        assertEquals("Участник семьи: −12 000 ₽", partnerNotice(listOf(one.copy(author = 9)), today, name)!!.title.replace(Money.NBSP, " "))
        assertNull(partnerNotice(emptyList(), today, name))
    }
}
