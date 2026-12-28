package com.akenory.planovo.ui.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.PlanMatch
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.calc.planMatch
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addSpending
import com.akenory.planovo.core.edit.checkNow
import com.akenory.planovo.core.edit.addPurchase
import com.akenory.planovo.core.edit.adjust
import com.akenory.planovo.core.edit.updateAdjustment
import com.akenory.planovo.core.edit.updatePurchase
import com.akenory.planovo.core.edit.updateSettings
import com.akenory.planovo.core.edit.addRule
import com.akenory.planovo.core.edit.deleteRule
import com.akenory.planovo.core.edit.updateCategory
import com.akenory.planovo.core.edit.updateRule
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.consequence
import com.akenory.planovo.core.edit.setNote
import com.akenory.planovo.core.edit.toggleDone
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.edit.deleteDebt
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.edit.setCushion
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.ui.more.AdjustmentDraft
import com.akenory.planovo.ui.more.CushionDraft
import com.akenory.planovo.ui.more.DebtDraft
import com.akenory.planovo.ui.more.SettingsDraft
import com.akenory.planovo.ui.plan.PurchaseDraft
import com.akenory.planovo.ui.plan.RuleDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Ссылка на операцию: по ней карточка находит операцию после пересчёта. */
data class OpRef(val source: OperationSource, val sourceId: Long, val nominalDate: LocalDate?) {
    companion object {
        fun of(op: Operation) = OpRef(op.source, op.sourceId, if (op.source == OperationSource.RULE) op.nominalDate else null)
    }
}

fun Forecast.find(ref: OpRef): Operation? = operations.firstOrNull {
    it.source == ref.source && it.sourceId == ref.sourceId && (ref.nominalDate == null || it.nominalDate == ref.nominalDate)
}

/** Черновик быстрого добавления (ТЗ 5.2). Живёт в модели экрана — складывание Fold его не теряет. */
data class QuickAddDraft(
    val income: Boolean = false,
    /** Ввод своей клавиатурой: «350+120». */
    val amount: String = "",
    /** Статья верхнего уровня. */
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    /** null — сегодня. */
    val date: LocalDate? = null,
    val note: String = "",
    /** Ответ «это по плану?» про операцию [plannedFor]; null — не отвечали. */
    val planned: Boolean? = null,
    val plannedFor: OpRef? = null,
) {
    val total: Money? get() = AmountInput.parse(amount)

    /** Можно сохранить: сумма больше нуля и выбрана статья (ТЗ 6: иначе «Сохранить» неактивна). */
    val canSave: Boolean get() = (total?.let { it > Money.ZERO } == true) && categoryId != null

    /** По плану ли трата: ответ — только про ту же запись плана, иначе то, что предложено по умолчанию. */
    fun isPlanned(match: PlanMatch): Boolean = planned?.takeIf { plannedFor == OpRef.of(match.operation) } ?: match.sure
}

/** Карточка операции (ТЗ 5.3): какая операция и что в ней правим (null — не правим). */
data class CardDraft(val ref: OpRef, val amount: String? = null, val note: String? = null)

/** Где хранятся данные для правок: снимок бюджета и запись правки с обратной правкой в ответ. */
interface EditStore {
    suspend fun load(): Budget?
    suspend fun apply(change: Change): Change
}

/** Правка статьи в меню «Категории»: название, иконка (null — по названию) и цвет (null — из палитры). */
data class CategoryDraft(val id: Long, val name: String, val icon: String?, val color: Long?)

/** Подсказка после правки с кнопкой «Отменить» (ТЗ 6); [onUndo] — вернуть и то, что закрыли вместе с правкой. */
class UndoEvent(val text: String, val undo: Change, val onUndo: (() -> Unit)? = null)

/**
 * Все правки из экранов. Каждая собирается по свежему снимку из базы и пишется по очереди,
 * поэтому два быстрых касания не перепутаются. После записи — подсказка «было → стало» и «Отменить».
 */
