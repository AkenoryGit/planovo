package com.akenory.planovo.server

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.onCards
import com.akenory.planovo.core.edit.deleteCategory
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.wire.LiveEvent
import com.akenory.planovo.core.wire.Wire
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Помощник в чате и телефоны семьи — весь путь через сервер: выписка разобрана и записана, планы получили суммы по
 * факту, телефоны увидели то же самое, действие можно отменить. Семья и числа вымышленные ([monthWithoutMarks]).
 */
class AssistantTest {
    private val server = TestServer(clock = ASSISTANT_CLOCK)
    private val family = server.family(people = 2)
    private val phone = MemoryPhone(1, monthWithoutMarks()) { ASSISTANT_CLOCK.millis() }

    @AfterTest
    fun close() = server.close()

    /** Паша с телефоном, на котором ведётся бюджет, и его помощник. */
    private fun test(block: suspend ApplicationTestBuilder.(HttpClient, TestAssistant) -> Unit) = server.withApp { client ->
        phone.startFamily()
        phone.sync(client, family.tokens[0])
        block(client, connect(server, server.email(family.users[0])))
    }

    private suspend fun HttpClient.sync() = phone.sync(this, family.tokens[0])
    private fun op(ref: String): Operation = Forecast(phone.budget, ASSISTANT_TODAY).operations.single { it.ref == ref }
    private fun head(): Long = server.query("SELECT head FROM families WHERE id = ?", family.id) { it.getLong(1) }.single()
    private fun rub(text: String) = Money.parse(text)!!

    /** Сколько ушло из бюджета периода: покупки и сама отметка. */
    private fun spent(ref: String): Money = op(ref).let { it.envelope!!.spent + if (it.status == OpStatus.FACT) it.amount else Money.ZERO }

    /** «На картах» на телефоне. */
    private fun onCards(): Double = Forecast(phone.budget, ASSISTANT_TODAY).onCards()!!.kopecks / 100.0

    private val december = arrayOf(
        Row("2026-12-05", -14_000.0, "Погашение кредита"),
        Row("2026-12-12", -2_310.5, "PYATEROCHKA 1234", "Продукты"),
        Row("2026-12-14", -10_240.15, "ЖКУ Водоканал", "Коммунальные и связь"),
        Row("2026-12-15", -3_490.0, "OZON", "Покупки"),
        Row("2026-12-16", -1_000.0, "Перевод клиенту Анна П."),
        Row("2026-12-26", -2_000.0, "MAGNIT", "401"),
    )

    // --- Выписка ---

    @Test
    fun statementFromTheChatReachesThePhones() = test { client, chat ->
        val before = phone.budget
        val review = chat.ask("review_statement") {
            statement("Карта Паши", "2026-12-01", "2026-12-31", *december)
            put("expense_total", 33_040.65)
        }
        assertEquals("Сходится с итогами выписки", review.list("statements").single().str("check"))
        assertEquals("2026-12-28", review.list("statements").single().str("to"), "дней после сегодня в выписке ещё нет")
        val planned = review.list("planned")
        assertEquals(setOf("r4-2026-12-05", "r5-2026-12-12"), planned.mapTo(HashSet()) { it.str("operation") })
        val bill = planned.op("r5-2026-12-12")
        assertEquals(9_500.0 to 10_240.15, bill.num("planned") to bill.num("actual"))
        val budgets = review.list("budgets")
        assertEquals(listOf("r7-2026-12-12", "r7-2026-12-26"), budgets.map { it.str("operation") })
        assertEquals(Triple("6500", "2310.50", "2026-12-12..2026-12-18"), budgets[0].let { Triple(it.str("planned"), it.str("spent"), it.str("days")) })
        assertEquals("4189.50", budgets[0].str("left_in_plan"), "неделя кончилась, но о переводе 16-го ещё спрашиваем: вдруг это тоже продукты")
        assertEquals("4500" to "2027-01-01", budgets[1].str("left_in_plan") to budgets[1].str("left_until"))
        assertEquals("6. 2026-12-26 MAGNIT 2000", budgets[1].texts("rows").single())
        assertEquals("3490", review.list("unplanned").single().str("total"))
        assertEquals("5", review.list("questions").single().str("row"))
        assertTrue(review.obj("planned_but_not_found").list("operations").any { it.str("operation") == "r3-2026-12-20" })
        client.sync()
        assertEquals(before, phone.budget, "разбор бюджет не меняет")

        val asked = chat.ask("save_statement") { put("review_id", review.str("review_id")) }
        assertEquals("false", asked.str("saved"))
        assertTrue("остались вопросы" in asked.str("why"))
        client.sync()
        assertEquals(before, phone.budget, "без ответа не записано ничего")

        val saved = chat.ask("save_statement") {
            put("review_id", review.str("review_id"))
            items("changes", mapOf("row" to 5, "category" to "Прочее"))
        }
        assertEquals("true", saved.str("saved"))
        assertEquals("Выписка Карта Паши, 01.12–28.12: 6 строк", saved.str("done"))
        client.sync()
        assertEquals(OpStatus.FACT, op("r4-2026-12-05").status)
        assertEquals(rub("10240.15"), op("r5-2026-12-12").amount)
        assertFalse("left_in_plan" in saved.list("budgets").op("r7-2026-12-12"), "на всё ответили — остаток закончившейся недели больше не ждёт")
        assertEquals(rub("2310.50"), spent("r7-2026-12-12"))
        assertEquals(OpStatus.FACT, op("r7-2026-12-12").status)
        assertEquals(OpStatus.PLAN to rub("4500"), op("r7-2026-12-26").let { it.status to it.amount })
        assertEquals(rub("1000") to rub("7000"), spent("r6-2026-12-01") to op("r6-2026-12-01").amount, "«Прочее» — бюджет на месяц, перевод взят из него")
        assertEquals(4, phone.budget.oneOffs.size, "покупки записаны по одной — в приложении видно, где и сколько")
        assertEquals(OpStatus.PLAN, op("r3-2026-12-20").status, "ипотеки в выписке не было — план не отмечен")
        assertEquals(OpStatus.PLAN, op("r1-2026-12-10").status)
        assertEquals(saved.obj("forecast").num("balance_today"), onCards(), "в чате и на телефоне один остаток")
    }

