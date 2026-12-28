package com.akenory.planovo.ui.statement

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportCard
import com.akenory.planovo.core.statement.ImportDraft
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import com.akenory.planovo.ui.edit.EditStore
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.UndoEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Внесение разбора (этап 25): вопросы без ответа остаются ждать, «Отменить» возвращает и записи, и ответы, сбой записи
 * ничего не теряет, новое уведомление не сдвигает ответы. Сегодня вт 27.10.2026; бюджет — в памяти.
 */
class StatementImportTest {
    private val today = LocalDate(2026, 10, 27)
    private val food = 401L
    private val gifts = 501L

    /** Записи — в памяти. [fail] — база не пишет; [gate] — ждём, прежде чем записать. */
    private class Store(@Volatile var budget: Budget) : EditStore {
        @Volatile var fail = false
        @Volatile var gate: CompletableDeferred<Unit>? = null
        override suspend fun load(): Budget = budget
        override suspend fun apply(change: Change): Change {
            gate?.await()
            check(!fail) { "нет места" }
            val undo = budget.inverse(change)
            budget = budget.apply(change)
            return undo
        }
    }

    private val store = Store(
        Budget(
            account = Account(LocalDate(2026, 10, 1), Money(5_000_000), Money.ZERO),
            sections = listOf(Section(1, "Повседневные", SectionKind.EXPENSE, 0)),
            categories = listOf(Category(food, 1, "Еда домой"), Category(gifts, 1, "Подарки")),
            rules = emptyList(),
        ),
    )
    private val scope = CoroutineScope(Job() + Dispatchers.Default)
    private val errors = CopyOnWriteArrayList<String>()
    private val editor = Editor(scope, store, { today }) { errors += it }
    @Volatile private var draft: String? = null

    @After
    fun stop() = scope.cancel()

    private fun line(day: Int, rubles: Long, text: String) = StatementLine(LocalDate(2026, 10, day), Money(-rubles * 100), text)
    private fun statement(name: String, vararg lines: StatementLine) = Statement(name, lines.toList(), Money.ZERO, Money.ZERO, checked = true)

    private val card = statement("Карта", line(10, 1_234, "СУПЕРМАРКЕТ"), line(12, 700, "ЦВЕТЫ"), line(14, 310, "ПЕКАРНЯ"))

    private fun import(vararg statements: Statement, answers: Map<Int, ImportAnswer> = emptyMap()): StatementImport {
        draft = ImportDraft.encode(statements.toList(), answers)
        return StatementImport(scope, { store.load() }, { today }, { emptySet() }, {}, editor, saved = draft, save = { draft = it })
    }

    private fun StatementImport.await(what: (ImportUi?) -> Boolean): ImportUi? = runBlocking { withTimeout(10_000) { state.first(what) } }
    private fun StatementImport.ready(): ImportUi = await { it?.review != null && !it.saving && !it.reading }!!
    private fun undoEvent(): UndoEvent = runBlocking { withTimeout(10_000) { editor.undoEvents.first() } }
    /** Сохранённый в телефоне разбор — когда в нём стало [count] ответов: пишется сразу после внесения. */
    private fun savedWith(count: Int) = runBlocking {
        withTimeout(10_000) {
            var saved = ImportDraft.decode(draft!!)!!
            while (saved.second.size != count || ImportAnswer.Skip !in saved.second.values) {
                delay(10)
                saved = ImportDraft.decode(draft!!)!!
            }
            saved
        }
    }
    private fun ImportUi.open(): List<ImportCard> = review!!.unanswered(answers)
    private fun ImportUi.asked(shop: String): List<Int> = open().first { it.items.first().line.text == shop }.ids
    private fun entered() = store.budget.oneOffs.associate { it.date.dayOfMonth to it.categoryId }

    @Test
    fun unansweredQuestionsStay() {
        val import = import(card)
        import.answer(import.ready().asked("СУПЕРМАРКЕТ"), ImportAnswer.Spend(food))
        import.commit()
        assertEquals("Внесена 1 трата", undoEvent().text.substringBefore(" ·"))
        val left = import.await { it?.waiting == 2 }!!
        assertEquals(mapOf(10 to food), entered())
        assertEquals(listOf("ЦВЕТЫ", "ПЕКАРНЯ"), left.open().map { it.items.first().line.text })
        // Приложение выгрузили из памяти: внесённое второй раз не спросит и не внесёт.
        val (statements, answers) = savedWith(1)
        val later = import(*statements.toTypedArray(), answers = answers).ready()
        assertEquals(2, later.waiting)
        // Запись удалили руками — из разбора она не вернётся.
        store.budget = store.budget.copy(oneOffs = emptyList())
        assertEquals(2, import(*statements.toTypedArray(), answers = answers).ready().waiting)
    }

