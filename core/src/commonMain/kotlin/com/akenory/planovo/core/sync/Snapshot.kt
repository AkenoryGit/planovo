package com.akenory.planovo.core.sync

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.key
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Budget
import kotlinx.datetime.LocalDate

// Бюджет целиком как правка (шаг 11.1 ТЗ «Planovo для двоих»): так данные телефона становятся данными семьи,
// а новый телефон собирает бюджет из журнала семьи.

/**
 * Весь бюджет одной правкой: каждая запись, счёт и настройки. Первая запись журнала новой семьи —
 * из неё любой телефон семьи соберёт тот же бюджет ([fromJournal]).
 */
fun Budget.snapshot(): Change = Change(
    rules = rules.associateBy { it.id },
    edits = edits.associateBy { it.key },
    oneOffs = oneOffs.associateBy { it.id },
    sections = sections.associateBy { it.id },
    categories = categories.associateBy { it.id },
    purchases = purchases.associateBy { it.id },
    adjustments = adjustments.associateBy { it.id },
    account = account,
    settings = settings,
    earners = earners.associateBy { it.id },
    calendar = calendar.associateBy { it.date },
    debts = debts.associateBy { it.id },
    cushion = cushion,
    cushionMoves = cushionMoves.associateBy { it.id },
    path = path,
)

/**
 * Ключи записей снимка: каждая запись бюджета, счёт и все настройки расчёта. [records] от самого бюджета
 * счёт и настройки не дал бы — они не меняются, а у снимка они должны быть: новый телефон берёт их отсюда.
 */
fun Budget.snapshotKeys(): List<String> =
    (snapshot().records(this).keys + listOf(RecordKey.ACCOUNT, RecordKey.HORIZON, RecordKey.MINIMUM, RecordKey.LARGE_OPERATION, RecordKey.CUSHION) +
        (if (path != com.akenory.planovo.core.model.PathState()) listOf(RecordKey.PATH) else emptyList()))
        .distinct()

/**
 * Правка, которая превращает этот бюджет в [target]: убирает записи, которых в нём нет, ставит новые
 * и изменившиеся, счёт и настройки — если отличаются. В семье так заменяются данные (загрузка файла,
 * восстановление копии): замена уходит на другие телефоны обычной правкой, а не ломает обмен.
 */
fun Budget.diffTo(target: Budget): Change {
    fun <K, T : Any> diff(old: List<T>, new: List<T>, key: (T) -> K): Map<K, T?> {
        val before = old.associateBy(key)
        val after = new.associateBy(key)
        val out = LinkedHashMap<K, T?>()
        for (k in before.keys) if (k !in after) out[k] = null
        for ((k, v) in after) if (before[k] != v) out[k] = v
        return out
    }
    return Change(
        rules = diff(rules, target.rules) { it.id },
        edits = diff(edits, target.edits) { it.key },
        oneOffs = diff(oneOffs, target.oneOffs) { it.id },
        sections = diff(sections, target.sections) { it.id },
        categories = diff(categories, target.categories) { it.id },
        purchases = diff(purchases, target.purchases) { it.id },
        adjustments = diff(adjustments, target.adjustments) { it.id },
        account = target.account.takeIf { it != account },
        settings = target.settings.takeIf { it != settings },
        earners = diff(earners, target.earners) { it.id },
        calendar = diff(calendar, target.calendar) { it.date },
        debts = diff(debts, target.debts) { it.id },
        cushion = target.cushion.takeIf { it != cushion },
        cushionMoves = diff(cushionMoves, target.cushionMoves) { it.id },
        path = target.path.takeIf { it != path },
    )
}

/** Пустой бюджет: основа, на которую новый телефон собирает данные семьи. Счёт придёт из снимка. */
val EMPTY_BUDGET = Budget(Account(LocalDate(2025, 1, 1), Money.ZERO), sections = emptyList(), categories = emptyList())

/**
 * Бюджет семьи из её журнала (все записи с первого номера; свои и чужие — неважно): новый телефон,
 * второй телефон Димы, телефон после переустановки. В журнале должен быть снимок со счётом — иначе
 * семья ещё пустая ([IllegalStateException]: телефон, создавший семью, ещё не отправил данные).
 */
fun fromJournal(entries: List<JournalEntry>): MergeResult {
    check(entries.any { RecordKey.ACCOUNT in it.keys }) { "В семье ещё нет данных" }
    return EMPTY_BUDGET.merge(entries, emptyMap())
}
