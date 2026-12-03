package com.akenory.planovo.core

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addCategory
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.core.sync.EMPTY_BUDGET
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.diffTo
import com.akenory.planovo.core.sync.fromJournal
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.snapshot
import com.akenory.planovo.core.sync.snapshotKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Бюджет демо-семьи целиком как правка (шаг 11.1): «Создать семью из своих данных» отправляет снимок
 * первой записью журнала, новый телефон собирает из журнала тот же бюджет — до копейки в прогнозе.
 */
class SnapshotTest {
    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")).readText(),
    ).withBuiltInCalendar()

    private var time = 1_791_800_000_000L
    private val clock = HlcClock(7) { time }

    private fun entry(change: Change, keys: List<String>) = JournalEntry(Ids.next(), clock.tick(), 1, keys, change)

    @Test
    fun newPhoneBuildsSameBudgetFromSnapshot() {
        val snap = budget.snapshot()
        // Снимок проходит через сервер текстом — как настоящий.
        val text = ChangeCodec.encode(snap)
        println("Снимок бюджета демо-семьи: ${text.length / 1024} КБ, записей ${budget.snapshotKeys().size}")
        // Строка базы Android читается окном 2 МБ, у сервера предел изменения — 4 МБ: снимок должен быть много меньше.
        assertTrue(text.length < 1_000_000, "снимок ${text.length} символов")
        val wire = ChangeCodec.decode(text)
        val result = fromJournal(listOf(entry(wire, budget.snapshotKeys())))
        assertEquals(budget.normal(), result.budget.normal())
        assertTrue(result.repair.isEmpty, "в снимке нечего чинить")
        val today = d("2026-10-08")
        assertEquals(Forecast(budget, today).days, Forecast(result.budget, today).days, "прогноз тот же")
        // У каждой записи нового телефона — метка снимка: дальше чужие правки сравниваются с ней.
        assertEquals(budget.snapshotKeys().toSet(), result.versions.keys)
    }

    @Test
    fun snapshotKeysCoverAccountAndAllSettings() {
        val keys = budget.snapshotKeys()
        for (k in listOf(RecordKey.ACCOUNT, RecordKey.HORIZON, RecordKey.MINIMUM, RecordKey.LARGE_OPERATION)) assertTrue(k in keys, k)
        assertEquals(keys.size, keys.toSet().size, "без повторов")
        assertTrue(RecordKey.rule(budget.rules.first().id) in keys)
        assertTrue(keys.any { it.startsWith("calendar:") }, "календарь тоже общий")
    }

    @Test
    fun journalAfterSnapshotIsApplied() {
        val snap = entry(budget.snapshot(), budget.snapshotKeys())
        time += 60_000
        var b = budget
        val later = mutableListOf<JournalEntry>()
        fun edit(c: Change) {
            later += entry(c, c.records(b).keys.toList())
            b = b.apply(c)
            time += 1_000
        }
        edit(b.addOneOff(d("2026-10-12"), Money.rub(1_234), b.categories.first { b.kindOf(it.id) == SectionKind.EXPENSE && !it.archived }.id, "", d("2026-10-12")))
        edit(b.deleteRule(b.rules.first(), null))
        edit(b.addCategory(b.sections.first().id, "Новая статья"))
        edit(b.updateSettings(b.settings.horizonMonths, Money.rub(5_000), b.account.creditLimit, b.settings.largeOperation))
        // Порядок записей в журнале неважен — слияние даёт тот же итог.
        val result = fromJournal((listOf(snap) + later).shuffled(kotlin.random.Random(3)))
        assertEquals(b.normal(), result.budget.normal())
    }

    @Test
    fun emptyFamilyIsAnError() {
        assertFailsWith<IllegalStateException> { fromJournal(emptyList()) }
        val noAccount = entry(budget.addCategory(budget.sections.first().id, "Ещё"), listOf("category:1"))
        assertFailsWith<IllegalStateException> { fromJournal(listOf(noAccount)) }
    }

    @Test
    fun diffTurnsOneBudgetIntoAnother() {
        assertTrue(budget.diffTo(budget).isEmpty, "сам в себя — пустая правка")
        var other = budget
        other = other.apply(other.deleteRule(other.rules[3], null))
        other = other.apply(other.addOneOff(d("2026-11-02"), Money.rub(500), other.categories.first { !it.archived }.id, "кофе", d("2026-10-12")))
        other = other.apply(other.updateSettings(36, Money.rub(1_000), other.account.creditLimit, other.settings.largeOperation))
        other = other.copy(account = other.account.copy(startBalance = Money.rub(-1)), calendar = other.calendar.drop(5))
        val diff = budget.diffTo(other)
        assertEquals(other.normal(), budget.apply(diff).normal())
        // И обратно, и с пустого — тоже.
        assertEquals(budget.normal(), other.apply(other.diffTo(budget)).normal())
        assertEquals(budget.normal(), EMPTY_BUDGET.apply(EMPTY_BUDGET.diffTo(budget)).normal())
        assertEquals(Hlc.ZERO, Hlc.parse(Hlc.ZERO.encode()))
    }

    private fun Budget.normal() = copy(
        sections = sections.sortedBy { it.id },
        categories = categories.sortedBy { it.id },
        rules = rules.sortedBy { it.id },
        edits = edits.sortedWith(compareBy({ it.ruleId }, { it.originalDate })),
        oneOffs = oneOffs.sortedBy { it.id },
        purchases = purchases.sortedBy { it.id },
        adjustments = adjustments.sortedBy { it.id },
        earners = earners.sortedBy { it.id },
        calendar = calendar.sortedBy { it.date },
    )
}
