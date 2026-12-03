package com.akenory.planovo.ui.statement

import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.statement.BankNotice
import com.akenory.planovo.core.statement.ImportAnswer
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
 * ни одна выписка не прочиталась; [error] — последняя выписка не понята (по-русски); [reading] — читаем файл.
 */
data class ImportUi(
    val names: List<String> = emptyList(),
    val review: ImportReview? = null,
    val answers: Map<Int, ImportAnswer> = emptyMap(),
    val error: String? = null,
    val reading: Boolean = false,
) {
    /** «N трат из банка ждут вас» — новые траты и вопросы, пока разбор не внесли. */
    val waiting: Int get() = review?.let { it.newCount + it.questionCount } ?: 0
}

/**
 * Модель разбора выписок: файлы приходят из «Поделиться», «Открыть в», «+» → «Выписка» и «Ещё» → «Данные»;
 * разбор живёт, пока его не внесли или не убрали («Назад» его не теряет — на главной «ждут вас»).
 * Внесение — одна правка через [Editor] (с «Отменить»), в журнал семьи.
 */
class StatementImport(
    private val scope: CoroutineScope,
    private val load: suspend () -> Budget?,
    private val today: () -> LocalDate?,
    private val ownAccounts: () -> Set<String>,
    private val setOwnAccounts: (Set<String>) -> Unit,
    private val editor: Editor,
) {
    private val mutex = Mutex()
    private val statements = ArrayList<Statement>()
    private val _state = MutableStateFlow<ImportUi?>(null)

    /** null — разбора нет. */
    val state: StateFlow<ImportUi?> = _state.asStateFlow()

    private val _open = MutableStateFlow(0)

    /** Растёт, когда пришёл файл, — оболочка открывает экран разбора. */
    val openRequests: StateFlow<Int> = _open.asStateFlow()

    /** Пустой разбор — экран с кнопкой «Выбрать файл». */
    fun start() {
        if (_state.value == null) _state.value = ImportUi()
    }

    /** Пришёл файл выписки [name] с содержимым [bytes]. */
    fun add(name: String, bytes: ByteArray) {
        _state.update { (it ?: ImportUi()).copy(reading = true, error = null) }
        _open.update { it + 1 }
        scope.launch {
            mutex.withLock {
                val error = try {
                    val st = withContext(Dispatchers.Default) { StatementParser.parse(name, bytes) }
                    if (statements.none { it.name == st.name && it.lines == st.lines }) statements += st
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
                val old = statements.firstOrNull { it.name == BankNotice.NAME }
                if (old != null) statements.remove(old)
                statements += BankNotice.statement(old?.lines.orEmpty() + lines)
                if (_state.value == null) _state.value = ImportUi()
                recount(_state.value?.error)
            }
        }
    }

    /** Платформа не смогла прочитать файл. */
    fun failed(name: String, reason: String) {
        _state.update { (it ?: ImportUi()).copy(reading = false, error = "«$name»: $reason") }
        _open.update { it + 1 }
    }

    fun answer(id: Int, answer: ImportAnswer?) {
        _state.update { s -> s?.copy(answers = if (answer == null) s.answers - id else s.answers + (id to answer)) }
    }

    /** «Мой счёт»: перевод не трата, и этот телефон запомнит его для следующих выписок. */
    fun ownAccount(id: Int) {
        val key = _state.value?.review?.items?.firstOrNull { it.id == id }?.key ?: return
        if (key.isNotEmpty()) setOwnAccounts(ownAccounts() + key)
        _state.update { s -> s?.copy(answers = s.answers + (id to ImportAnswer.Skip)) }
        scope.launch { mutex.withLock { recount(_state.value?.error) } }
    }

    /** «Внести N трат и отметить M» — одной правкой; разбор закрывается. */
    fun commit() {
        val s = _state.value ?: return
        val review = s.review ?: return
        val n = review.toEnter(s.answers).size
        val label = when {
            n > 0 && review.planCount > 0 -> "Внесено ${ImportReview.spends(n)}, отмечено ${review.planCount}"
            n > 0 -> "Внесено ${ImportReview.spends(n)}"
            else -> "Отмечено ${review.planCount}"
        }
        editor.apply(label, null) { Reconcile.change(this, review, s.answers) }
        close()
    }

    /** Убрать разбор, ничего не внося. */
    fun close() {
        statements.clear()
        _state.value = null
    }

    private suspend fun recount(error: String?) {
        val budget = load()
        val day = today()
        val review = if (statements.isEmpty() || budget == null || day == null) null else {
            val list = statements.toList()
            val own = ownAccounts()
            withContext(Dispatchers.Default) { Reconcile.review(budget, list, day, own) }
        }
        _state.update { s ->
            ImportUi(
                names = statements.map { it.name },
                review = review,
                answers = s?.answers.orEmpty(),
                error = error,
                reading = false,
            )
        }
    }
}
