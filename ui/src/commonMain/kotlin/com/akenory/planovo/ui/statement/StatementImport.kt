package com.akenory.planovo.ui.statement

import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.statement.BankNotice
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportDraft
import com.akenory.planovo.core.statement.ImportReview
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.statement.Statement
import com.akenory.planovo.core.statement.StatementLine
import com.akenory.planovo.core.statement.StatementNotUnderstood
import com.akenory.planovo.core.statement.StatementParser
import com.akenory.planovo.ui.edit.Editor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/**
 * Разбор выписки на экране (этап 16.4): прочитанные выписки, сверка и ответы человека. [review] — null, пока
 * ни одна выписка не прочиталась; [error] — последняя выписка не понята (по-русски); [reading] — читаем файл;
 * [closeRest] — остальное в бюджетах закрытых выпиской дней не потратили; [saving] — вносим.
 */
data class ImportUi(
    val names: List<String> = emptyList(),
    val review: ImportReview? = null,
    val answers: Map<Int, ImportAnswer> = emptyMap(),
    val error: String? = null,
    val reading: Boolean = false,
    val closeRest: Boolean = true,
    val saving: Boolean = false,
) {
    /** «N трат из банка ждут вас» — что ещё не внесли и о чём не ответили. */
    val waiting: Int by lazy { if (saving) 0 else review?.waiting(answers) ?: 0 }
}

/**
 * Модель разбора выписок: файлы приходят из «Поделиться», «Открыть в», «+» → «Выписка» и «Ещё» → «Данные»;
 * разбор живёт, пока на всё не ответили или его не убрали («Назад» его не теряет — на главной «ждут вас»).
 * Внесение — одна правка через [Editor] (с «Отменить»), в журнал семьи.
 */