    @Test
    fun savedStatementIsNotSavedTwice() = test { client, chat ->
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[3]) }.str("review_id")
        val first = chat.ask("save_statement") { put("review_id", review) }
        val head = head()
        val again = chat.ask("save_statement") { put("review_id", review) }
        assertTrue("второй раз не записано" in again.str("repeat"))
        assertEquals(first.str("action_id"), again.str("action_id"))
        assertTrue("уже записан" in chat.refusal("save_statement") { put("review_id", review); put("keep_rest", false) })
        assertTrue("уже записан" in chat.refusal("review_statement") { put("review_id", review) })
        assertEquals(head, head())

        // Та же выписка целиком ещё раз, через неделю и под другим названием.
        val second = chat.ask("review_statement") { statement("Карта мужа", "2026-12-01", "2026-12-28", december[3]) }
        assertEquals("1", second.list("already_in_budget").single().str("count"))
        assertTrue(second.list("planned").isEmpty() && second.list("budgets").isEmpty() && second.list("unplanned").isEmpty())
        chat.ask("save_statement") { put("review_id", second.str("review_id")) }
        client.sync()
        assertEquals(1, phone.budget.oneOffs.size)
    }

    @Test
    fun longStatementComesInParts() = test { _, chat ->
        val first = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[0], december[1]); put("expense_total", 19_800.5) }
        assertTrue("не хватает на 3490" in first.list("statements").single().str("check"))
        val id = first.str("review_id")
        val second = chat.ask("review_statement") { put("review_id", id); statement("Карта Паши", "2026-12-01", "2026-12-28", december[3]) }
        assertEquals("3", second.list("statements").single().str("rows"))
        assertEquals("Сходится с итогами выписки", second.list("statements").single().str("check"))
        val third = chat.ask("review_statement") { put("review_id", id); statement("Карта Паши", "2026-12-01", "2026-12-28", december[3]) }
        assertEquals("3", third.list("statements").single().str("rows"), "повтор той же части не удваивает её")
        assertTrue(third.texts("notes").any { "второй раз не добавлена" in it })
        val card = chat.ask("review_statement") { put("review_id", id); statement("Карта Ани", "2026-12-01", "2026-12-28", Row("2026-12-20", -500.0, "KFC", "Кафе")) }
        assertEquals(2, card.list("statements").size)
        assertTrue(card.list("budgets").op("r9-2026-12-18").texts("rows").single().startsWith("4. "), "номера строк — сквозные")
    }

    @Test
    fun budgetChangedAfterTheReview() = test { client, chat ->
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[2]) }.str("review_id")
        phone.edit(phone.budget.setStatus(op("r5-2026-12-12"), OpStatus.SKIPPED))
        client.sync()
        val answer = chat.ask("save_statement") { put("review_id", review) }
        assertEquals("false", answer.str("saved"))
        assertTrue("бюджет изменился" in answer.str("why"))
        assertEquals("10240.15", answer.list("unplanned").single().str("total"), "плана больше нет — теперь это новая трата")
        assertEquals("true", chat.ask("save_statement") { put("review_id", review); put("keep_rest", true) }.str("saved"))
    }

    @Test
    fun unclearLinesCanWait() = test { client, chat ->
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", *december) }.str("review_id")
        val saved = chat.ask("save_statement") { put("review_id", review); put("leave_unclear", true) }
        assertEquals(1, saved.texts("left_unclear").size)
        // Человек вспомнил — та же выписка: остальное уже внесено, осталась одна строка.
        val again = chat.ask("review_statement") {
            statement("Карта Паши", "2026-12-01", "2026-12-28", *december)
            items("changes", mapOf("row" to 5, "category" to "Покупки"))
        }
        assertEquals("5", again.list("already_in_budget").sumOf { it.str("count").toInt() }.toString())
        chat.ask("save_statement") { put("review_id", again.str("review_id")) }
        client.sync()
        assertEquals(rub("1000"), phone.budget.oneOffs.single { "Анна" in it.note }.amount)
    }

    @Test
    fun badRowsAreExplained() = test { _, chat ->
        fun rows(vararg row: Row): kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = { statement("Карта Паши", "2026-12-01", "2026-12-28", *row) }
        assertTrue("rows[2]" in chat.refusal("review_statement", rows(december[0], Row("2026-12-29", -5.0, "завтра"))))
        assertTrue("сумма — ноль" in chat.refusal("review_statement", rows(Row("2026-12-05", 0.0, "пусто"))))
        assertTrue("«date»" in chat.refusal("review_statement", rows(Row("05.12.2026", -5.0, "дата"))))
        assertTrue("Разбора 999 нет" in chat.refusal("review_statement") { put("review_id", "999") })
        assertTrue("Пришлите строки" in chat.refusal("review_statement"))
        val unknown = chat.ask("review_statement", rows(Row("2026-12-05", -5.0, "что-то", "Космос")))
        assertTrue(unknown.texts("notes").single().startsWith("Статьи «Космос» нет"))
        assertEquals(1, unknown.list("questions").size)
        assertTrue("поля «кошелёк» нет" in chat.refusal("review_statement") { put("кошелёк", 1) })
    }

    // --- Отмена ---

    @Test
    fun undoReturnsTheBudgetAsItWas() = test { client, chat ->
        val before = phone.budget
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", *december) }.str("review_id")
        val saved = chat.ask("save_statement") { put("review_id", review); put("leave_unclear", true) }
        client.sync()
        assertNotEquals(before, phone.budget)
        val undone = chat.ask("undo") { put("action_id", saved.str("action_id")) }
        client.sync()
        assertEquals(before.oneOffs, phone.budget.oneOffs)
        assertEquals(Forecast(before, ASSISTANT_TODAY).operations, Forecast(phone.budget, ASSISTANT_TODAY).operations)
        assertEquals(undone.obj("forecast").num("balance_today"), onCards())
        assertTrue("уже отменено" in chat.refusal("undo") { put("action_id", saved.str("action_id")) })
        assertEquals("true", chat.ask("list_actions").list("actions").single().str("undone"))

        // Память о строках тоже отменена: ту же выписку можно записать заново.
        assertEquals("true", chat.ask("save_statement") { put("review_id", review); put("leave_unclear", true); put("keep_rest", true) }.str("saved"))
        client.sync()
        assertEquals(rub("10240.15"), op("r5-2026-12-12").amount)
    }

    @Test
    fun undoDoesNotDestroyALaterEdit() = test { client, chat ->
        val done = chat.ask("update_operations") { items("items", mapOf("operation" to "r3-2026-12-20", "status" to "done"), mapOf("operation" to "r1-2026-12-10", "status" to "done")) }
        client.sync()
        phone.edit(phone.budget.setAmount(op("r3-2026-12-20"), rub("38500")))
        client.sync()
        assertTrue("с тех пор" in chat.refusal("undo") { put("action_id", done.str("action_id")) })
        client.sync()
        assertEquals(rub("38500"), op("r3-2026-12-20").amount)
    }

    @Test
    fun actionsAreUndoneOneAfterAnother() = test { client, chat ->
        val before = Forecast(phone.budget, ASSISTANT_TODAY).operations
        val first = chat.ask("update_operations") { items("items", mapOf("operation" to "r3-2026-12-20", "status" to "done")) }.str("action_id")
        val second = chat.ask("update_operations") { items("items", mapOf("operation" to "r3-2026-12-20", "amount" to 38_100)) }.str("action_id")
        assertTrue("с тех пор" in chat.refusal("undo") { put("action_id", first) }, "сначала — последнее")
        chat.ask("undo") { put("action_id", second) }
        client.sync()
        assertEquals(OpStatus.FACT to rub("38000"), op("r3-2026-12-20").let { it.status to it.amount })
        chat.ask("undo") { put("action_id", first) }
        client.sync()
        assertEquals(before, Forecast(phone.budget, ASSISTANT_TODAY).operations)
        assertTrue("не хватает" in chat.refusal("undo"), "без номера программа, повторив запрос, отменила бы и предыдущее")
    }

    @Test
    fun undoOfTheSecondStatementBringsBackTheFirstDecision() = test { _, chat ->
        val gift = Row("2026-12-16", -1_000.0, "Перевод клиенту Анна П.")
        suspend fun review(vararg changes: Map<String, Any>) = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", gift); items("changes", *changes) }
        suspend fun save(vararg changes: Map<String, Any>) = review(*changes).str("review_id").let { id -> chat.ask("save_statement") { put("review_id", id) } }
        save(mapOf("row" to 1, "skip" to true))
        assertEquals("в прошлый раз решили не учитывать", review().list("already_in_budget").single().str("why"))
        val second = save(mapOf("row" to 1, "category" to "Покупки"))
        assertEquals("уже внесено из выписки", review().list("already_in_budget").single().str("why"))
        chat.ask("undo") { put("action_id", second.str("action_id")) }
        assertEquals("в прошлый раз решили не учитывать", review().list("already_in_budget").single().str("why"))
    }

    @Test
    fun sameRequestAfterAChangeIsNotARepeat() = test { client, chat ->
        suspend fun mark(status: String) = chat.ask("update_operations") { items("items", mapOf("operation" to "r3-2026-12-20", "status" to status)) }
        mark("done")
        assertTrue("repeat" in mark("done"))
        mark("plan")
        assertFalse("repeat" in mark("done"), "передумали дважды — просьба новая")
        client.sync()
        assertEquals(OpStatus.FACT, op("r3-2026-12-20").status)
    }

    // --- Сказанное в чате ---

    @Test
    fun spendingSaidInTheChatIsTakenFromItsBudget() = test { client, chat ->
        val one = chat.ask("add_operations") { items("items", mapOf("amount" to 3_200, "category" to "Продукты")) }.list("items").single()
        assertEquals("budget", one.str("went_to"))
        assertEquals("3200" to "3300", one.obj("budget").let { it.str("spent") to it.str("left_in_plan") })
        val retry = chat.ask("add_operations") { items("items", mapOf("amount" to 3_200, "category" to "Продукты")) }
        assertTrue("repeat" in retry, "программа прислала тот же запрос ещё раз — записан один")
        val twin = chat.ask("add_operations") { items("items", mapOf("amount" to 3_200, "category" to "Продукты", "note" to "Лента")) }
        assertEquals("false", twin.str("saved"))
        assertTrue("та же операция" in twin.str("question"))
        val second = chat.ask("add_operations") { items("items", mapOf("amount" to 3_200, "category" to "Продукты", "note" to "Лента")); put("another", true) }
        assertEquals("6400", second.list("items").single().obj("budget").str("spent"))
        client.sync()
        assertEquals(OpStatus.PLAN to rub("100"), op("r7-2026-12-26").let { it.status to it.amount })
        assertEquals(listOf("", "Лента"), phone.budget.oneOffs.sortedBy { it.id }.map { it.note })

        // Потом пришла выписка с этими же покупками.
        val review = chat.ask("review_statement") {
            statement("Карта Паши", "2026-12-20", "2026-12-28", Row("2026-12-28", -3_200.0, "PYATEROCHKA", "Продукты"), Row("2026-12-28", -3_200.0, "LENTA", "Продукты"))
        }
        assertEquals("2", review.list("already_in_budget").single().str("count"))
    }

    @Test
    fun paymentSaidInTheChatFillsItsPlan() = test { client, chat ->
        val rent = chat.ask("add_operations") { items("items", mapOf("amount" to 9_870, "category" to "Коммунальные и связь", "date" to "2026-12-14")) }.list("items").single()
        assertEquals(listOf("plan", "r5-2026-12-12", "9500", "9870"), listOf("went_to", "operation", "planned", "actual").map(rent::str))
        client.sync()
        assertEquals(OpStatus.FACT to rub("9870"), op("r5-2026-12-12").let { it.status to it.amount })
        assertTrue(phone.budget.oneOffs.isEmpty(), "платёж по плану — не вторая трата")
    }

    @Test
    fun spendingInAMarkedWeekIsAsked() = test { client, chat ->
        phone.edit(phone.budget.setStatus(op("r7-2026-12-19"), OpStatus.FACT))
        client.sync()
        val bread = arrayOf(mapOf("amount" to 900, "category" to "Продукты", "date" to "2026-12-20"))
        val question = chat.ask("add_operations") { items("items", *bread) }.str("question")
        assertTrue("входит или была сверх" in question && "6500" in question, question)
        val extra = chat.ask("add_operations") { items("items", *bread); put("another", true) }.list("items").single()
        assertEquals("new", extra.str("went_to"))
        client.sync()
        assertEquals(rub("6500"), op("r7-2026-12-19").amount, "отметка человека осталась")
        assertEquals(rub("900"), phone.budget.oneOffs.single().amount)
    }

    @Test
    fun newSpendingAndFuturePlan() = test { client, chat ->
        val answer = chat.ask("add_operations") {
            items(
                "items", mapOf("amount" to 1_990.5, "category" to "Покупки", "date" to "2026-12-27", "note" to "Книги"),
                mapOf("amount" to 12_000, "category" to "Покупки", "date" to "2027-01-15", "note" to "Лыжи"),
                mapOf("amount" to 5_000, "category" to "Прочие доходы", "date" to "2026-12-24"),
            )
        }
        assertEquals(listOf("new", "new", "future_plan"), answer.list("items").map { it.str("went_to") })
        client.sync()
        val byNote = phone.budget.oneOffs.associateBy { it.note }
        assertEquals(OpStatus.FACT to rub("1990.50"), byNote.getValue("Книги").let { it.status to it.amount })
        assertEquals(OpStatus.PLAN to LocalDate(2027, 1, 15), byNote.getValue("Лыжи").let { it.status to it.date })
        assertTrue("Учёт начат" in chat.refusal("add_operations") { items("items", mapOf("amount" to 5, "category" to "Покупки", "date" to "2026-11-28")) })
        assertTrue("больше нуля" in chat.refusal("add_operations") { items("items", mapOf("amount" to -5, "category" to "Покупки")) })
        assertTrue("Похожие: Продукты" in chat.refusal("add_operations") { items("items", mapOf("amount" to 5, "category" to "Продукция")) })
    }

    // --- Планы и правки ---

    @Test
    fun plansAreConfirmedByWord() = test { client, chat ->
        val answer = chat.ask("update_operations") {
            items(
                "items", mapOf("operation" to "r3-2026-12-20", "status" to "done", "amount" to 38_250.75, "date" to "2026-12-21"),
                mapOf("operation" to "r9-2026-12-18", "status" to "skipped"), mapOf("operation" to "r1-2027-01-10", "status" to "done"),
            )
        }
        assertEquals("Изменено: 3 операции", answer.str("done"))
        client.sync()
        val mortgage = op("r3-2026-12-20")
        assertEquals(Triple(OpStatus.FACT, rub("38250.75"), LocalDate(2026, 12, 21)), Triple(mortgage.status, mortgage.amount, mortgage.date))
        assertEquals(OpStatus.SKIPPED, op("r9-2026-12-18").status)
        assertEquals(OpStatus.FACT to ASSISTANT_TODAY, op("r1-2027-01-10").let { it.status to it.date }, "зарплата пришла раньше — сегодняшним днём")
        chat.ask("update_operations") { items("items", mapOf("operation" to "r9-2026-12-18", "status" to "plan")) }
        client.sync()
        assertEquals(OpStatus.PLAN, op("r9-2026-12-18").status)
        assertTrue("операции r9-2026-12-19 нет" in chat.refusal("update_operations") { items("items", mapOf("operation" to "r9-2026-12-19", "status" to "done")) })
        assertTrue("не сказано" in chat.refusal("update_operations") { items("items", mapOf("operation" to "r9-2026-12-18")) })
        assertTrue("edit_regular" in chat.refusal("update_operations") { items("items", mapOf("operation" to "r9-2026-12-18", "category" to "Прочее")) })
    }

    /** После перерыва: о неделях еды спрашивают один раз, ответ — одной примерной суммой. */
    @Test
    fun budgetsOfAStretchAreAnsweredWithOneSum() = test { client, chat ->
        chat.ask("add_operations") { items("items", mapOf("amount" to 1_200, "category" to "Продукты", "date" to "2026-12-13")) }
        val now = chat.ask("get_overview")
        val pause = now.obj("break_in_records")
        assertEquals("2026-12-13" to "15", pause.str("since") to pause.str("days"))
        val waiting = now.obj("unconfirmed")
        assertTrue(waiting.list("payments").none { it.str("operation").startsWith("r7-") }, "повседневное — по статьям, а не строкой на каждую неделю")
        val food = waiting.list("budgets").first { it.str("category").endsWith("Продукты") }
        assertEquals("1200", food.str("spent"))
        val weeks = food.texts("operations")
        assertEquals(listOf("r7-2026-11-28", "r7-2026-12-05", "r7-2026-12-12", "r7-2026-12-19").takeLast(weeks.size), weeks)

        chat.ask("update_operations") { items("items", mapOf("operations" to weeks, "status" to "done", "amount" to 20_000)) }
        client.sync()
        assertEquals(rub("20000"), weeks.map(::spent).sumOfMoney { it }, "вместе с тем, что уже внесли")
        assertTrue(weeks.all { !op(it).needsCheck })
        assertTrue("одной статьи" in chat.refusal("update_operations") { items("items", mapOf("operations" to listOf("r8-2026-12-07", "r9-2026-12-04"), "status" to "done", "amount" to 5_000)) })
        assertTrue("только у бюджетов" in chat.refusal("update_operations") { items("items", mapOf("operations" to listOf("r3-2026-12-20", "r5-2026-12-12"), "status" to "done", "amount" to 5_000)) })
        assertTrue("уже есть в этом запросе" in chat.refusal("update_operations") { items("items", mapOf("operations" to listOf("r8-2026-12-07", "r8-2026-12-07"), "status" to "done")) })
        chat.ask("update_operations") { items("items", mapOf("operations" to listOf("r3-2026-12-20", "r4-2026-12-05", "r5-2026-12-12"), "status" to "done")) }
        client.sync()
        assertTrue(listOf("r3-2026-12-20", "r4-2026-12-05", "r5-2026-12-12").all { op(it).status == OpStatus.FACT })
    }

    @Test
    fun budgetIsClosedAndSized() = test { client, chat ->
        val week = "r7-2026-12-26"
        chat.ask("add_operations") { items("items", mapOf("amount" to 1_500, "category" to "Продукты")) }
        val sized = chat.ask("update_operations") { items("items", mapOf("operation" to week, "amount" to 8_000)) }.list("operations").single()
        assertEquals(listOf("plan", "8000", "1500", "6500"), listOf("status", "budget", "spent", "amount").map(sized::str), "без done — сам бюджет недели")
        chat.ask("update_operations") { items("items", mapOf("operation" to week, "status" to "done", "amount" to 4_100)) }
        client.sync()
        assertEquals(rub("4100"), spent(week), "сколько ушло всего — вместе с внесённым")
        chat.ask("update_operations") { items("items", mapOf("operation" to week, "status" to "plan")) }
        chat.ask("update_operations") { items("items", mapOf("operation" to week, "status" to "skipped")) }
        client.sync()
        assertEquals(rub("1500"), spent(week), "остальное не тратили, а покупка никуда не делась")
    }

    @Test
    fun oneWrongItemStopsTheWholeEdit() = test { _, chat ->
        val head = head()
        chat.refusal("update_operations") { items("items", mapOf("operation" to "r3-2026-12-20", "status" to "done"), mapOf("operation" to "o1", "status" to "done")) }
        assertEquals(head, head())
    }

    @Test
    fun deletionNeedsConsent() = test { client, chat ->
        val ref = chat.ask("add_operations") { items("items", mapOf("amount" to 700, "category" to "Покупки", "note" to "Ошибка")) }.list("items").single().str("operation")
        val question = chat.ask("delete_operation") { put("operation", ref) }
        assertEquals("false", question.str("saved"))
        client.sync()
        assertEquals(1, phone.budget.oneOffs.size)
        chat.ask("delete_operation") { put("operation", ref); put("confirm", true) }
        client.sync()
        assertTrue(phone.budget.oneOffs.isEmpty())
        assertTrue("skipped" in chat.refusal("delete_operation") { put("operation", "r3-2026-12-20"); put("confirm", true) })

        assertTrue("Спросите человека" in chat.ask("delete_regular") { put("regular", "r9") }.str("question"))
        val deleted = chat.ask("delete_regular") { put("regular", "r9"); put("confirm", true) }
        client.sync()
        val cafe = Forecast(phone.budget, ASSISTANT_TODAY).operations.filter { it.categoryId == 9004L }
        assertTrue(cafe.isNotEmpty() && cafe.all { it.nominalDate!! < ASSISTANT_TODAY }, "прошлое и начатая неделя остались, будущего нет")
        chat.ask("undo") { put("action_id", deleted.str("action_id")) }
        client.sync()
        assertTrue(Forecast(phone.budget, ASSISTANT_TODAY).operations.any { it.categoryId == 9004L && it.date > ASSISTANT_TODAY })
    }

    @Test
    fun bankBalanceIsChecked() = test { client, chat ->
        val answer = chat.ask("set_bank_balance") { put("balance", 61_300.5); put("note", "Обе карты") }
        assertEquals(61_300.5, answer.num("actual"))
        assertEquals(61_300.5, answer.obj("forecast").num("balance_today"))
        client.sync()
        assertEquals(61_300.5, onCards())
        assertEquals("0", chat.ask("get_overview").obj("last_bank_check").str("days_ago"))
        assertTrue("сегодня или раньше" in chat.refusal("set_bank_balance") { put("balance", 1); put("date", "2026-12-29") })
        assertTrue("cards" in chat.refusal("set_bank_balance") { put("note", "сколько?") })

        // Вечером купили ещё: сумма на картах уменьшилась, а сверка осталась верной.
        chat.ask("add_operations") { items("items", mapOf("amount" to 300, "category" to "Покупки")) }
        client.sync()
        assertEquals(61_000.5, onCards())
        chat.ask("set_bank_balance") { put("balance", 40_000); put("date", "2026-12-20") }
        client.sync()
        assertEquals(rub("40000"), Forecast(phone.budget, ASSISTANT_TODAY).balanceOn(LocalDate(2026, 12, 20)))
    }

    @Test
    fun bankBalanceIsAddedUpFromCards() = test { client, chat ->
        val waiting = chat.ask("get_overview").obj("unconfirmed").str("count").toInt()
        val cards = arrayOf(mapOf("name" to "Карта Паши", "amount" to 31_250.4), mapOf("name" to "Карта Ани", "amount" to 8_000), mapOf("name" to "Кредитка", "amount" to 92_000, "limit" to 100_000))
        assertEquals(31_250.4, chat.ask("set_bank_balance") { items("cards", *cards) }.num("actual"), "у кредитки считается долг: 100 000 − 92 000")
        assertTrue("карты вместе дают" in chat.refusal("set_bank_balance") { items("cards", *cards); put("balance", 131_250.4) })
        val now = chat.ask("get_overview")
        assertEquals(listOf("Карта Паши", "Карта Ани", "Кредитка"), now.obj("last_bank_check").list("cards").map { it.str("name") })
        assertFalse("break_in_records" in now, "остаток известен — начинать можно с сегодня")
        assertEquals("0", now.obj("unconfirmed").str("count"))
        assertEquals(waiting - 1, now.obj("unconfirmed_before_bank_check").str("count").toInt(), "старое не пропало; «Прочее» на месяц ещё идёт — его остаток на последние дни")
        client.sync()
        assertEquals(31_250.4, onCards())
        assertTrue("сегодняшние платежи" in chat.refusal("set_bank_balance") { put("balance", 1); put("passed", texts("r3-2026-12-20")) })
    }

    @Test
    fun paymentThatHasPassedTodayIsMarkedByTheCheck() = test { client, chat ->
        val ref = chat.ask("update_operations") { items("items", mapOf("operation" to "r3-2026-12-20", "date" to "2026-12-28")) }.list("operations").single().str("operation")
        chat.ask("set_bank_balance") { put("balance", 50_000); put("passed", texts(ref)) }
        client.sync()
        assertEquals(OpStatus.FACT, op(ref).status)
        assertEquals(50_000.0, onCards(), "в сумме банка ипотеки уже нет — второй раз не вычитается")
    }

    /** Что купили, уже не вспомнить: деньги всё равно в итоге месяца. */
    @Test
    fun forgottenLineIsWrittenApart() = test { client, chat ->
        val review = chat.ask("review_statement") {
            statement("Карта Паши", "2026-12-01", "2026-12-28", Row("2026-12-16", -1_000.0, "Перевод клиенту Анна П."), Row("2026-12-17", 500.0, "Перевод от Олег И."))
            items("changes", mapOf("row" to 1, "forgot" to true), mapOf("row" to 2, "skip" to true))
        }
        assertEquals("Не помню, на что" to "1000", review.list("unplanned").single().let { it.str("category") to it.str("total") })
        assertTrue("без других решений" in chat.refusal("review_statement") { put("review_id", review.str("review_id")); items("changes", mapOf("row" to 1, "forgot" to true, "category" to "Прочее")) })
        assertTrue("поступление" in chat.refusal("review_statement") { put("review_id", review.str("review_id")); items("changes", mapOf("row" to 2, "forgot" to true)) })
        chat.ask("save_statement") { put("review_id", review.str("review_id")) }
        client.sync()
        val category = phone.budget.categories.single { it.name == "Не помню, на что" }
        assertEquals(category.id to rub("1000"), phone.budget.oneOffs.single().let { it.categoryId to it.amount })
        val report = chat.ask("get_month_report") { put("month", "2026-12") }
        assertTrue(report.list("sections").flatMap { it.list("categories") }.any { it.str("category").endsWith("Не помню, на что") && it.str("fact") == "1000" })
    }

    @Test
    fun regularsAndCategories() = test { client, chat ->
        val category = chat.ask("add_category") { put("name", "Спорт"); put("section", "Обязательные") }.str("category_id")
        assertTrue("уже есть" in chat.refusal("add_category") { put("name", "спорт"); put("section", "Обязательные") })
        val gym = chat.ask("add_regular") { put("category", category); put("amount", 3_500); put("repeat", "monthly"); put("day", 31); put("title", "Зал") }
        assertEquals("2026-12-31, 2027-01-31, 2027-02-28", gym.str("first_dates"))
        val changed = chat.ask("edit_regular") { put("regular", gym.str("regular")); put("amount", 3_900); put("from", "2027-02-01") }
        client.sync()
        val sums = Forecast(phone.budget, ASSISTANT_TODAY).operations.filter { it.title == "Зал" }.take(3).map { it.amount }
        assertEquals(listOf(rub("3500"), rub("3500"), rub("3900")), sums)
        assertNotEquals(gym.str("regular"), changed.str("regular"))
        assertTrue("weekdays" in chat.refusal("add_regular") { put("category", category); put("amount", 1); put("repeat", "weekly") })
        assertTrue("от 1 до 31" in chat.refusal("add_regular") { put("category", category); put("amount", 1); put("repeat", "monthly"); put("day", 32) })
        assertTrue("другого вида" in chat.refusal("edit_regular") { put("regular", "r1"); put("category", "401") })
        assertTrue("регулярной r99 нет" in chat.refusal("edit_regular") { put("regular", "r99"); put("amount", 1) })
        val inPlan = chat.ask("get_plan").list("sections").flatMap { it.list("regular") }.filter { it["title"]?.toString() == "\"Зал\"" }
        assertEquals("3900", inPlan.last().str("amount"))
    }

    // --- Что видит помощник ---

    @Test
    fun readingShowsEverythingAndChangesNothing() = test { client, chat ->
        val head = head()
        val f = Forecast(phone.budget, ASSISTANT_TODAY)
        fun JsonNumber(m: Money) = m.kopecks / 100.0

        val now = chat.ask("get_overview")
        assertEquals("2026-12-28", now.str("today"))
        assertEquals(JsonNumber(f.onCards()!!), now.num("balance"), "«На картах»: сегодняшние планы ещё не ушли")
        val waiting = f.operations.filter { it.needsCheck }
        assertEquals(waiting.size, now.obj("unconfirmed").str("count").toInt(), "прошедшие планы ждут подтверждения")
        assertTrue(waiting.size > 10)
        assertTrue(now.list("next_two_weeks").any { it.str("operation") == "r4-2027-01-05" })
        assertTrue(now.list("statements_entered").isEmpty())

        val days = chat.ask("get_forecast") { put("to", "2027-01-31") }.list("days")
        assertEquals(JsonNumber(f.balanceOn(LocalDate(2027, 1, 20))!!), days.first { it.str("date") == "2027-01-20" }.num("balance"))
        val months = chat.ask("get_forecast") { put("to", "2027-12-31") }.list("months")
        assertEquals(13, months.size)

        val plans = chat.ask("get_operations") { put("from", "2026-12-01"); put("to", "2026-12-28"); put("status", "plan") }
        assertTrue(plans.list("operations").all { it.str("status") == "plan" })
        assertEquals("true", plans.list("operations").op("r3-2026-12-20").str("unconfirmed"))
        assertEquals(1, chat.ask("get_operations") { put("search", "ипотека") }.list("operations").size)
        assertEquals(4, chat.ask("get_operations") { put("category", "Кафе") }.str("count").toInt())

        val sections = chat.ask("get_plan").list("sections")
        assertEquals(9, sections.sumOf { it.list("regular").size })
        val categories = chat.ask("get_categories").list("sections").flatMap { it.list("categories") }
        assertEquals("true", categories.first { it.str("id") == "401" }.str("everyday"))

        val report = chat.ask("get_month_report") { put("month", "2026-12") }
        val loans = report.list("sections").first { it.str("section") == "Кредиты и ипотеки" }
        assertEquals("52000" to "0", loans.str("plan") to loans.str("fact"))
        assertTrue("ГГГГ-ММ" in chat.refusal("get_month_report") { put("month", "декабрь") })

        val goals = chat.ask("get_goals")
        assertEquals(18.9, goals.list("debts").first { "машин" in it.str("name") }.num("rate_percent"))
        assertEquals("60000", goals.obj("cushion").str("amount"))
        assertTrue(chat.ask("check_purchase") { put("amount", 5_000) }.let { "enough_from" in it || "short_by" in it })

        assertEquals(head, head())
        client.sync()
        assertEquals(monthWithoutMarks().edits, phone.budget.edits, "от чтения планы не отмечаются")
    }

    @Test
    fun hintsForTheNextStatement() = test { _, chat ->
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-20", december[3]) }.str("review_id")
        chat.ask("save_statement") { put("review_id", review) }
        val entered = chat.ask("get_overview").list("statements_entered").single()
        assertEquals("Карта Паши", entered.str("account"))
        val actions = chat.ask("list_actions").list("actions")
        assertEquals("ChatGPT" to "Человек 1", actions.single().let { it.str("from") to it.str("who") })
    }

    @Test
    fun todayIsWhereThePersonIs() = server.withApp { client ->
        phone.startFamily()
        phone.sync(client, family.tokens[0])
        // 28 декабря, 14:30 по Гринвичу: в Екатеринбурге ещё 28-е, на Камчатке уже 29-е.
        val kamchatka = connect(server, server.email(family.users[1]), zone = "Asia/Kamchatka")
        assertEquals("2026-12-29", kamchatka.ask("get_overview").str("today"))
        val unknown = connect(server, server.email(family.users[0]), zone = "Mars/Olympus")
        assertEquals("2026-12-28", unknown.ask("get_overview").str("today"))
    }

    // --- Семья ---

    @Test
    fun anotherFamilySeesNothing() = test { client, chat ->
        val action = chat.ask("add_operations") { items("items", mapOf("amount" to 700, "category" to "Покупки", "note" to "Подарок")) }.str("action_id")
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[0]) }.str("review_id")
        val entered = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[0]) }.str("review_id")
        chat.ask("save_statement") { put("review_id", entered) }

        val others = server.family(people = 1)
        val empty = connect(server, server.email(others.users[0]))
        assertTrue("ещё нет данных" in empty.refusal("get_overview"))
        val theirs = MemoryPhone(9, monthWithoutMarks()) { ASSISTANT_CLOCK.millis() }.apply { startFamily() }
        theirs.sync(client, others.tokens[0])
        assertEquals(0, empty.ask("get_operations") { put("search", "подарок") }.list("operations").size)
        assertTrue(empty.ask("list_actions").list("actions").isEmpty())
        assertTrue("нет" in empty.refusal("undo") { put("action_id", action) })
        assertTrue("нет" in empty.refusal("save_statement") { put("review_id", review) })
        assertTrue("нет" in empty.refusal("review_statement") { put("review_id", review) })
        assertTrue(empty.ask("get_overview").list("statements_entered").isEmpty())
        val same = empty.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[0]) }
        assertEquals("r4-2026-12-05", same.list("planned").single().str("operation"), "с чужой выпиской не сверяемся")

        // Жена видит общий бюджет и действия, но недоделанный разбор мужа — его дело.
        val wife = connect(server, server.email(family.users[1]), name = "Claude")
        assertEquals(1, wife.ask("get_operations") { put("search", "подарок") }.list("operations").size)
        assertTrue("нет" in wife.refusal("save_statement") { put("review_id", review) })
        wife.ask("undo") { put("action_id", action) }
    }

    @Test
    fun phoneAndAssistantEditAtTheSameTime() = test { client, chat ->
        // Телефон без связи отметил одно, помощник тем временем — другое и ту же неделю продуктов.
        phone.edit(phone.budget.setStatus(op("r3-2026-12-20"), OpStatus.FACT))
        coroutineScope {
            (1..5).map { n -> async { chat.ask("add_operations") { items("items", mapOf("amount" to 100 * n, "category" to "Продукты", "note" to "покупка $n")) } } }.awaitAll()
        }
        client.sync()
        assertEquals(OpStatus.FACT, op("r3-2026-12-20").status)
        assertEquals(rub("1500"), spent("r7-2026-12-26"), "пять покупок сразу — ни одна не потерялась")
        assertEquals(5 to rub("5000"), phone.budget.oneOffs.size to op("r7-2026-12-26").amount)
        assertEquals(onCards(), chat.ask("get_overview").num("balance"))
    }

    @Test
    fun phonesAreWokenUp() = test { client, chat ->
        for ((token, push) in family.tokens.zip(listOf("fcm-dima", "fcm-marina"))) {
            assertEquals(HttpStatusCode.OK, client.postJson("/devices", token, com.akenory.planovo.core.wire.PushTokenRequest(push)).status)
        }
        chat.ask("get_overview")
        chat.ask("add_operations") { items("items", mapOf("amount" to 700, "category" to "Покупки")) }
        val until = System.currentTimeMillis() + 5_000
        while (server.pusher.to("fcm-dima").isEmpty() || server.pusher.to("fcm-marina").isEmpty()) {
            check(System.currentTimeMillis() < until) { "пуши не пришли: ${server.pusher.sent}" }
            kotlinx.coroutines.delay(20)
        }
        assertEquals(head().toString(), server.pusher.to("fcm-marina").last()["head"])
    }

    @Test
    fun openAppHearsAtOnce() = test { client, chat ->
        client.webSocket("/sync/live", request = { auth(family.tokens[1]) }) {
            suspend fun next() = withTimeout(5_000) { Wire.json.decodeFromString(LiveEvent.serializer(), (incoming.receive() as Frame.Text).readText()).head }
            assertEquals(head(), next())
            chat.ask("get_overview")
            assertNull(withTimeoutOrNull(300) { incoming.receive() }, "от чтения телефоны не беспокоим")
            val action = chat.ask("update_operations") { items("items", mapOf("operation" to "r3-2026-12-20", "status" to "done")) }.str("action_id")
            assertEquals(head(), next())
            chat.ask("undo") { put("action_id", action) }
            assertEquals(head(), next())
        }
    }

    @Test
    fun phoneDeletedTheCategoryMeanwhile() = test { client, chat ->
        val sport = chat.ask("add_category") { put("name", "Спорт"); put("section", "Обязательные") }.str("category_id")
        client.sync()
        val ref = chat.ask("add_operations") { items("items", mapOf("amount" to 700, "category" to sport, "note" to "Абонемент")) }.list("items").single().str("operation")
        // О трате телефон ещё не знает: удалил пустую статью, отправил — и связь пропала раньше, чем он забрал новое.
        phone.edit(phone.budget.deleteCategory(sport.toLong(), null))
        client.pushed(family.tokens[0], *phone.pending(10).toTypedArray())
        assertEquals("Спорт", chat.ask("get_operations") { put("search", "Абонемент") }.list("operations").single().str("category"))

        val edited = chat.ask("update_operations") { items("items", mapOf("operation" to ref, "amount" to 900)) }.str("action_id")
        client.sync()
        assertEquals(rub("900"), op(ref).amount)
        assertTrue(phone.budget.category(sport.toLong()).archived, "статья с тратой вернулась — в архив")
        assertEquals(0, phone.repairs, "починка уже в журнале, телефону чинить нечего")
        chat.ask("undo") { put("action_id", edited) }
        client.sync()
        assertEquals(rub("700"), op(ref).amount)
        assertEquals(0, phone.repairs, "отменилась правка, а не починка")
    }

    @Test
    fun oldTracesAreCleaned() = test { _, chat ->
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[3]) }.str("review_id")
        val action = chat.ask("save_statement") { put("review_id", review) }.str("action_id")
        fun purge() = server.db.tx { server.services.assistant.purge(it) }
        purge()
        assertEquals(1, chat.ask("list_actions").list("actions").size, "свежее остаётся")
        server.sql("UPDATE assistant_actions SET created_at = now() - interval '91 days'")
        server.sql("UPDATE assistant_reviews SET updated_at = now() - interval '8 days'")
        purge()
        assertTrue("Действия $action нет" in chat.refusal("undo") { put("action_id", action) })
        assertTrue("Разбора $review нет" in chat.refusal("save_statement") { put("review_id", review) })
        val again = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[3]) }
        assertEquals("1", again.list("already_in_budget").single().str("count"), "строки выписок живут дольше действий")
        server.sql("UPDATE assistant_rows SET day = current_date - 401")
        purge()
        assertEquals(0, server.query("SELECT 1 FROM assistant_rows") { 1 }.size)
    }

    @Test
    fun deletedFamilyLeavesNothing() = test { client, chat ->
        val review = chat.ask("review_statement") { statement("Карта Паши", "2026-12-01", "2026-12-28", december[3]) }.str("review_id")
        chat.ask("save_statement") { put("review_id", review) }
        for (token in family.tokens) assertEquals(HttpStatusCode.OK, client.deleteAuthed("/account", token).status)
        server.sql("UPDATE users SET deleted_at = now() - interval '31 days'")
        server.sql("UPDATE families SET empty_since = now() - interval '31 days'")
        assertEquals(2 to 1, server.db.tx { server.services.accounts.purge(it) })
        for (table in listOf("assistant_connections", "assistant_actions", "assistant_reviews", "assistant_rows")) {
            assertEquals(0, server.query("SELECT 1 FROM $table") { 1 }.size, table)
        }
    }

    @Test
    fun commandsRefuseNonsense() = test { _, chat ->
        assertTrue("Нет такой команды" in chat.refusal("drop_table"))
        assertTrue("Есть:" in chat.refusal("get_operations") { put("form", "2026-12-01") })
        assertTrue("одно из" in chat.refusal("get_operations") { put("status", "paid") })
        assertTrue("items[1]: поля «sum» нет" in chat.refusal("add_operations") { items("items", mapOf("sum" to 5)) })
        assertFalse("Exception" in chat.refusal("undo") { put("action_id", "первое") })
    }
}
