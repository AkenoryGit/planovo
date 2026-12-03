package com.akenory.planovo.core.edit

import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import kotlinx.datetime.LocalDate

// Покупки (ТЗ 4.1, 4.3, 5.4). «Хочу» и «Отменено» в расчёт не входят; «В плане» — разовая операция
// на свою дату (связана с покупкой), «Куплено» — та же операция фактом.

/** Разовая операция покупки: «В плане» — план, «Куплено» — факт. */
fun Budget.oneOffOf(purchase: Purchase): OneOff? = oneOffs.firstOrNull { it.purchaseId == purchase.id }

private fun Budget.purchase(id: Long): Purchase =
    purchases.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Нет покупки с id=$id")

/** Новая покупка — «Хочу»; номер присваивается здесь. */
fun Budget.addPurchase(purchase: Purchase): Change {
    val id = nextPurchaseId()
    return Change(purchases = mapOf(id to purchase.copy(id = id, title = purchase.title.trim(), note = purchase.note.trim(), status = PurchaseStatus.WANT)))
}

/**
 * Изменить название, сумму, статью, приоритет, желаемую дату, заметку (статус меняется действиями).
 * У запланированной вместе с ней меняется её разовая операция: сумма, статья, заметка.
 */
fun Budget.updatePurchase(edited: Purchase): Change {
    val current = purchase(edited.id)
    val next = edited.copy(title = edited.title.trim(), note = edited.note.trim(), status = current.status)
    if (next == current) return Change()
    val op = oneOffOf(current)
    // Заметку операции трогаем, только если поменяли заметку покупки (в карточке у операции может быть своя).
    val note = if (next.note != current.note) next.note else op?.note.orEmpty()
    val oneOff = when {
        op == null -> null
        op.status == OpStatus.PLAN -> op.copy(amount = next.amount, plannedAmount = next.amount, categoryId = next.categoryId, note = note)
        // Купленная: сумма покупки — сколько заплатили; план операции остаётся прежним.
        else -> op.copy(amount = if (next.amount != current.amount) next.amount else op.amount, categoryId = next.categoryId, note = note)
    }
    return Change(
        purchases = mapOf(next.id to next),
        oneOffs = if (oneOff != null && oneOff != op) mapOf(oneOff.id to oneOff) else emptyMap(),
    )
}

/** «В план на дату»: покупка входит в расчёт разовой операцией на [date]; уже запланированная — переносится. */
fun Budget.planPurchase(id: Long, date: LocalDate): Change {
    val p = purchase(id)
    val op = oneOffOf(p)
    val oneOff = OneOff(
        id = op?.id ?: nextOneOffId(),
        date = date,
        amount = p.amount,
        categoryId = p.categoryId,
        status = OpStatus.PLAN,
        plannedAmount = p.amount,
        note = op?.note ?: p.note,
        purchaseId = p.id,
    )
    return Change(
        purchases = mapOf(id to p.copy(status = PurchaseStatus.PLANNED)),
        oneOffs = mapOf(oneOff.id to oneOff),
    )
}

/**
 * «Куплено»: операция становится фактом. Запланированная — в свою дату, если она уже наступила,
 * иначе сегодня; купленная без плана — сегодня, «по факту» (без плановой суммы).
 */
fun Budget.buyPurchase(id: Long, today: LocalDate): Change {
    val p = purchase(id)
    val op = oneOffOf(p)
    val oneOff = if (op != null) {
        op.copy(
            date = if (op.date <= today) op.date else today,
            status = OpStatus.FACT,
            plannedAmount = op.plannedAmount ?: p.amount,
        )
    } else {
        OneOff(nextOneOffId(), today, p.amount, p.categoryId, OpStatus.FACT, plannedAmount = null, note = p.note, purchaseId = p.id)
    }
    return Change(
        purchases = mapOf(id to p.copy(status = PurchaseStatus.BOUGHT)),
        oneOffs = mapOf(oneOff.id to oneOff),
    )
}

/** «Отменить»: из расчёта уходит; запланированная операция удаляется. Купленную не отменяют. */
fun Budget.cancelPurchase(id: Long): Change {
    val p = purchase(id)
    if (p.status == PurchaseStatus.BOUGHT || p.status == PurchaseStatus.CANCELLED) return Change()
    return Change(purchases = mapOf(id to p.copy(status = PurchaseStatus.CANCELLED))) + removePlanned(p)
}

/** Вернуть в «Хочу»: из плана (операция удаляется) или из отменённых. */
fun Budget.wantPurchase(id: Long): Change {
    val p = purchase(id)
    if (p.status == PurchaseStatus.WANT || p.status == PurchaseStatus.BOUGHT) return Change()
    return Change(purchases = mapOf(id to p.copy(status = PurchaseStatus.WANT))) + removePlanned(p)
}

/** Удалить покупку. Купленная остаётся в истории разовой операцией (с названием покупки в заметке). */
fun Budget.deletePurchase(id: Long): Change {
    val p = purchase(id)
    val op = oneOffOf(p)
    val oneOff: Pair<Long, OneOff?>? = when {
        op == null -> null
        op.status == OpStatus.FACT -> op.id to op.copy(purchaseId = null, note = listOf(p.title, op.note).filter { it.isNotBlank() }.joinToString(" · "))
        else -> op.id to null
    }
    return Change(purchases = mapOf(id to null), oneOffs = listOfNotNull(oneOff).toMap())
}

/** Операция покупки, если она не факт, — убрать (для отмены и возврата в «Хочу»). */
private fun Budget.removePlanned(p: Purchase): Change {
    val op = oneOffOf(p) ?: return Change()
    return if (op.status == OpStatus.FACT) Change() else Change(oneOffs = mapOf(op.id to null))
}

/**
 * Правки операций (карточка, свайп, удаление) у разовой операции покупки меняют и саму покупку:
 * факт — «Куплено», план — «В плане», пропуск — «Отменено», удаление — снова «Хочу»; сумма покупки —
 * сумма операции (у плана — сколько планируем, у факта — сколько заплатили).
 * Покупки, которые правка меняет сама, не трогаются.
 */
internal fun Budget.withPurchaseSync(change: Change): Change {
    if (change.oneOffs.isEmpty() || purchases.isEmpty()) return change
    val synced = HashMap<Long, Purchase?>()
    for ((id, next) in change.oneOffs) {
        val before = oneOffs.firstOrNull { it.id == id }
        val purchaseId = before?.purchaseId ?: next?.purchaseId ?: continue
        if (purchaseId in change.purchases || purchaseId in synced) continue
        val p = purchases.firstOrNull { it.id == purchaseId } ?: continue
        val updated = if (next == null || next.purchaseId != purchaseId) {
            p.copy(status = PurchaseStatus.WANT)
        } else {
            p.copy(
                status = when (next.status) {
                    OpStatus.PLAN -> PurchaseStatus.PLANNED
                    OpStatus.FACT -> PurchaseStatus.BOUGHT
                    OpStatus.SKIPPED -> PurchaseStatus.CANCELLED
                },
                amount = if (next.status == OpStatus.SKIPPED) p.amount else next.amount,
                categoryId = next.categoryId,
            )
        }
        if (updated != p) synced[purchaseId] = updated
    }
    return if (synced.isEmpty()) change else change + Change(purchases = synced)
}
