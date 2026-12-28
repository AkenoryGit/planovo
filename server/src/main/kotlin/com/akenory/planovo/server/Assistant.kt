package com.akenory.planovo.server

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.inverse
import com.akenory.planovo.core.io.ChangeCodec
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.sync.EMPTY_BUDGET
import com.akenory.planovo.core.sync.Hlc
import com.akenory.planovo.core.sync.HlcClock
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.core.sync.RecordKey
import com.akenory.planovo.core.sync.Version
import com.akenory.planovo.core.sync.merge
import com.akenory.planovo.core.sync.only
import com.akenory.planovo.core.sync.records
import com.akenory.planovo.core.sync.repair
import com.akenory.planovo.core.sync.toEntry
import com.akenory.planovo.core.sync.toOutgoing
import com.akenory.planovo.core.wire.PushRequest
import com.akenory.planovo.core.wire.StoredChange
import com.akenory.planovo.core.wire.Wire
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.sql.Connection
import java.time.OffsetDateTime

/**
 * Бюджет семьи на момент запроса: [budget] и [forecast] — на [today] по календарю человека. Живёт внутри одной
 * транзакции [c].
 */
class AssistantView(val caller: AssistantCaller, val family: Long, val budget: Budget, val today: LocalDate, internal val c: Connection) {
    val forecast: Forecast by lazy { Forecast(budget, today) }
}

/** Чем кончилась команда, которая меняет бюджет. */
sealed interface Outcome {
    /** Ничего не записано: [json] объясняет почему. */
    class Answer(val json: JsonObject) : Outcome

    /** Правка [change]; [title] — для списка действий, [json] — что добавить к ответу; [statement] и [review] — у выписки. */
    class Edit(
        val title: String,
        val change: Change,
        val json: JsonObject = JsonObject(emptyMap()),
        val statement: StatementChange? = null,
        val review: Long? = null,
    ) : Outcome
}

/** Разбор выписки, который ждёт решения человека; [shown] — отпечаток показанного, [saved] — уже записан. */
class SavedReview(val id: Long, val draft: StatementDraft, val shown: String, val saved: Boolean)

/** Что помощник записал. */
class AssistantAction(val id: Long, val title: String, val who: String, val from: String, val at: OffsetDateTime, val undone: Boolean)

/**
 * Помощник — ChatGPT или Claude, подключённые к бюджету семьи. Сервер хранит журнал правок, а не сам бюджет, поэтому
 * здесь он собирается тем же ядром, что и на телефоне. Правка помощника — обычная запись журнала от имени человека:
 * телефоны получают её сразу и сливают со своими по тем же правилам.
 */
class Assistant(private val s: Services) {
    val auth = AssistantAuth(s)