    @Test
    fun closesWhenEverythingIsAnswered() {
        val import = import(card)
        val ui = import.ready()
        ui.open().forEach { import.answer(it.ids, if (it.total == Money(70_000)) ImportAnswer.Forgot else ImportAnswer.Spend(food)) }
        import.commit()
        assertNull(import.await { it == null })
        assertEquals(setOf(10, 12, 14), entered().keys)
        assertNull(draft)
    }

    @Test
    fun undoBringsBackRowsAndAnswers() {
        val import = import(card)
        val ui = import.ready()
        ui.open().forEach { import.answer(it.ids, ImportAnswer.Spend(food)) }
        import.commit()
        val event = undoEvent()
        import.await { it == null }
        editor.undo(event)
        val back = import.await { it?.review != null && it.waiting == 3 }!!
        assertTrue(store.budget.oneOffs.isEmpty())
        assertEquals(setOf<ImportAnswer>(ImportAnswer.Spend(food)), back.answers.values.toSet())
        assertEquals(3, back.answers.size)
        assertEquals("Внести 3 траты", back.review!!.buttonText(back.answers))
    }

    @Test
    fun undoKeepsWhatCameAfter() {
        val import = import(card)
        import.ready().open().forEach { import.answer(it.ids, ImportAnswer.Spend(food)) }
        import.commit()
        val event = undoEvent()
        import.await { it == null }
        import.addNotices(listOf(line(26, 450, "КНИГИ")))
        import.answer(import.ready().asked("КНИГИ"), ImportAnswer.Spend(gifts))
        editor.undo(event)
        val back = import.await { it?.review?.statements?.size == 2 }!!
        val answers = back.review!!.items.associate { it.line.text to back.answers[it.id] }
        assertEquals(ImportAnswer.Spend(gifts), answers["КНИГИ"])
        assertEquals(ImportAnswer.Spend(food), answers["ЦВЕТЫ"])
    }

    @Test
    fun failedSaveKeepsTheReview() {
        val import = import(card)
        import.answer(import.ready().asked("ЦВЕТЫ"), ImportAnswer.Spend(gifts))
        store.fail = true
        import.commit()
        val ui = import.await { it?.saving == false && errors.isNotEmpty() }!!
        assertEquals(listOf("Не удалось сохранить: нет места"), errors.toList())
        assertEquals(listOf<ImportAnswer>(ImportAnswer.Spend(gifts)), ui.answers.values.toList())
        assertEquals(3, ui.waiting)
        assertTrue(store.budget.oneOffs.isEmpty())
        // Со второго раза записалось.
        store.fail = false
        import.commit()
        import.await { it?.waiting == 2 }
        assertEquals(mapOf(12 to gifts), entered())
    }

    @Test
    fun secondTapDoesNotEnterTwice() {
        val import = import(card)
        val ui = import.ready()
        import.answer(ui.asked("ЦВЕТЫ"), ImportAnswer.Spend(gifts))
        store.gate = CompletableDeferred()
        import.commit()
        import.commit()
        assertTrue(import.state.value!!.saving)
        // Пока вносим, ответы не меняются: иначе «Отменить» вернёт не то, что вносили.
        import.answer(ui.asked("ПЕКАРНЯ"), ImportAnswer.Spend(food))
        assertEquals(1, import.state.value!!.answers.size)
        store.gate!!.complete(Unit)
        import.await { it?.waiting == 2 }
        assertEquals(mapOf(12 to gifts), entered())
    }

    @Test
    fun newNoticeDoesNotShiftAnswers() {
        val import = import(card)
        import.addNotices(listOf(line(20, 990, "АПТЕКА")))
        val ui = import.await { it?.review?.statements?.size == 2 }!!
        import.answer(ui.asked("АПТЕКА"), ImportAnswer.Spend(gifts))
        // Уведомление за более ранний день встаёт перед ним.
        import.addNotices(listOf(line(18, 200, "АВТОБУС")))
        val now = import.await { it?.review?.items?.size == 5 }!!
        val answers = now.review!!.items.associate { it.line.text to now.answers[it.id] }
        assertEquals(ImportAnswer.Spend(gifts), answers["АПТЕКА"])
        assertNull(answers["АВТОБУС"])
    }

    @Test
    fun secondPhoneEnteredTheSameStatement() {
        val import = import(card)
        val ui = import.ready()
        ui.open().forEach { import.answer(it.ids, ImportAnswer.Spend(food)) }
        // Пока отвечали, ту же выписку внесли со второго телефона — статьи там выбрали другие.
        val other = StatementImport(scope, { store.load() }, { today }, { emptySet() }, {}, editor, saved = ImportDraft.encode(listOf(card), emptyMap()))
        other.ready().open().forEach { other.answer(it.ids, ImportAnswer.Spend(gifts)) }
        other.commit()
        other.await { it == null }
        import.commit()
        import.await { it == null }
        assertEquals(mapOf(10 to gifts, 12 to gifts, 14 to gifts), entered())
    }
}
