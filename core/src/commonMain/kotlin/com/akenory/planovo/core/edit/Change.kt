package com.akenory.planovo.core.edit

import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.CalendarDay
import com.akenory.planovo.core.model.Cushion
import com.akenory.planovo.core.model.CushionMove
import com.akenory.planovo.core.model.PathState
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.Settings
import com.akenory.planovo.core.schedule.RuleChange
import kotlinx.datetime.LocalDate

/** Ключ исключения вхождения: правило и номинальная дата по расписанию. */
data class EditKey(val ruleId: Long, val originalDate: LocalDate)

val OccurrenceEdit.key: EditKey get() = EditKey(ruleId, originalDate)

/**
 * Правка данных (ТЗ 6: «отмена вместо вопросов»): какие записи поставить — новые или изменённые,
 * и какие убрать (значение null). Это просто данные: ядро применяет их к [Budget],
 * хранилище — к базе одной транзакцией; отмена — обратная правка [Budget.inverse].
 */
data class Change(
    val rules: Map<Long, Rule?> = emptyMap(),
    val edits: Map<EditKey, OccurrenceEdit?> = emptyMap(),
    val oneOffs: Map<Long, OneOff?> = emptyMap(),
    val sections: Map<Long, Section?> = emptyMap(),
    val categories: Map<Long, Category?> = emptyMap(),
    val purchases: Map<Long, Purchase?> = emptyMap(),
    val adjustments: Map<Long, Adjustment?> = emptyMap(),
    /** Новый общий счёт (сумма на старте, лимиты); null — не меняется. */
    val account: Account? = null,
    /** Новые настройки расчёта; null — не меняются. */
    val settings: Settings? = null,
    /** Люди с заработком — целиком (суммы по месяцам и факты по дням вместе с человеком). */
    val earners: Map<Long, Earner?> = emptyMap(),
    /** Дни производственного календаря по дате. */
    val calendar: Map<LocalDate, CalendarDay?> = emptyMap(),
    /** Долги экрана «Цели». */
    val debts: Map<Long, Debt?> = emptyMap(),
    /** Новая подушка; null — не меняется. */
    val cushion: Cushion? = null,
    /** Движения подушки (этап 15б). */
    val cushionMoves: Map<Long, CushionMove?> = emptyMap(),
    /** Новый ранг и срок «подумать»; null — не меняются. */
    val path: PathState? = null,
) {
    val isEmpty: Boolean
        get() = rules.isEmpty() && edits.isEmpty() && oneOffs.isEmpty() &&
            sections.isEmpty() && categories.isEmpty() && purchases.isEmpty() && adjustments.isEmpty() &&
            account == null && settings == null && earners.isEmpty() && calendar.isEmpty() &&
            debts.isEmpty() && cushion == null && cushionMoves.isEmpty() && path == null

    /** Сначала эта правка, потом [other]; по одному ключу побеждает более поздняя. */
    operator fun plus(other: Change): Change = Change(
        rules + other.rules,
        edits + other.edits,
        oneOffs + other.oneOffs,
        sections + other.sections,
        categories + other.categories,
        purchases + other.purchases,
        adjustments + other.adjustments,
        other.account ?: account,
        other.settings ?: settings,
        earners + other.earners,
        calendar + other.calendar,
        debts + other.debts,
        other.cushion ?: cushion,
        cushionMoves + other.cushionMoves,
        other.path ?: path,
    )
}

/** Бюджет после правки. Убранное правило уносит свои исключения (как в базе). */
fun Budget.apply(change: Change): Budget {
    if (change.isEmpty) return this
    val removedRules = change.rules.filterValues { it == null }.keys
    return copy(
        rules = merge(rules, change.rules) { it.id },
        edits = merge(edits.filter { it.ruleId !in removedRules }, change.edits) { it.key }
            .filter { it.ruleId !in removedRules },
        oneOffs = merge(oneOffs, change.oneOffs) { it.id },
        sections = merge(sections, change.sections) { it.id },
        categories = merge(categories, change.categories) { it.id },
        purchases = merge(purchases, change.purchases) { it.id },
        adjustments = merge(adjustments, change.adjustments) { it.id },
        account = change.account ?: account,
        settings = change.settings ?: settings,
        earners = merge(earners, change.earners) { it.id },
        calendar = merge(calendar, change.calendar) { it.date }.sortedBy { it.date },
        debts = merge(debts, change.debts) { it.id },
        cushion = change.cushion ?: cushion,
        cushionMoves = merge(cushionMoves, change.cushionMoves) { it.id },
        path = change.path ?: path,
    )
}

