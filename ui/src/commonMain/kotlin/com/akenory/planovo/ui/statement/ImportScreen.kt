package com.akenory.planovo.ui.statement

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.ImportItem
import com.akenory.planovo.core.statement.ImportQuestion
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.edit.CategoryPickerDialog
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

/** Сколько новых трат показываем сразу; остальные — «и ещё N». */
private const val FIRST_NEW = 6

/**
 * «Разбор выписки» (доска «Разбор выписки», этап 16.4): что прочитали и сошлось ли, четыре счётчика, вопросы
 * («Нужен ваш ответ»), новые траты со статьёй (касание — выбрать другую), остальное свёрнуто; внизу —
 * «Внести 52 траты и отметить 4» одной правкой. Заголовок страницы рисует [com.akenory.planovo.ui.ScrollPage].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportContent(
    ui: ImportUi,
    budget: Budget,
    onPickFile: () -> Unit,
    onAnswer: (Int, ImportAnswer?) -> Unit,
    onOwn: (Int) -> Unit,
    onCommit: () -> Unit,
    onDrop: () -> Unit,
) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val review = ui.review
    var pickFor by remember { mutableStateOf<ImportItem?>(null) }

    // Что прочитали.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (ui.names.isNotEmpty()) {
            val count = ui.names.size
            Text(
                "$count ${Words.plural(count, "выписка", "выписки", "выписок")}: ${ui.names.joinToString(", ")}",
                style = MaterialTheme.typography.bodyMedium,
                color = n.pencil,
            )
        }
        if (review != null) {
            val ok = review.allChecked
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                if (ok) Icon(Icons.Filled.Check, contentDescription = null, tint = semantic.good, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    if (ok) "Прочитаны все ${review.lineCount} ${Words.plural(review.lineCount, "строка", "строки", "строк")} — итоги сошлись"
                    else "Прочитано строк: ${review.lineCount}. Итогов в выписке нет — проверьте глазами",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ok) semantic.good else semantic.warning,
                )
            }
        }
        if (ui.reading) {
            Text("Читаю выписку…", style = MaterialTheme.typography.bodyMedium, color = n.pencil, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        ui.error?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = semantic.critical, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }

    if (review == null) {
        if (!ui.reading) {
            Sticky(Modifier.fillMaxWidth()) {
                Text(
                    "Загрузите выписку банка — PDF, Excel или CSV. Можно сразу несколько выписок разных банков: " +
                        "тогда переводы между своими счетами не попадут в траты.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(8.dp))
                InkButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Выбрать файл") }
            }
        }
        if (ui.error != null || ui.names.isNotEmpty()) MoreLink("Закрыть разбор", onDrop)
        return
    }

    // Четыре счётчика.
    val counts = listOf(
        review.newCount to "новые",
        review.planCount to "по плану",
        review.recordedCount to "уже есть",
        review.ownCount to "свои",
    )
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = if (largeFont()) 2 else 4) {
        counts.forEachIndexed { i, (value, word) ->
            Sticky(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(
                    value.toString(),
                    style = MoneyText.list,
                    color = if (i < 2) n.ink else n.pencil,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Text(word, style = MaterialTheme.typography.bodySmall, color = n.pencil, modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }

    // Нужен ваш ответ.
    val questions = review.group(ImportGroup.QUESTION)
    if (questions.isNotEmpty()) {
        Sticky(Modifier.fillMaxWidth(), border = semantic.warning, fill = semantic.warningContainer) {
            Text(
                "Нужен ваш ответ · ${questions.size}",
                style = MaterialTheme.typography.titleSmall,
                color = semantic.warning,
                modifier = Modifier.semantics { heading() },
            )
            questions.forEachIndexed { i, q ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = n.grid)
                QuestionRow(
                    q,
                    review.statements[q.statement].name,
                    budget,
                    ui.answers[q.id],
                    onPick = { pickFor = q },
                    onSkip = { onAnswer(q.id, ImportAnswer.Skip) },
                    onOwn = { onOwn(q.id) },
                    onReset = { onAnswer(q.id, null) },
                )
            }
        }
    }

    // Новые траты.
    val fresh = review.group(ImportGroup.NEW)
    if (fresh.isNotEmpty()) {
        var all by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            SectionTitle("Новые траты · ${fresh.size}")
            (if (all) fresh else fresh.take(FIRST_NEW)).forEach { item ->
                val answer = ui.answers[item.id]
                val cat = (answer as? ImportAnswer.Spend)?.categoryId ?: item.categoryId.takeIf { answer == null }
                NewRow(item, budget, cat, skipped = answer == ImportAnswer.Skip, onPick = { pickFor = item })
            }
            if (!all && fresh.size > FIRST_NEW) MoreLink("и ещё ${fresh.size - FIRST_NEW} →", { all = true })
        }
    }

    // Остальное — свёрнуто.
    FoldedGroup("По плану, отметить «прошло»", review.group(ImportGroup.PLAN), budget, showOperation = true)
    FoldedGroup("Уже записаны", review.group(ImportGroup.RECORDED), budget)
    FoldedGroup("Переводы между своими", review.group(ImportGroup.OWN), budget)
    FoldedGroup("Возвраты учтены в покупках", review.group(ImportGroup.MERGED), budget)

    val left = review.unanswered(ui.answers)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (left.isNotEmpty()) {
            Text(
                "Без ответа — ${left.size}: их не внесём, пока не выберете статью",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
        }
        InkButton(onClick = onCommit, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(review.buttonText(ui.answers))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PenButton(onClick = onPickFile) { Text("Добавить выписку") }
            PenButton(onClick = onDrop) { Text("Убрать разбор") }
        }
    }

    pickFor?.let { item ->
        val kind = if (item.isExpense) SectionKind.EXPENSE else SectionKind.INCOME
        CategoryPickerDialog(
            budget,
            kind,
            onPick = { root, sub ->
                onAnswer(item.id, ImportAnswer.Spend(sub ?: root))
                pickFor = null
            },
            onDismiss = { pickFor = null },
        )
    }
}

/** Сумма строки со знаком: расход — минусом. */
private fun ImportItem.signed(): Money = if (isExpense) -amount else amount

