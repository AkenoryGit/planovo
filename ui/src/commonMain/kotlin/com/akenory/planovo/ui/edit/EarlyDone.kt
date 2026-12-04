package com.akenory.planovo.ui.edit

import androidx.compose.runtime.Composable
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.canMoveFrom
import com.akenory.planovo.core.edit.doneOn
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.labelOf
import kotlinx.datetime.LocalDate

/** Спросить ли «перенести на сегодня?»: отмечают «прошло» у операции из будущего (04.12, Дмитрий). */
fun Operation.isEarlyDone(today: LocalDate): Boolean =
    status != OpStatus.FACT && date > today && (source == OperationSource.RULE || source == OperationSource.ONE_OFF)

/**
 * «Прошло раньше срока»: перенести на сегодня (у регулярной — только этот раз или этот и все следующие)
 * или оставить свою дату. [onDone] — подпись для «Отменить», дата для последствия и сама правка.
 */
@Composable
fun EarlyDoneDialog(
    op: Operation,
    budget: Budget,
    today: LocalDate,
    onDone: (label: String, at: LocalDate, build: Budget.() -> Change) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = budget.labelOf(op).title
    val day = Words.dayMonth(op.date)
    val regular = op.source == OperationSource.RULE
    val choices = buildList {
        add(
            Choice(
                if (regular) "Только этот раз — на сегодня" else "Перенести на сегодня",
                if (regular) "$day → сегодня, остальные — по расписанию" else "$day → сегодня",
            ) { onDone("Прошло сегодня", today) { doneOn(op, today) } },
        )
        if (regular && budget.canMoveFrom(op, today)) add(
            Choice("Этот и все следующие", "расписание сдвинется: следующие — на столько же раньше") {
                onDone("Прошло сегодня, следующие сдвинуты", today) { doneOn(op, today, all = true) }
            },
        )
        add(Choice("Оставить $day", "отметить прошедшей, дату не менять") { onDone("Прошло", op.date) { setStatus(op, OpStatus.FACT) } })
    }
    ChoiceDialog(
        title = "Прошло раньше срока?",
        text = "«$title» стоит на $day. Перенести на сегодня?",
        choices = choices,
        onDismiss = onDismiss,
    )
}