/** Заменяет и убирает записи по ключу; порядок прежних сохраняется, новые — в конце. */
private fun <K, T : Any> merge(items: List<T>, changes: Map<K, T?>, key: (T) -> K): List<T> {
    if (changes.isEmpty()) return items
    val result = ArrayList<T>(items.size + changes.size)
    val seen = HashSet<K>()
    for (item in items) {
        val k = key(item)
        seen += k
        if (k in changes) changes[k]?.let { result += it } else result += item
    }
    for ((k, v) in changes) if (k !in seen && v != null) result += v
    return result
}

/**
 * Обратная правка: применённая к бюджету после [change], возвращает этот бюджет.
 * Считается по бюджету ДО правки. Убранное правило возвращается вместе со своими исключениями.
 */
fun Budget.inverse(change: Change): Change {
    val rulesById = rules.associateBy { it.id }
    val editsByKey = edits.associateBy { it.key }
    val oneOffsById = oneOffs.associateBy { it.id }
    val sectionsById = sections.associateBy { it.id }
    val categoriesById = categories.associateBy { it.id }
    val purchasesById = purchases.associateBy { it.id }
    val adjustmentsById = adjustments.associateBy { it.id }
    val removedRules = change.rules.filterValues { it == null }.keys
    val restoredEdits = edits.filter { it.ruleId in removedRules }.associateBy { it.key }
    return Change(
        rules = change.rules.keys.associateWith { rulesById[it] },
        edits = change.edits.keys.associateWith { editsByKey[it] } + restoredEdits,
        oneOffs = change.oneOffs.keys.associateWith { oneOffsById[it] },
        sections = change.sections.keys.associateWith { sectionsById[it] },
        categories = change.categories.keys.associateWith { categoriesById[it] },
        purchases = change.purchases.keys.associateWith { purchasesById[it] },
        adjustments = change.adjustments.keys.associateWith { adjustmentsById[it] },
        account = account.takeIf { change.account != null },
        settings = settings.takeIf { change.settings != null },
        earners = change.earners.keys.associateWith { id -> earners.firstOrNull { it.id == id } },
        calendar = change.calendar.keys.associateWith { date -> calendar.firstOrNull { it.date == date } },
        debts = change.debts.keys.associateWith { id -> debts.firstOrNull { it.id == id } },
        cushion = cushion.takeIf { change.cushion != null },
        cushionMoves = change.cushionMoves.keys.associateWith { id -> cushionMoves.firstOrNull { it.id == id } },
        path = path.takeIf { change.path != null },
    )
}

/** Правка правила «с даты» или удаление будущих — как правка данных. */
fun Budget.changeOf(original: Rule, result: RuleChange): Change {
    val ruleChanges = HashMap<Long, Rule?>()
    ruleChanges[original.id] = result.old
    result.new?.let { ruleChanges[it.id] = it }
    val touched = setOf(original.id) + listOfNotNull(result.new?.id)
    val before = edits.filter { it.ruleId in touched }.associateBy { it.key }
    val after = result.edits.associateBy { it.key }
    val editChanges = HashMap<EditKey, OccurrenceEdit?>()
    for (k in before.keys) if (k !in after) editChanges[k] = null
    for ((k, v) in after) if (before[k] != v) editChanges[k] = v
    return Change(rules = ruleChanges, edits = editChanges)
}

/**
 * Номера новых записей — из [Ids]: уникальны между телефонами семьи (раньше были «наибольший + 1»,
 * на двух телефонах такие совпали бы). Имена прежние, чтобы правки не менялись.
 */
@Suppress("UnusedReceiverParameter") internal fun Budget.nextRuleId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextOneOffId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextSectionId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextCategoryId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextPurchaseId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextAdjustmentId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextEarnerId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextDebtId(): Long = Ids.next()
@Suppress("UnusedReceiverParameter") internal fun Budget.nextMoveId(): Long = Ids.next()
