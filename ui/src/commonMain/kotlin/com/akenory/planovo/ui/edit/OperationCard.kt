@file:OptIn(ExperimentalMaterial3Api::class)

package com.akenory.planovo.ui.edit

import androidx.compose.foundation.layout.heightIn
import com.akenory.planovo.ui.components.TightButton
import com.akenory.planovo.ui.components.largeFont
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.CheckNote
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.editedAmount
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.closeRest
import com.akenory.planovo.core.edit.doneOn
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.canMoveFrom
import com.akenory.planovo.core.edit.consequence
import com.akenory.planovo.core.edit.delete
import com.akenory.planovo.core.edit.deleteAdjustment
import com.akenory.planovo.core.edit.isEditable
import com.akenory.planovo.core.edit.isRule
import com.akenory.planovo.core.edit.move
import com.akenory.planovo.core.edit.moveFrom
import com.akenory.planovo.core.edit.ruleOf
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setAmountFrom
import com.akenory.planovo.core.edit.setCategory
import com.akenory.planovo.core.edit.setNote
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.labelOf
import com.akenory.planovo.ui.components.operationColor
import com.akenory.planovo.ui.components.signed
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.PaperSheet
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.theme.LocalNotebook
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import com.akenory.planovo.ui.components.ButtonPair
import androidx.compose.runtime.CompositionLocalProvider
import com.akenory.planovo.ui.components.LocalHideAmounts
import androidx.compose.ui.platform.LocalDensity

/** Карточка операции (ТЗ 5.3) — нижняя шторка по касанию операции. */
@Composable
fun OperationSheet(
    op: Operation,
    draft: CardDraft,
    forecast: Forecast,
    editor: Editor,
    onOpenRule: (Rule) -> Unit = {},
    onOpenAdjustment: (Adjustment) -> Unit = {},
    who: String? = null,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperSheet(onDismissRequest = { editor.closeCard(op) }, sheetState = sheet) {
        OperationCardContent(op, draft, forecast, editor, onOpenRule, onOpenAdjustment, who)
    }
}

/** Что спросить «только этот раз или все следующие». */
private enum class Ask { AMOUNT, MOVE, DELETE, EARLY }

