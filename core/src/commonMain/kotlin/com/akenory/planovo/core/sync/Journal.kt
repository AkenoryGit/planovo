package com.akenory.planovo.core.sync

import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.edit.key
import com.akenory.planovo.core.model.Budget
import kotlinx.datetime.LocalDate

/**
 * Запись журнала изменений (шаг 9.2 ТЗ «Planovo для двоих»): одна правка [change] с меткой [hlc],
 * автором [author] и ключами записей [keys], которые она меняет. Журнал — то, что потом уйдёт на сервер
 * и придёт на другой телефон; пока синхронизации нет — история правок этого телефона.
 */
data class JournalEntry(
    val id: Long,
    val hlc: Hlc,
    val author: Long,
    val keys: List<String>,
    val change: Change,
)

/**
 * Ключ записи — «что именно изменилось»: по нему сравниваются правки двух телефонов
 * (побеждает более поздняя метка). Настройки расчёта — по каждой отдельно.
 */
object RecordKey {
    fun section(id: Long) = "section:$id"
    fun category(id: Long) = "category:$id"
    fun rule(id: Long) = "rule:$id"
    fun isRule(key: String) = key.startsWith("rule:")
    fun edit(key: EditKey) = "edit:${key.ruleId}:${key.originalDate}"
    fun oneOff(id: Long) = "oneOff:$id"
    fun purchase(id: Long) = "purchase:$id"
    fun adjustment(id: Long) = "adjustment:$id"
    fun earner(id: Long) = "earner:$id"
    fun calendar(date: LocalDate) = "calendar:$date"
    fun debt(id: Long) = "debt:$id"
    fun cushionMove(id: Long) = "cushionMove:$id"

    /** Дата и сумма на старте и лимиты — одной записью: меняются вместе. */
    const val ACCOUNT = "account"
    const val HORIZON = "settings:horizon"
    const val MINIMUM = "settings:minimum"
    const val LARGE_OPERATION = "settings:largeOperation"

    /** Подушка «Целей»: сумма и дата — одной записью. */
    const val CUSHION = "cushion"

    /** Ранг семьи и срок «подумать» (этап 15б) — одной записью. */
    const val PATH = "path"
}

/**
 * Какие записи меняет правка: ключ → убирается ли запись. [before] — бюджет до правки: счёт и настройки
 * попадают сюда, только если действительно меняются (и настройки — каждая своим ключом).
 * Отметки вхождений удалённого правила уходят вместе с ним — они здесь тоже, как удалённые:
 * иначе другой телефон не узнал бы, какие из его отметок старше удаления.
 */
fun Change.records(before: Budget): Map<String, Boolean> {
    val out = LinkedHashMap<String, Boolean>()
    fun <K, V> put(map: Map<K, V?>, key: (K) -> String) {
        for ((k, v) in map) out[key(k)] = v == null
    }
    put(sections, RecordKey::section)
    put(categories, RecordKey::category)
    put(rules, RecordKey::rule)
    put(edits, RecordKey::edit)
    put(oneOffs, RecordKey::oneOff)
    put(purchases, RecordKey::purchase)
    put(adjustments, RecordKey::adjustment)
    put(earners, RecordKey::earner)
    put(calendar, RecordKey::calendar)
    put(debts, RecordKey::debt)
    put(cushionMoves, RecordKey::cushionMove)
    val removedRules = rules.filterValues { it == null }.keys
    if (removedRules.isNotEmpty()) {
        (before.edits.map { it.key } + edits.keys).filter { it.ruleId in removedRules }.forEach { out[RecordKey.edit(it)] = true }
    }
    account?.let { if (it != before.account) out[RecordKey.ACCOUNT] = false }
    cushion?.let { if (it != before.cushion) out[RecordKey.CUSHION] = false }
    path?.let { if (it != before.path) out[RecordKey.PATH] = false }
    settings?.let { s ->
        val old = before.settings
        if (s.horizonMonths != old.horizonMonths) out[RecordKey.HORIZON] = false
        if (s.minimum != old.minimum) out[RecordKey.MINIMUM] = false
        if (s.largeOperation != old.largeOperation) out[RecordKey.LARGE_OPERATION] = false
    }
    return out
}

/**
 * Часть правки — только записи с ключами [keys] (счёт и настройки — по их ключам).
 * Для «последнего вида» удалённой записи и, на шаге 9.3, для чужой правки, где победили не все записи.
 */
fun Change.only(keys: Set<String>): Change {
    val s = settings
    return Change(
        rules = rules.filterKeys { RecordKey.rule(it) in keys },
        edits = edits.filterKeys { RecordKey.edit(it) in keys },
        oneOffs = oneOffs.filterKeys { RecordKey.oneOff(it) in keys },
        sections = sections.filterKeys { RecordKey.section(it) in keys },
        categories = categories.filterKeys { RecordKey.category(it) in keys },
        purchases = purchases.filterKeys { RecordKey.purchase(it) in keys },
        adjustments = adjustments.filterKeys { RecordKey.adjustment(it) in keys },
        account = account.takeIf { RecordKey.ACCOUNT in keys },
        settings = s.takeIf { keys.any { it in SETTINGS_KEYS } },
        earners = earners.filterKeys { RecordKey.earner(it) in keys },
        calendar = calendar.filterKeys { RecordKey.calendar(it) in keys },
        debts = debts.filterKeys { RecordKey.debt(it) in keys },
        cushion = cushion.takeIf { RecordKey.CUSHION in keys },
        cushionMoves = cushionMoves.filterKeys { RecordKey.cushionMove(it) in keys },
        path = path.takeIf { RecordKey.PATH in keys },
    )
}

private val SETTINGS_KEYS = setOf(RecordKey.HORIZON, RecordKey.MINIMUM, RecordKey.LARGE_OPERATION)