class StatementImport(
    private val scope: CoroutineScope,
    private val load: suspend () -> Budget?,
    private val today: () -> LocalDate?,
    private val ownAccounts: () -> Set<String>,
    private val setOwnAccounts: (Set<String>) -> Unit,
    private val editor: Editor,
    /** Незаконченный разбор с прошлого запуска ([ImportDraft]) и куда его сохранять (null — разбора нет). */
    saved: String? = null,
    private val save: (String?) -> Unit = {},
) {
    private val mutex = Mutex()
    private var statements: List<Statement> = emptyList()
    private val _state = MutableStateFlow<ImportUi?>(null)

    init {
        // Разбор пережил выгрузку приложения из памяти: выписки и ответы — на месте, «ждут вас» — на главной.
        saved?.let(ImportDraft::decode)?.let { (list, answers) ->
            if (list.isNotEmpty()) {
                statements = list
                _state.value = ImportUi(answers = answers, reading = true)
                scope.launch { mutex.withLock { recount(null) } }
            }
        }
    }

    /** Состояние разбора изменилось — сохранить (выписки и ответы). */
    private fun persist() {
        val answers = _state.value?.answers.orEmpty()
        save(if (statements.isEmpty()) null else ImportDraft.encode(statements, answers))
    }

    /** Пересчитать разбор, когда данные бюджета готовы (после запуска сохранённый разбор ждёт их). */
    fun refresh() {
        if (statements.isEmpty() || _state.value?.review != null) return
        scope.launch { mutex.withLock { recount(_state.value?.error) } }
    }

    /** null — разбора нет. */
    val state: StateFlow<ImportUi?> = _state.asStateFlow()

    private val _open = MutableStateFlow(0)

    /** Растёт, когда пришёл файл, — оболочка открывает экран разбора. */
    val openRequests: StateFlow<Int> = _open.asStateFlow()

    /**
     * Открыли экран: разбора нет — пустой, с кнопкой «Выбрать файл»; есть — сверяем заново, за это время часть строк
     * могли отметить руками или внести со второго телефона.
     */
    fun start() {
        if (_state.value == null) _state.value = ImportUi()
        else scope.launch { mutex.withLock { if (statements.isNotEmpty()) recount(_state.value?.error) } }
    }

    /** Пришёл файл выписки [name] с содержимым [bytes]. */
    fun add(name: String, bytes: ByteArray) {
        _state.update { (it ?: ImportUi()).copy(reading = true, error = null) }
        _open.update { it + 1 }
        scope.launch {
            mutex.withLock {
                val error = try {
                    put(withContext(Dispatchers.Default) { StatementParser.parse(name, bytes) })
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: StatementNotUnderstood) {
                    "«$name»: ${e.reason}"
                } catch (e: Exception) {
                    "«$name»: не удалось прочитать файл"
                }
                recount(error)
            }
        }
    }

    /**
     * Траты из уведомлений банков (этап 19): добавляются к «выписке» «Уведомления банков» в разборе, без экрана —
     * на главной «ждут вас». Дубли — по отпечатку; выписка потом их только подтвердит.
     */
    fun addNotices(lines: List<StatementLine>) {
        if (lines.isEmpty()) return
        scope.launch {
            mutex.withLock {
                put(BankNotice.statement(lines))
                recount(_state.value?.error)
            }
        }
    }

    /** Добавить выписку: ответы остаются у своих строк. */
    private fun put(vararg more: Statement) {
        val all = ImportDraft.added(statements, more.toList())
        _state.update { (it ?: ImportUi()).let { s -> s.copy(answers = ImportDraft.moved(s.answers, statements, all)) } }
        statements = all
    }

    /** Платформа не смогла прочитать файл. */
    fun failed(name: String, reason: String) {
        _state.update { (it ?: ImportUi()).copy(reading = false, error = "«$name»: $reason") }
        _open.update { it + 1 }
    }

    /** Ответ на вопрос — сразу про все строки места; null — спросить снова. */
    fun answer(ids: List<Int>, answer: ImportAnswer?) {
        _state.update { s ->
            if (s == null || s.saving) s
            else s.copy(answers = if (answer == null) s.answers - ids.toSet() else s.answers + ids.associateWith { answer })
        }
        persist()
    }

    /** «Остальное из бюджетов не потратили» — снять, если тратили наличными. */
    fun setCloseRest(close: Boolean) = _state.update { it?.copy(closeRest = close) }

    /** «Мой счёт»: перевод не трата, и этот телефон запомнит его для следующих выписок. */
    fun ownAccount(ids: List<Int>) {
        val keys = _state.value?.review?.items.orEmpty().filter { it.id in ids && it.key.isNotEmpty() }.map { it.key }
        if (keys.isNotEmpty()) setOwnAccounts(ownAccounts() + keys)
        answer(ids, ImportAnswer.Skip)
        scope.launch { mutex.withLock { recount(_state.value?.error) } }
    }

    /**
     * «Внести N трат и отметить M» — одной правкой. Сверяем ещё раз по свежим данным: пока отвечали, ту же выписку мог
     * внести второй телефон. Вопросы без ответа остаются в разборе и ждут на главной; ответили на всё — он закрывается.
     */
    fun commit() {
        val ui = _state.value ?: return
        val review = ui.review ?: return
        val day = today() ?: return
        if (ui.saving) return
        _state.value = ui.copy(saving = true)
        scope.launch {
            mutex.withLock {
                val list = statements
                val own = ownAccounts()
                var after = ui.answers
                val done = editor.save(review.savedText(ui.answers), null, onUndo = { returned(list, ui.answers) }) {
                    withContext(Dispatchers.Default) {
                        val fresh = Reconcile.review(this@save, list, day, own)
                        after = fresh.afterSaving(ui.answers)
                        Reconcile.change(this@save, fresh, ui.answers, ui.closeRest)
                    }
                }
                // Не записалось — разбор с ответами остаётся как был. Пока вносили, его могли убрать.
                if (_state.value == null) return@withLock
                _state.update { it?.copy(saving = false, answers = if (done) after else ui.answers) }
                persist()
                if (done) recount(ui.error)
                if (done && _state.value?.waiting == 0) close()
            }
        }
    }

    /** Внесённое отменили — строки снова ждут, с прежними ответами. */
    private fun returned(list: List<Statement>, answers: Map<Int, ImportAnswer>) {
        scope.launch {
            mutex.withLock {
                val (all, before) = ImportDraft.returned(list, answers, statements, _state.value?.answers.orEmpty())
                statements = all
                _state.update { (it ?: ImportUi()).copy(answers = before) }
                recount(null)
            }
        }
    }

    /** Убрать разбор, ничего не внося. */
    fun close() {
        statements = emptyList()
        save(null)
        _state.value = null
    }

    private suspend fun recount(error: String?) {
        val budget = load()
        val day = today()
        val list = statements
        val own = ownAccounts()
        val review = if (list.isEmpty() || budget == null || day == null) null
        else withContext(Dispatchers.Default) { Reconcile.review(budget, list, day, own) }
        // Пока сверяли, разбор убрали.
        if (statements !== list) return
        _state.update { s ->
            (s ?: ImportUi()).copy(
                names = list.map { it.name },
                review = review,
                answers = s?.answers.orEmpty().let { review?.carried(it) ?: it },
                error = error,
                reading = false,
            )
        }
        persist()
    }
}