@Composable
fun OperationCardContent(
    op: Operation,
    draft: CardDraft,
    forecast: Forecast,
    editor: Editor,
    onOpenRule: (Rule) -> Unit = {},
    onOpenAdjustment: (Adjustment) -> Unit = {},
    /** В семье — кто внёс и кто последним менял: «Марина, сегодня в 14:05» (шаг 11.3); без семьи — null. */
    who: String? = null,
) {
    val budget = forecast.budget
    val colors = MaterialTheme.colorScheme
    val semantic = LocalSemanticColors.current
    val label = budget.labelOf(op)
    val rule = budget.ruleOf(op)
    val editable = op.isEditable
    // Бюджет, который ещё идёт: крупно — остаток, правят — его целиком (этап 25).
    val running = op.envelope?.takeIf { op.isRunning }
    val whole = op.editedAmount
    var ask by rememberSaveable { mutableStateOf<Ask?>(null) }
    var moveTo by rememberSaveable { mutableStateOf<Long?>(null) } // epoch day выбранной даты переноса
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickingCategory by rememberSaveable { mutableStateOf(false) }

    // Действие закрывает карточку; поправленная заметка сохраняется той же правкой (одно «Отменить»).
    fun done(labelText: String, at: LocalDate?, build: Budget.() -> Change) {
        val note = draft.note?.takeIf { it.trim() != op.note.trim() }
        editor.updateCard { it.copy(note = null) }
        editor.closeCard(op)
        editor.apply(labelText, at) {
            val withNote = if (note != null) setNote(op, note) else Change()
            withNote + apply(withNote).build()
        }
    }

    // Карточка («Графит»): значок, название и сумма крупно по центру, ниже — свойства строками.
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth().paper(rememberPaper(scroll)).verticalScroll(scroll).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Значок 56 dp и название крупно.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CategoryBadge(budget, op.categoryId, size = 56.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    label.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = LocalNotebook.current.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                label.subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
            }
        }

        // Сумма крупно, с копейками, прямо на листе; касание — правка своей клавиатурой (копейки — только здесь, ТЗ 7).
        val editing = draft.amount
        if (editing == null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = editable, onClickLabel = "изменить сумму") {
                        editor.updateCard { it.copy(amount = AmountInput.of(whole)) }
                    },
            ) {
                // Карточку открыли сами — сумма видна и при скрытых суммах (как в 0.7 и как на клавиатуре правки).
                CompositionLocalProvider(LocalHideAmounts provides false) {
                    Amount(
                        op.signed(),
                        MoneyText.hero,
                        color = operationColor(op),
                        showPlus = op.kind != SectionKind.EXPENSE,
                        kopecks = true,
                    )
                }
                if (editable) {
                    Text(
                        if (running != null) "осталось · коснитесь, чтобы изменить бюджет" else "коснитесь, чтобы изменить сумму",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        } else {
            // У возврата (отрицательная сумма) знак сохраняется: клавиатура вводит только величину.
            val newAmount = AmountInput.parse(editing)?.let { if (op.amount.isNegative) -it else it }
            val onKey: (Char) -> Unit = { key -> editor.updateCard { it.copy(amount = AmountInput.press(it.amount ?: "", key)) } }
            val clear = { editor.updateCard { it.copy(amount = "") } }
            val canSave = newAmount != null && newAmount.kopecks != 0L && newAmount != whole
            val save = {
                if (newAmount != null) {
                    if (op.isRule) ask = Ask.AMOUNT else done("Сумма изменена", op.date) { setAmount(op, newAmount) }
                }
            }
            // Сумма, справа — «Отмена»; «стереть» и «✓» (сохранить) — на клавиатуре.
            AmountDisplay(
                text = editing,
                color = if (op.kind == SectionKind.INCOME) semantic.good else colors.onSurface,
                onKey = onKey,
                onClear = clear,
                backspace = false,
                trailing = { PenButton(onClick = { editor.updateCard { it.copy(amount = null) } }) { Text("Отмена") } },
            )
            // Клавиатура — сразу под суммой и не двигается, пока набираешь (0.9.1: листочек над ней появлялся и
            // пропадал с каждой цифрой — клавиши прыгали, Дима промахивался).
            AmountKeypad(onKey = onKey, onClear = clear, onDone = save, doneEnabled = canSave)
            // До сохранения видно последствие (ТЗ 5.3): «Остаток 31.10: … → … · дно …» — листочком под клавиатурой.
            val preview by produceState<String?>(null, editing, forecast) {
                value = if (newAmount == null || newAmount == whole) null else withContext(Dispatchers.Default) {
                    forecast.consequence(budget.setAmount(op, newAmount), op.date).text()
                }
            }
            preview?.let { consequence ->
                // Первой строкой — что меняем: сумма может уже уехать вверх (крупный шрифт).
                val now = newAmount ?: return@let
                fun money(m: com.akenory.planovo.core.Money) = m.abs().format(withKopecks = m.kopecks % 100 != 0L)
                Sticky(Modifier.fillMaxWidth(), fill = LocalNotebook.current.highlight) {
                    Text(
                        "${money(now)} вместо ${money(whole)}. " + (if (op.isRule) "Если только этот раз: $consequence" else consequence),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        // Свойства — плиткой, строками «подпись — значение».
        Sticky(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (running != null) {
                    InfoRow("Период", if (running.from == running.to) Words.dayMonth(running.to) else Words.period(running.from, running.to))
                } else {
                    InfoRow("Дата", Words.fullDate(op.date).replaceFirstChar { it.uppercaseChar() } +
                        (op.plannedDate?.takeIf { it != op.date }?.let { " · по плану ${Words.short(it)}" } ?: ""))
                }
                InfoRow(
                    "Статус",
                    when {
                        op.status == OpStatus.FACT -> "прошло"
                        op.status == OpStatus.SKIPPED -> "пропущено — в расчёт не входит"
                        running != null && op.needsCheck -> "не отмечено — срок прошёл"
                        running != null -> "идёт до ${Words.dayMonth(running.to)}"
                        op.needsCheck -> "не отмечено — день прошёл"
                        else -> "план"
                    },
                    if (op.needsCheck) semantic.warning else colors.onSurface,
                )
                if (running != null) {
                    InfoRow("Бюджет", running.whole.format())
                    if (running.spent > Money.ZERO) InfoRow("Потрачено", running.spent.format())
                    if (running.partial) InfoRow("После сверки", running.planned.format())
                }
                who?.let { InfoRow("Внесено", it) }
                if (rule != null) {
                    // ТЗ 5.3: «Регулярная: каждое 10-е» и переход к правилу. Шрифт крупнее обычного — «К правилу» строкой ниже,
                    // иначе расписание рвётся посреди даты («10.01.20 / 27»).
                    if (largeFont() || LocalDensity.current.fontScale > 1.1f) {
                        InfoRow("Регулярная", Words.schedule(rule))
                        PenButton(onClick = { onOpenRule(rule) }) { Text("К правилу") }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { InfoRow("Регулярная", Words.schedule(rule)) }
                            PenButton(onClick = { onOpenRule(rule) }) { Text("К правилу") }
                        }
                    }
                }
                if (rule?.reserve == true) InfoRow("Запас", "не потратили — исчезнет после этого дня")
                op.plannedAmount?.takeIf { it != op.amount }?.let { InfoRow("По плану", it.format(withKopecks = true)) }
                op.purchaseId?.let { id -> budget.purchases.firstOrNull { it.id == id } }?.let { p ->
                    InfoRow("Покупка", "${p.title} · «План» → «Покупки»")
                }
            }
        }
        // Корректировка счёта (ТЗ 4.6): сумма из банка, правка и удаление.
        val adjustment = if (op.source == OperationSource.ADJUSTMENT) budget.adjustments.firstOrNull { it.id == op.sourceId } else null
        if (adjustment != null) {
            val check = CheckNote.parse(adjustment.note)
            if (check != null) {
                InfoRow("На картах", check.total.format(withKopecks = true))
                if (check.cards.size > 1) check.cards.forEach { InfoRow(it.name, it.net.format(withKopecks = true)) }
                InfoRow("По записям", (check.total - op.effect).format(withKopecks = true))
            } else {
                InfoRow("В банке на конец дня", adjustment.actual.format(withKopecks = true))
                forecast.calculatedOn(adjustment.date)?.let { InfoRow("По расчёту", it.format(withKopecks = true)) }
            }
            ButtonPair(
                { m ->
                    OutlineButton(onClick = { onOpenAdjustment(adjustment) }, contentPadding = TightButton, modifier = m) {
                        Text(if (check != null) "Сверить заново" else "Изменить")
                    }
                },
                { m ->
                    OutlineButton(
                        onClick = { done("Сверка удалена", op.date) { deleteAdjustment(adjustment.id) } },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.critical),
                        contentPadding = TightButton, modifier = m,
                    ) { Text("Удалить") }
                },
            )
        }

        if (editable) {
            if (op.categoryId != null && !op.isRule) {
                PenButton(onClick = { pickingCategory = true }) { Text("Сменить статью") }
            }
            WriteField(
                value = draft.note ?: op.note,
                onValueChange = { v -> editor.updateCard { it.copy(note = v) } },
                label = { Text("Заметка") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Строка заметки уже даёт черту — вторую линию перед кнопками не рисуем.
            if (running != null) {
                RestQuestion(
                    op, running.started,
                    onSpent = { done("Потратили", op.date) { doneOn(op, minOf(forecast.today, running.to)) } },
                    onLeft = { done("Не потратили", op.date) { closeRest(op) } },
                )
                PenButton(onClick = { ask = Ask.DELETE }, colors = InkButtons.danger()) { Text("Удалить") }
                return@Column
            }
            ButtonPair(
                { m ->
                    if (op.status == OpStatus.FACT) {
                        InkButton(onClick = { done("Вернули в план", op.date) { setStatus(op, OpStatus.PLAN) } }, contentPadding = TightButton, modifier = m) {
                            Text("В план")
                        }
                    } else {
                        InkButton(onClick = { if (op.isEarlyDone(forecast.today)) ask = Ask.EARLY else done("Прошло", op.date) { setStatus(op, OpStatus.FACT) } }, contentPadding = TightButton, modifier = m) {
                            Text("Прошло")
                        }
                    }
                },
                { m -> OutlineButton(onClick = { pickingDate = true }, contentPadding = TightButton, modifier = m) { Text("Перенести") } },
            )
            ButtonPair(
                { m ->
                    if (op.status == OpStatus.SKIPPED) {
                        OutlineButton(onClick = { done("Вернули в план", op.date) { setStatus(op, OpStatus.PLAN) } }, contentPadding = TightButton, modifier = m) {
                            Text("Вернуть")
                        }
                    } else {
                        OutlineButton(onClick = { done("Пропущено", op.date) { setStatus(op, OpStatus.SKIPPED) } }, contentPadding = TightButton, modifier = m) {
                            Text("Пропустить")
                        }
                    }
                },
                { m ->
                    OutlineButton(
                        onClick = { if (op.isRule) ask = Ask.DELETE else done("Удалено", op.date) { delete(op) } },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.critical),
                        contentPadding = TightButton, modifier = m,
                    ) { Text("Удалить") }
                },
            )
        }
    }

    if (pickingDate) {
        PickDateDialog(
            initial = op.date,
            first = minOf(forecast.startDate, op.date),
            last = forecast.horizonEnd,
            confirmText = "Перенести",
            onPick = { date ->
                pickingDate = false
                if (date == op.date) return@PickDateDialog
                if (op.isRule && budget.canMoveFrom(op, date)) {
                    moveTo = date.toEpochDays().toLong()
                    ask = Ask.MOVE
                } else {
                    done("Перенесено на ${Words.short(date)}", minOf(op.date, date)) { move(op, date) }
                }
            },
            onDismiss = { pickingDate = false },
        )
    }

    if (pickingCategory) {
        CategoryPickerDialog(
            budget = budget,
            kind = op.kind ?: SectionKind.EXPENSE,
            onPick = { root, sub ->
                pickingCategory = false
                done("Статья изменена", null) { setCategory(op, sub ?: root) }
            },
            onDismiss = { pickingCategory = false },
        )
    }

    when (ask) {
        Ask.AMOUNT -> {
            val amount = draft.amount?.let { AmountInput.parse(it) }?.let { if (op.amount.isNegative) -it else it }
            // Оба варианта последствия — до выбора (ТЗ 5.3: «до сохранения видно последствие»).
            val variants by produceState<String?>(null, amount, forecast) {
                value = if (amount == null) null else withContext(Dispatchers.Default) {
                    val one = forecast.consequence(budget.setAmount(op, amount), op.date).text()
                    val all = forecast.consequence(budget.setAmountFrom(op, amount), op.date).text()
                    "Только этот раз: $one\n\nЭтот и все следующие: $all"
                }
            }
            ScopeDialog(
                title = "Новая сумма ${amount?.format() ?: ""}",
                text = listOfNotNull(rule?.let { "Регулярная: ${Words.schedule(it)}" }, variants).joinToString("\n\n"),
                thisText = "Только этот раз",
                allText = "Этот и все следующие",
                onThis = { ask = null; if (amount != null) done("Сумма изменена", op.date) { setAmount(op, amount) } },
                onAll = { ask = null; if (amount != null) done("Сумма изменена с ${Words.short(op.date)}", op.date) { setAmountFrom(op, amount) } },
                onDismiss = { ask = null },
            )
        }
        Ask.MOVE -> {
            val date = moveTo?.let { LocalDate.fromEpochDays(it.toInt()) }
            ScopeDialog(
                title = "Перенести на ${date?.let { Words.dayMonth(it) } ?: ""}",
                text = rule?.let { "Регулярная: ${Words.schedule(it)}" },
                thisText = "Только этот раз",
                allText = "Этот и все следующие",
                onThis = { ask = null; if (date != null) done("Перенесено на ${Words.short(date)}", minOf(op.date, date)) { move(op, date) } },
                onAll = { ask = null; if (date != null) done("Перенесены все следующие", minOf(op.date, date)) { moveFrom(op, date) } },
                onDismiss = { ask = null },
            )
        }
        Ask.DELETE -> ScopeDialog(
            title = "Удалить «${label.title}»?",
            text = "Прошлые разы останутся в истории.",
            thisText = "Только этот раз",
            allText = "Этот и все следующие",
            onThis = { ask = null; done("Удалено", op.date) { setStatus(op, OpStatus.SKIPPED) } },
            onAll = { ask = null; done("Регулярная удалена с ${Words.short(op.date)}", op.date) { delete(op) } },
            onDismiss = { ask = null },
        )
        Ask.EARLY -> EarlyDoneDialog(
            op, budget, forecast.today,
            onDone = { label, at, build -> ask = null; done(label, at, build) },
            onDismiss = { ask = null },
        )
        null -> Unit
    }
}

/** Остаток бюджета: ушёл без записей или деньги целы. Бюджет закрывают этим ответом, а не «прошло». */
@Composable
private fun RestQuestion(op: Operation, started: Boolean, onSpent: () -> Unit, onLeft: () -> Unit) {
    val rest = op.amount.format(withKopecks = op.amount.kopecks % 100 != 0L)
    Text(
        if (started) "Остальные $rest потратили?" else "$rest потратили?",
        style = MaterialTheme.typography.titleMedium,
        color = LocalNotebook.current.text,
    )
    ButtonPair(
        { m -> InkButton(onClick = onSpent, contentPadding = TightButton, modifier = m) { Text("Потратили") } },
        { m -> OutlineButton(onClick = onLeft, contentPadding = TightButton, modifier = m) { Text("Не потратили") } },
    )
}

@Composable
private fun InfoRow(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    // Крупный шрифт в телефоне: подпись над значением, иначе «Регулярная» рвётся по слогам.
    if (largeFont()) {
        Column(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = color)
        }
        return
    }
    // Подписи — столбиком одной ширины: значения начинаются ровно, и у строки с «К правилу» тоже.
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alignByBaseline().width(InfoLabelWidth).padding(end = 12.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyLarge, color = color, fontWeight = FontWeight.Normal, modifier = Modifier.alignByBaseline().weight(1f))
    }
}

private val InfoLabelWidth = 112.dp