class Editor(
    private val scope: CoroutineScope,
    private val repository: EditStore,
    private val today: () -> LocalDate?,
    private val onError: (String) -> Unit,
) {
    private val mutex = Mutex()

    private val _quickAdd = MutableStateFlow<QuickAddDraft?>(null)

    /** Шторка быстрого добавления; null — закрыта. */
    val quickAdd: StateFlow<QuickAddDraft?> = _quickAdd.asStateFlow()

    private val _card = MutableStateFlow<CardDraft?>(null)
    val card: StateFlow<CardDraft?> = _card.asStateFlow()

    private val _early = MutableStateFlow<Operation?>(null)

    /** «Прошло раньше срока?» — операция из будущего, которую отметили; null — вопроса нет. */
    val early: StateFlow<Operation?> = _early.asStateFlow()

    /**
     * «Прошло» одним касанием (лента, главная). Бюджет, который ещё идёт, одним касанием не закрыть: потратили остаток
     * или нет, спрашивает карточка. У операции из будущего — сначала спросить, перенести ли на сегодня.
     */
    fun markDone(op: Operation) {
        val day = today()
        when {
            op.isRunning -> openCard(op)
            day != null && op.isEarlyDone(day) -> _early.value = op
            else -> apply(if (op.status == OpStatus.FACT) "Вернули в план" else "Прошло", op.date) { toggleDone(op) }
        }
    }

    fun closeEarly() {
        _early.value = null
    }

    private val _undo = Channel<UndoEvent>(Channel.BUFFERED)
    val undoEvents: Flow<UndoEvent> = _undo.receiveAsFlow()

    /**
     * Применить правку: [build] получает свежий бюджет. [label] — что сделали («Прошло»),
     * [at] — дата, по месяцу которой показать «остаток было → стало».
     * [onFailure] — правка не записалась (например, вернуть закрытый редактор с черновиком).
     */
    fun apply(label: String, at: LocalDate?, onFailure: (() -> Unit)? = null, build: Budget.() -> Change) {
        scope.launch { if (!save(label, at) { build() }) onFailure?.invoke() }
    }

    /** То же, но дождаться записи: false — не записалось, человеку об этом уже сказали. [onUndo] — см. [UndoEvent]. */
    suspend fun save(label: String, at: LocalDate?, onUndo: (() -> Unit)? = null, build: suspend Budget.() -> Change): Boolean =
        try {
            mutex.withLock {
                val budget = repository.load()
                val day = today()
                if (budget == null || day == null) return@withLock false
                val change = budget.build()
                // Ничего не меняется (повторное касание и т. п.) — не пишем и не показываем «Отменить».
                if (change.isEmpty || budget.apply(change) == budget) return@withLock true
                val hint = at?.let {
                    withContext(Dispatchers.Default) { Forecast(budget, day).consequence(change, it).short() }
                }
                val undo = repository.apply(change)
                _undo.send(UndoEvent(listOfNotNull(label, hint).joinToString(" · "), undo, onUndo))
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError("Не удалось сохранить: ${e.message ?: e::class.simpleName}")
            false
        }

    fun undo(event: UndoEvent) {
        scope.launch {
            try {
                mutex.withLock { repository.apply(event.undo) }
                event.onUndo?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Не удалось отменить: ${e.message ?: e::class.simpleName}")
            }
        }
    }

    // ——— Быстрое добавление ———

    fun openQuickAdd(date: LocalDate? = null) {
        _quickAdd.value = (_quickAdd.value ?: QuickAddDraft()).copy(date = date)
    }

    fun updateQuickAdd(change: (QuickAddDraft) -> QuickAddDraft) {
        _quickAdd.update { it?.let(change) }
    }

    fun closeQuickAdd() {
        _quickAdd.value = null
    }

    fun saveQuickAdd() {
        val draft = _quickAdd.value ?: return
        val day = today() ?: return
        val amount = draft.total ?: return
        val category = draft.subcategoryId ?: draft.categoryId ?: return
        if (!draft.canSave) return
        val date = draft.date ?: day
        _quickAdd.value = null
        apply("Записано", date) {
            val match = Forecast(this, day).planMatch(date, amount, category)
            addSpending(match, match != null && draft.isPlanned(match), date, amount, category, draft.note, day)
        }
    }

    // ——— Карточка операции ———

    fun openCard(op: Operation) {
        _card.value = CardDraft(OpRef.of(op))
    }

    fun updateCard(change: (CardDraft) -> CardDraft) {
        _card.update { it?.let(change) }
    }

    /** Закрыть карточку; изменённая заметка сохраняется. */
    fun closeCard(op: Operation?) {
        val draft = _card.value
        _card.value = null
        val note = draft?.note
        if (op != null && note != null && note.trim() != op.note.trim()) {
            apply("Заметка сохранена", null) { setNote(op, note) }
        }
    }

    // ——— Регулярная (вкладка «План», ТЗ 5.4) ———

    private val _rule = MutableStateFlow<RuleDraft?>(null)

    /** Открытый редактор регулярной; null — закрыт. */
    val rule: StateFlow<RuleDraft?> = _rule.asStateFlow()

    fun openNewRule(today: LocalDate, income: Boolean = false) {
        _rule.value = RuleDraft.new(today, income)
    }

    fun openRule(rule: Rule, budget: Budget) {
        _rule.value = RuleDraft.of(rule, budget)
    }

    fun editRuleDraft(change: (RuleDraft) -> RuleDraft) {
        _rule.update { it?.let(change) }
    }

    fun closeRule() {
        _rule.value = null
    }

    /**
     * Сохранить регулярную. Новая — добавляется; существующая — с [from] («С какой даты применить?»):
     * сегодня, выбранная дата или null — ко всем, включая прошлые.
     */
    fun saveRule(from: LocalDate?) {
        val draft = _rule.value ?: return
        val rule = draft.toRule() ?: return
        _rule.value = null
        // Не записалось — редактор открывается снова с тем же черновиком, ничего не потеряно.
        val restore = { _rule.compareAndSet(null, draft); Unit }
        val id = draft.ruleId
        if (id == null) {
            apply("Регулярная добавлена", rule.start, restore) { addRule(rule) }
        } else {
            apply("Регулярная изменена", from ?: rule.start, restore) {
                rules.firstOrNull { it.id == id }?.let { updateRule(it, rule, from) } ?: Change()
            }
        }
    }

    /** Удалить регулярную: [from] — «Убрать будущие» с этой даты; null — «Удалить всё, включая прошлые». */
    fun removeRule(ruleId: Long, from: LocalDate?) {
        val draft = _rule.value
        _rule.value = null
        apply("Регулярная удалена", from, { if (draft != null) _rule.compareAndSet(null, draft) }) {
            rules.firstOrNull { it.id == ruleId }?.let { deleteRule(it, from) } ?: Change()
        }
    }

    // ——— Статья в меню «Категории» (ТЗ 5.5) ———

    private val _category = MutableStateFlow<CategoryDraft?>(null)
    val category: StateFlow<CategoryDraft?> = _category.asStateFlow()

    fun openCategory(id: Long, budget: Budget) {
        val c = budget.category(id)
        _category.value = CategoryDraft(c.id, c.name, c.icon, c.color)
    }

    fun editCategoryDraft(change: (CategoryDraft) -> CategoryDraft) {
        _category.update { it?.let(change) }
    }

    fun closeCategory() {
        _category.value = null
    }

    /** Сохранить название, иконку и цвет открытой статьи. */
    fun saveCategory() {
        val d = _category.value ?: return
        if (d.name.isBlank()) return
        _category.value = null
        apply("Статья сохранена", null, { _category.compareAndSet(null, d) }) { updateCategory(d.id, d.name, d.icon, d.color) }
    }

    // ——— Покупка (вкладка «План» → «Покупки», ТЗ 5.4) ———

    private val _purchase = MutableStateFlow<PurchaseDraft?>(null)

    /** Открытая покупка (шторка); null — закрыта. */
    val purchase: StateFlow<PurchaseDraft?> = _purchase.asStateFlow()

    fun openNewPurchase(budget: Budget) {
        _purchase.value = PurchaseDraft.new(budget)
    }

    fun openPurchase(p: Purchase) {
        _purchase.value = PurchaseDraft.of(p)
    }

    fun editPurchaseDraft(change: (PurchaseDraft) -> PurchaseDraft) {
        _purchase.update { it?.let(change) }
    }

    fun closePurchase() {
        _purchase.value = null
    }

    /** Сохранить поля покупки (новая — «Хочу»). */
    fun savePurchase() {
        val d = _purchase.value ?: return
        if (!d.isValid) return
        _purchase.value = null
        val restore = { _purchase.compareAndSet(null, d); Unit }
        val id = d.id
        if (id == null) {
            apply("Покупка добавлена", null, restore) { d.toPurchase(null)?.let { addPurchase(it) } ?: Change() }
        } else {
            apply("Покупка сохранена", null, restore) { savedPurchase(d)?.let { updatePurchase(it) } ?: Change() }
        }
    }

    /**
     * Действие с покупкой («В план на дату», «Куплено», «Отменить»…). Поправленные в шторке поля
     * сохраняются той же правкой — одно «Отменить».
     */
    fun purchaseAction(label: String, at: LocalDate?, action: Budget.(Long) -> Change) {
        val d = _purchase.value ?: return
        val id = d.id ?: return
        _purchase.value = null
        apply(label, at, { _purchase.compareAndSet(null, d) }) {
            val fields = savedPurchase(d)?.let { updatePurchase(it) } ?: Change()
            fields + apply(fields).action(id)
        }
    }

    private fun Budget.savedPurchase(d: PurchaseDraft): Purchase? =
        purchases.firstOrNull { it.id == d.id }?.let { d.toPurchase(it) }

    // ——— Корректировка счёта («Ещё», ТЗ 4.6, 5.5) ———

    private val _adjustment = MutableStateFlow<AdjustmentDraft?>(null)

    /** Введённое на странице корректировки; null — ничего не начато (страница показывает новую). */
    val adjustment: StateFlow<AdjustmentDraft?> = _adjustment.asStateFlow()

    /** Правка черновика; [base] — с чего начать, если черновика ещё нет. */
    fun editAdjustmentDraft(base: AdjustmentDraft, change: (AdjustmentDraft) -> AdjustmentDraft) {
        _adjustment.update { change(it ?: base) }
    }

    /** Открыть прежнюю сверку для правки. Сверку по картам не правим — сверяют заново. */
    fun openAdjustment(a: Adjustment) {
        _adjustment.value = if (CheckNote.parse(a.note) == null) AdjustmentDraft.of(a) else null
    }

    fun closeAdjustment() {
        _adjustment.value = null
    }

    fun saveAdjustment() {
        val d = _adjustment.value ?: return
        val actual = d.actual ?: return
        val day = today() ?: return
        _adjustment.value = null
        val id = d.id
        apply("Сверка сохранена", d.date, { _adjustment.compareAndSet(null, d) }) {
            val f = Forecast(this, day)
            val check = d.check
            when {
                check != null -> f.checkNow(check, d.passed.mapNotNull { f.find(it) }.filter { it.status == OpStatus.PLAN && it.date == day })
                id == null -> f.adjust(d.date, actual, d.note)
                else -> f.updateAdjustment(id, d.date, actual, d.note)
            }
        }
    }

    // ——— Настройки расчёта («Ещё» → «Настройки», ТЗ 5.5) ———

    private val _settings = MutableStateFlow<SettingsDraft?>(null)

    /** Введённое на странице настроек; null — показывается то, что в бюджете. */
    val settings: StateFlow<SettingsDraft?> = _settings.asStateFlow()

    fun editSettingsDraft(base: SettingsDraft, change: (SettingsDraft) -> SettingsDraft) {
        _settings.update { change(it ?: base) }
    }

    fun closeSettings() {
        _settings.value = null
    }

    fun saveSettings() {
        val d = _settings.value ?: return
        val minimum = d.minimumMoney ?: return
        val limit = d.limitMoney ?: return
        val large = d.largeMoney ?: return
        _settings.value = null
        apply("Настройки сохранены", null, { _settings.compareAndSet(null, d) }) {
            updateSettings(d.horizon, minimum, limit, large)
        }
    }

    // ——— «Цели»: долги и подушка («Ещё» → «Цели», 0.12) ———

    private val _debt = MutableStateFlow<DebtDraft?>(null)

    /** Открытый долг (шторка); null — закрыт. */
    val debt: StateFlow<DebtDraft?> = _debt.asStateFlow()

    fun openDebt(budget: Budget, categoryId: Long) {
        val day = today() ?: return
        _debt.value = DebtDraft.of(budget, categoryId, day)
    }

    fun editDebtDraft(change: (DebtDraft) -> DebtDraft) {
        _debt.update { it?.let(change) }
    }

    fun closeDebt() {
        _debt.value = null
    }

    /** Вписать остаток (новый долг или сверка). */
    fun saveDebtDraft() {
        val d = _debt.value ?: return
        val balance = d.balanceMoney ?: return
        if (!d.isValid) return
        _debt.value = null
        val label = if (d.balanceMoney == Money.ZERO) "Долг закрыт" else if (d.existing) "Остаток сверен" else "Долг вписан"
        apply(label, null, { _debt.compareAndSet(null, d) }) { saveDebt(d.categoryId, balance, d.date, d.rateValue, d.kind) }
    }

    /** Убрать долг с экрана «Цели» — статья и платежи остаются. */
    fun removeDebt() {
        val d = _debt.value ?: return
        _debt.value = null
        apply("Убрано из «Целей»", null, { _debt.compareAndSet(null, d) }) {
            debts.firstOrNull { it.categoryId == d.categoryId }?.let { deleteDebt(it.id) } ?: Change()
        }
    }

    private val _cushion = MutableStateFlow<CushionDraft?>(null)

    /** Подушка, пока её правят на странице; null — показывается то, что в бюджете. */
    val cushion: StateFlow<CushionDraft?> = _cushion.asStateFlow()

    fun editCushionDraft(base: CushionDraft, change: (CushionDraft) -> CushionDraft) {
        _cushion.update { change(it ?: base) }
    }

    fun closeCushion() {
        _cushion.value = null
    }

    fun saveCushion() {
        val d = _cushion.value ?: return
        val amount = d.money ?: return
        val day = today() ?: return
        _cushion.value = null
        apply("Подушка: ${amount.format()}", null, { _cushion.compareAndSet(null, d) }) { setCushion(amount, day) }
    }

}
