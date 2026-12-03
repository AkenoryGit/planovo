package com.akenory.planovo.ui.plan

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.AmountInput
import kotlinx.datetime.LocalDate

/** Приоритеты покупки (ТЗ 4.1): 1 «Обязательно» … 4 «Мечта». */
val PRIORITIES: List<Pair<Int, String>> = listOf(1 to "Обязательно", 2 to "Важно", 3 to "Хорошо бы", 4 to "Мечта")

fun priorityTitle(priority: Int): String = PRIORITIES.firstOrNull { it.first == priority }?.second ?: "Хорошо бы"

/**
 * Черновик покупки (ТЗ 5.4): поля как их ввели. Живёт в модели экрана — складывание Fold его не теряет.
 * [id] == null — новая покупка.
 */
data class PurchaseDraft(
    val id: Long? = null,
    val title: String = "",
    val amount: String = "",
    val categoryId: Long? = null,
    val priority: Int = 3,
    val desiredDate: LocalDate? = null,
    val note: String = "",
) {
    val money: Money? get() = Money.parse(amount)?.takeIf { it > Money.ZERO }

    /** Ошибка суммы — только когда что-то введено (пустая форма не ругается). */
    val amountError: String?
        get() = when {
            amount.isBlank() -> null
            Money.parse(amount) == null -> "Не похоже на сумму"
            money == null -> "Сумма больше нуля"
            else -> null
        }

    val isValid: Boolean get() = title.isNotBlank() && money != null && categoryId != null

    /** Покупка из черновика; статус — прежний ([original]) или «Хочу». null — поля не заполнены. */
    fun toPurchase(original: Purchase?): Purchase? {
        if (!isValid) return null
        return Purchase(
            id = id ?: 0,
            title = title.trim(),
            amount = money!!,
            categoryId = categoryId!!,
            priority = priority,
            status = original?.status ?: PurchaseStatus.WANT,
            desiredDate = desiredDate,
            note = note.trim(),
        )
    }

    companion object {
        fun new(budget: Budget): PurchaseDraft = PurchaseDraft(categoryId = defaultCategory(budget))

        fun of(p: Purchase) = PurchaseDraft(
            id = p.id,
            title = p.title,
            amount = AmountInput.display(AmountInput.of(p.amount)),
            categoryId = p.categoryId,
            priority = p.priority,
            desiredDate = p.desiredDate,
            note = p.note,
        )

        /** Статья по умолчанию: как у последней покупки, иначе первая в разделе разовых покупок. */
        fun defaultCategory(budget: Budget): Long? {
            val usable = budget.categories.filter { !it.archived && budget.section(it.sectionId).kind == SectionKind.EXPENSE }
            budget.purchases.lastOrNull()?.categoryId?.takeIf { id -> usable.any { it.id == id } }?.let { return it }
            val section = budget.sections.filter { it.kind == SectionKind.EXPENSE }
                .firstOrNull { it.name.contains("покуп", ignoreCase = true) }
            val roots = usable.filter { it.parentId == null }.sortedWith(compareBy({ budget.section(it.sectionId).order }, { it.order }, { it.id }))
            return (section?.let { s -> roots.firstOrNull { it.sectionId == s.id } } ?: roots.firstOrNull())?.id
        }
    }
}