@Composable
private fun spokenAmount(item: ImportItem): String =
    if (LocalHideAmounts.current) "сумма скрыта" else (if (item.isExpense) "минус " else "плюс ") + Spoken.money(item.amount)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionRow(
    q: ImportItem,
    bank: String,
    budget: Budget,
    answer: ImportAnswer?,
    onPick: () -> Unit,
    onSkip: () -> Unit,
    onOwn: () -> Unit,
    onReset: () -> Unit,
) {
    val n = LocalNotebook.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val title = when (q.question) {
            ImportQuestion.CASH -> "Снятие наличных"
            else -> q.merchant
        }
        val spoken = spokenAmount(q)
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                contentDescription = "$title, $bank, ${q.line.date.dayOfMonth} ${Words.monthGenitive(q.line.date.monthNumber)}, $spoken"
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = titleLines(), overflow = TextOverflow.Ellipsis)
                Text("$bank · ${q.line.date.dayOfMonth} ${Words.monthGenitive(q.line.date.monthNumber)}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            }
            Amount(q.signed(), MoneyText.list, color = n.text)
        }
        if (answer != null) {
            val text = when (answer) {
                is ImportAnswer.Spend -> "→ ${budget.category(answer.categoryId).name}"
                ImportAnswer.Skip -> if (q.question == ImportQuestion.PERSON) "Не трата" else "Не учитываем"
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = n.ink, modifier = Modifier.weight(1f))
                PenButton(onClick = onReset) { Text("Изменить") }
            }
        } else {
            Text(
                when (q.question) {
                    ImportQuestion.CASH -> "На что ушли эти деньги?"
                    ImportQuestion.PERSON -> "Кто это? «Мой счёт» запомню для следующих выписок."
                    else -> "Что это за поступление?"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (q.question) {
                    ImportQuestion.PERSON -> {
                        OutlineButton(onClick = onOwn) { Text("Мой счёт") }
                        OutlineButton(onClick = onPick) { Text("Трата → статья") }
                        PenButton(onClick = onSkip) { Text("Не трата") }
                    }
                    ImportQuestion.INCOME -> {
                        OutlineButton(onClick = onPick) { Text("Доход → статья") }
                        PenButton(onClick = onSkip) { Text("Не учитывать") }
                    }
                    else -> {
                        OutlineButton(onClick = onPick) { Text("Выбрать статью") }
                        PenButton(onClick = onSkip) { Text("Не трата") }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewRow(item: ImportItem, budget: Budget, categoryId: Long?, skipped: Boolean, onPick: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val catName = categoryId?.let { budget.category(it).name }
    val refund = if (item.refund > Money.ZERO) " · с учётом возврата" else ""
    val spoken = spokenAmount(item)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Выбрать статью", onClick = onPick)
            .semantics(mergeDescendants = true) {
                contentDescription = "${item.merchant}$refund, $spoken, " +
                    (catName?.let { "статья $it" } ?: "статья не выбрана")
            }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CategoryBadge(budget, categoryId, size = 28.dp)
        Column(Modifier.weight(1f)) {
            Text(item.merchant + refund, style = MaterialTheme.typography.bodyLarge, maxLines = titleLines(), overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    skipped -> "не вносим ▾"
                    catName != null -> "$catName ▾"
                    else -> "Выберите статью ▾"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (catName == null && !skipped) semantic.warning else n.ink,
            )
        }
        Amount(item.signed(), MoneyText.list, color = n.text)
    }
    HorizontalDivider(color = n.grid)
}

@Composable
private fun FoldedGroup(title: String, items: List<ImportItem>, budget: Budget, showOperation: Boolean = false) {
    if (items.isEmpty()) return
    val n = LocalNotebook.current
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(role = Role.Button, onClickLabel = if (open) "Свернуть" else "Показать", onClick = { open = !open }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$title · ${items.size}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(if (open) "▴" else "▾", color = n.pencil)
        }
        if (open) {
            items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 36.dp).semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val op = item.operation
                    val name = if (showOperation && op?.categoryId != null) op.title.ifEmpty { budget.category(op.categoryId!!).name } else item.merchant
                    Text(
                        "${item.line.date.dayOfMonth}.${item.line.date.monthNumber.toString().padStart(2, '0')}  $name",
                        style = MaterialTheme.typography.bodyMedium,
                        color = n.pencil,
                        maxLines = titleLines(),
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Amount(item.signed(), MoneyText.caption, color = n.pencil)
                }
            }
        }
    }
}