    /** Недавно собранные бюджеты: к ним добавляются только новые правки. */
    private val cache = object : LinkedHashMap<Long, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Known>) = size > CACHED
    }

    /**
     * Собранный бюджет: [head] — номер последней учтённой правки, [latest] — самая поздняя метка, [repair] — починка,
     * которой в журнале ещё нет (телефоны сделают такую же сами).
     */
    private class Known(val head: Long, val budget: Budget, val versions: Map<String, Version>, val latest: Hlc, val repair: Change) {
        /** Бюджет, каким его видно в приложении. */
        val whole: Budget by lazy { if (repair.isEmpty) budget else budget.apply(repair) }

        fun receive(changes: List<StoredChange>): Known {
            val entries = changes.map { it.toEntry() }
            val result = budget.merge(entries, versions)
            return Known(changes.last().seq, result.budget, versions + result.versions, maxOf(latest, entries.maxOf { it.hlc }), result.repair)
        }

        /** Своя правка с меткой [hlc] — так же, как её записывает телефон. */
        fun edit(change: Change, hlc: Hlc, author: Long): Pair<Known, JournalEntry> {
            val records = change.records(budget)
            val inverse = budget.inverse(change)
            val labels = HashMap(versions)
            for ((key, deleted) in records) {
                val last = if (deleted) inverse.only(setOf(key)).takeUnless { it.isEmpty } else null
                val cleared = if (deleted && RecordKey.isRule(key)) hlc else versions[key]?.clearedAt
                labels[key] = Version(hlc, deleted, last, cleared)
            }
            return Known(head, budget.apply(change), labels, hlc, Change()) to JournalEntry(Ids.next(), hlc, author, records.keys.toList(), change)
        }

        /** Сколько записей меняли после того, как действие оставило на них метки [labels]. */
        fun touched(labels: Map<String, String>): Int = labels.count { (key, label) -> versions[key]?.hlc?.encode() != label }

        fun at(head: Long) = Known(head, budget, versions, latest, repair)
    }

    /** Итог записи: ответ помощнику и, если журнал вырос, новый бюджет семьи — его узнают телефоны. */
    private class Written(val answer: JsonObject, val family: Long = 0, val state: Known? = null)

    // --- Чтение ---

    suspend fun <T> read(caller: AssistantCaller, block: (AssistantView) -> T): T =
        s.db.io(Connection.TRANSACTION_REPEATABLE_READ, readOnly = true) { c ->
            val family = familyOf(c, caller)
            block(view(c, caller, family, load(c, family)))
        }

    /** Разбор выписки: бюджет не меняется, но присланное сохраняется. Части одного разбора могут прийти сразу — по очереди. */
    suspend fun <T> draft(caller: AssistantCaller, block: (AssistantView) -> T): T =
        s.db.io { c ->
            val family = lock(c, caller)
            block(view(c, caller, family, load(c, family)))
        }

    private fun view(c: Connection, caller: AssistantCaller, family: Long, state: Known) =
        AssistantView(caller, family, state.whole, s.clock.instant().atZone(caller.zone).toLocalDate().toKotlinLocalDate(), c)

    /** Семью смотрим каждый раз: вышел из неё — бюджет больше не виден. */
    private fun familyOf(c: Connection, caller: AssistantCaller): Long = s.families.familyOf(c, caller.user)
        ?: refuse("Человек сейчас не в семье, поэтому бюджета на сервере нет. Создать семью или войти в неё: приложение Planovo → «Ещё» → «Семья».")

    /** Запереть журнал семьи до конца транзакции: правки телефонов и помощника встают в очередь. */
    private fun lock(c: Connection, caller: AssistantCaller): Long = familyOf(c, caller).also { family ->
        c.queryOne("SELECT head FROM families WHERE id = ? FOR UPDATE", family) { it.getLong(1) }
    }

    private fun load(c: Connection, family: Long): Known {
        val head = s.sync.head(c, family)
        var state = synchronized(cache) { cache[family] }?.takeIf { it.head <= head } ?: EMPTY
        while (state.head < head) {
            val page = s.sync.pull(c, family, state.head, SyncStore.MAX_PULL)
            if (page.changes.isEmpty()) break
            state = state.receive(page.changes)
        }
        if (RecordKey.ACCOUNT !in state.versions) refuse("В семье ещё нет данных: откройте Planovo на телефоне, где ведёте бюджет, и дождитесь обмена.")
        keep(family, state)
        return state
    }

    private fun keep(family: Long, state: Known) = synchronized(cache) {
        val old = cache[family]
        if (old == null || old.head < state.head) cache[family] = state
    }

    // --- Запись ---

    /** Выполнить команду [name] с полями [arguments]. Правка целиком: либо всё, либо ничего. */
    suspend fun write(caller: AssistantCaller, name: String, arguments: JsonObject, block: (AssistantView) -> Outcome): JsonObject {
        val hash = Tokens.hash("$name $arguments")
        val written = s.db.io { c ->
            val family = lock(c, caller)
            val state = load(c, family)
            repeated(c, family, caller, state, hash)?.let { return@io Written(it) }
            when (val outcome = block(view(c, caller, family, state))) {
                is Outcome.Answer -> Written(outcome.json)
                is Outcome.Edit -> save(c, caller, family, state, outcome, hash)
            }
        }
        publish(written)
        return written.answer
    }

    /**
     * Ответ мог потеряться, и программа прислала то же самое ещё раз: вторую такую же трату не пишем. А если записи с
     * тех пор меняли («отметь» — «верни» — «отметь»), это новая просьба.
     */
    private fun repeated(c: Connection, family: Long, caller: AssistantCaller, state: Known, hash: ByteArray): JsonObject? = c.queryOne(
        """
        SELECT id, answer, labels FROM assistant_actions WHERE family_id = ? AND user_id = ? AND request_hash = ? AND undone_at IS NULL
        AND created_at > now() - interval '2 minutes' ORDER BY id DESC LIMIT 1
        """.trimIndent(),
        family, caller.user, hash,
    ) { rs ->
        if (state.touched(labels(rs.getString(3))) > 0) null else buildJsonObject {
            put("repeat", "Точно такой же запрос уже выполнен минуту назад, второй раз не записано. Если это вторая такая же операция, пришлите её с другой заметкой.")
            put("action_id", rs.getLong(1).toString())
            (Wire.json.parseToJsonElement(rs.getString(2)) as JsonObject).forEach { (k, v) -> put(k, v) }
        }
    }

    private fun save(c: Connection, caller: AssistantCaller, family: Long, before: Known, edit: Outcome.Edit, hash: ByteArray): Written {
        if (edit.change.isEmpty && edit.statement == null) return Written(buildJsonObject { put("result", "Менять нечего: так уже и записано.") })
        val clock = HlcClock(NODE, now = s.clock::millis)
        var base = before
        var state = before
        var change = edit.change
        val entries = ArrayList<JournalEntry>()
        if (!change.isEmpty) {
            if (!before.repair.isEmpty) {
                val (repaired, entry) = before.edit(before.repair, clock.receive(before.latest), caller.user)
                base = repaired
                entries += entry
            }
            val hlc = clock.receive(base.latest)
            // Починка, которой потребовала сама правка, — той же записью: тогда и отменяется она вместе с ней.
            val fix = base.edit(change, hlc, caller.user).first.run { budget.repair(versions) }
            if (!fix.isEmpty) change += fix
            val (edited, entry) = base.edit(change, hlc, caller.user)
            entries += entry
            state = edited.at(push(c, caller, family, entries))
        }
        val keys = if (change.isEmpty) emptyList() else entries.last().keys
        val answer = buildJsonObject {
            put("done", edit.title)
            edit.json.forEach { (k, v) -> put(k, v) }
            if (!change.isEmpty) effect(view(c, caller, family, before).forecast, view(c, caller, family, state).forecast)
        }
        val action = c.queryOne(
            """
            INSERT INTO assistant_actions (family_id, user_id, connection_name, title, request_hash, answer, undo, labels, was)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
            """.trimIndent(),
            family, caller.user, caller.name, edit.title, hash, answer.toString(), ChangeCodec.encode(base.budget.inverse(change)),
            labels(keys.associateWith { state.versions.getValue(it).hlc.encode() }),
            labels(keys.mapNotNull { key -> base.versions[key]?.let { key to it.hlc.encode() } }.toMap()),
        ) { it.getLong(1) }!!
        edit.statement?.let { remember(c, family, action, it) }
        edit.review?.let { c.update("UPDATE assistant_reviews SET action_id = ? WHERE id = ?", action, it) }
        val full = buildJsonObject {
            put("action_id", action.toString())
            answer.forEach { (k, v) -> put(k, v) }
        }
        return Written(full, family, state.takeUnless { change.isEmpty })
    }

    private fun push(c: Connection, caller: AssistantCaller, family: Long, entries: List<JournalEntry>): Long {
        val changes = SyncStore.validate(PushRequest(entries.map { it.toOutgoing() }))
        return s.sync.push(c, family, caller.user, null, changes).head
    }

    /** Журнал вырос: открытые приложения узнают сразу, остальные телефоны — тихим пушем. */
    private fun publish(written: Written) {
        val state = written.state ?: return
        keep(written.family, state)
        s.live.published(written.family, state.head)
        s.pushes.changed(written.family, NO_DEVICE)
    }

    // --- Отмена ---

    /**
     * Отменить действие [id]: записи становятся такими, какими были до него. Только пока их больше никто не менял —
     * иначе вместе с ним пропала бы и та правка.
     */
    suspend fun undo(caller: AssistantCaller, id: Long): JsonObject {
        class Row(val id: Long, val title: String, val undo: Change, val labels: Map<String, String>, val was: Map<String, String>, val undone: Boolean)
        val written = s.db.io { c ->
            val family = lock(c, caller)
            val state = load(c, family)
            val action = c.queryOne(
                "SELECT id, title, undo, labels, was, undone_at IS NOT NULL FROM assistant_actions WHERE family_id = ? AND id = ?", family, id,
            ) { Row(it.getLong(1), it.getString(2), ChangeCodec.decode(it.getString(3)), labels(it.getString(4)), labels(it.getString(5)), it.getBoolean(6)) }
                ?: refuse("Действия $id нет. Список: list_actions")
            if (action.undone) refuse("Действие $id уже отменено.")
            val changed = state.touched(action.labels)
            if (changed > 0) {
                refuse("«${action.title}»: с тех пор часть записей меняли ($changed из ${action.labels.size}). Целиком не отменить, чтобы не потерять новую правку: исправьте нужное по отдельности.")
            }
            var after = state
            if (!action.undo.isEmpty) {
                val hlc = HlcClock(NODE, now = s.clock::millis).receive(state.latest)
                val (edited, entry) = state.edit(action.undo, hlc, caller.user)
                after = edited.at(push(c, caller, family, listOf(entry)))
                restored(c, family, action.id, action.was, hlc.encode())
            }
            c.update("UPDATE assistant_actions SET undone_at = now() WHERE id = ?", action.id)
            c.update("DELETE FROM assistant_rows WHERE action_id = ?", action.id)
            c.update("UPDATE assistant_rows SET replaced_by = NULL WHERE replaced_by = ?", action.id)
            val answer = buildJsonObject {
                put("undone", action.title)
                put("action_id", action.id.toString())
                if (after !== state) effect(view(c, caller, family, state).forecast, view(c, caller, family, after).forecast)
            }
            Written(answer, family, after.takeUnless { it === state })
        }
        publish(written)
        return written.answer
    }

    /** Записи снова такие, какими их оставили прежние действия ([was]), только с новой меткой [now]: отменить можно и те. */
    private fun restored(c: Connection, family: Long, undone: Long, was: Map<String, String>, now: String) {
        if (was.isEmpty()) return
        val earlier = c.query("SELECT id, labels FROM assistant_actions WHERE family_id = ? AND id < ? AND undone_at IS NULL", family, undone) {
            it.getLong(1) to labels(it.getString(2))
        }
        for ((id, labels) in earlier) {
            val fresh = labels.mapValues { (key, label) -> if (was[key] == label) now else label }
            if (fresh != labels) c.update("UPDATE assistant_actions SET labels = ? WHERE id = ?", labels(fresh), id)
        }
    }

    private fun labels(map: Map<String, String>): String = Wire.json.encodeToString(LABELS, map)

    private fun labels(text: String): Map<String, String> = Wire.json.decodeFromString(LABELS, text)

    /** Последние действия помощника в семье, новые сверху. */
    fun actions(v: AssistantView, limit: Int): List<AssistantAction> = v.c.query(
        """
        SELECT a.id, a.title, coalesce(u.name, ''), a.connection_name, a.created_at, a.undone_at IS NOT NULL
        FROM assistant_actions a LEFT JOIN users u ON u.id = a.user_id WHERE a.family_id = ? ORDER BY a.id DESC LIMIT ?
        """.trimIndent(),
        v.family, limit,
    ) { AssistantAction(it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getObject(5, OffsetDateTime::class.java), it.getBoolean(6)) }

    // --- Выписки ---

    /** Строки прежних выписок семьи: с ними сверяется новая. */
    fun rows(v: AssistantView): List<RememberedRow> = v.c.query(
        "SELECT account, day, kopecks, text, category_id, target, id, action_id FROM assistant_rows WHERE family_id = ? AND replaced_by IS NULL ORDER BY id", v.family,
    ) {
        RememberedRow(
            it.getString(1), it.getObject(2, java.time.LocalDate::class.java).toKotlinLocalDate(), it.getLong(3), it.getString(4),
            it.longOrNull("category_id"), it.getString(6), it.getLong(7), it.longOrNull("action_id"),
        )
    }

    private fun remember(c: Connection, family: Long, action: Long, change: StatementChange) {
        if (change.forget.isNotEmpty()) {
            c.update("UPDATE assistant_rows SET replaced_by = ? WHERE family_id = ? AND id = ANY(?)", action, family, c.createArrayOf("bigint", change.forget.toTypedArray()))
        }
        c.prepareStatement("INSERT INTO assistant_rows (family_id, action_id, account, day, kopecks, text, category_id, target) VALUES (?, ?, ?, ?, ?, ?, ?, ?)").use { ps ->
            for (row in change.remember) {
                listOf(family, action, row.account, row.day.toJavaLocalDate(), row.kopecks, row.text, row.category, row.target).forEachIndexed { i, value -> ps.setObject(i + 1, value) }
                ps.addBatch()
            }
            ps.executeBatch()
        }
    }

    /** Разбор [id] этого человека; у другого члена семьи он свой. */
    fun review(v: AssistantView, id: Long): SavedReview? = v.c.queryOne(
        """
        SELECT r.id, r.draft, r.shown, a.id IS NOT NULL AND a.undone_at IS NULL FROM assistant_reviews r
        LEFT JOIN assistant_actions a ON a.id = r.action_id WHERE r.id = ? AND r.family_id = ? AND r.user_id = ?
        """.trimIndent(),
        id, v.family, v.caller.user,
    ) { SavedReview(it.getLong(1), Wire.json.decodeFromString(StatementDraft.serializer(), it.getString(2)), it.getString(3), it.getBoolean(4)) }

    /** Сохранить разбор: новый ([id] == null) или следующий шаг прежнего. Ответ — его номер. */
    fun saveReview(v: AssistantView, id: Long?, draft: StatementDraft, shown: String): Long {
        val text = Wire.json.encodeToString(StatementDraft.serializer(), draft)
        if (id != null) {
            v.c.update("UPDATE assistant_reviews SET draft = ?, shown = ?, updated_at = now() WHERE id = ?", text, shown, id)
            return id
        }
        return v.c.queryOne(
            "INSERT INTO assistant_reviews (family_id, user_id, draft, shown) VALUES (?, ?, ?, ?) RETURNING id", v.family, v.caller.user, text, shown,
        ) { it.getLong(1) }!!
    }

    /**
     * Чистка: брошенные разборы — через неделю, список действий — через 90 дней, строки выписок — через 400 (по ним
     * узнаём статьи и повторную выписку).
     */
    fun purge(c: Connection) {
        AssistantAuth.purge(c)
        c.update("DELETE FROM assistant_reviews WHERE updated_at < now() - interval '7 days'")
        c.update("DELETE FROM assistant_actions WHERE created_at < now() - interval '90 days'")
        c.update("DELETE FROM assistant_rows WHERE day < current_date - 400")
    }

    companion object {
        /** Выписка на несколько сотен строк — самый большой запрос. */
        const val MAX_BYTES = 512L * 1024

        /** Номер «телефона» помощника в метках правок. Настоящие телефоны берут случайные 63 бита. */
        private const val NODE = 1L

        /** Правка пришла не с телефона: тихий пуш — всем телефонам семьи. */
        private const val NO_DEVICE = 0L
        private const val CACHED = 50
        private val EMPTY = Known(0, EMPTY_BUDGET, emptyMap(), Hlc.ZERO, Change())
        private val LABELS = MapSerializer(String.serializer(), String.serializer())
    }
}
