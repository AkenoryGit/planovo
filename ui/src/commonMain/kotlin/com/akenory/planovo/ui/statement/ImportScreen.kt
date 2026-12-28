package com.akenory.planovo.ui.statement

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.nameOf
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.statement.ImportAnswer
import com.akenory.planovo.core.statement.ImportCard
import com.akenory.planovo.core.statement.ImportGroup
import com.akenory.planovo.core.statement.ImportItem
import com.akenory.planovo.core.statement.ImportPlace
import com.akenory.planovo.core.statement.ImportQuestion
import com.akenory.planovo.core.statement.Reconcile
import com.akenory.planovo.core.sumOfMoney
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.ActionChip
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.MoreLink
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.SelectMark
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.edit.CategoryChip
import com.akenory.planovo.ui.edit.CategoryPickerDialog
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText

/** Сколько мест с известной статьёй показываем сразу; остальные — «и ещё N». */
private const val FIRST_NEW = 6

/** Сколько вопросов на экране сразу: остальные можно закрыть одним «не помню». */
private const val FIRST_QUESTIONS = 5

/** Сколько частых статей предлагаем под вопросом. */
private const val SUGGESTED = 4

/**
 * «Разбор выписки» (доска «Разбор выписки», этапы 16.4 и 25): что прочитали и сошлось ли, четыре счётчика, вопросы —
 * по одному на место, крупные первыми; остальные закрывает одно «не помню». Ниже — места, статья которых известна
 * (касание — выбрать другую), остальное свёрнуто; внизу — «Внести 52 траты и отметить 4» одной правкой.
 * Заголовок страницы рисует [com.akenory.planovo.ui.ScrollPage].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportContent(
    ui: ImportUi,
    budget: Budget,
    onPickFile: () -> Unit,
    onAnswer: (List<Int>, ImportAnswer?) -> Unit,
    onOwn: (List<Int>) -> Unit,
    onCommit: () -> Unit,
    onDrop: () -> Unit,
    /** Остальное в бюджетах закрытых выпиской дней не потратили. */
    onCloseRest: (Boolean) -> Unit = {},
    /** Частые статьи расходов — одним касанием под вопросом. */
    frequent: List<Category> = emptyList(),
) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val review = ui.review
    var pickFor by remember { mutableStateOf<Pick?>(null) }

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
            Text("Читаю выписку…", style = MaterialTheme.typography.bodySmall, color = n.pencil, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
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

    // Счётчики: чего нет, того и не показываем.
    val counts = listOf(
        review.newCount to "новые",
        review.planCount to "по плану",
        review.recordedCount + review.repeatedCount to "уже есть",
        review.ownCount to "свои",
    ).filter { (value, _) -> value > 0 }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        counts.chunked(if (largeFont()) 2 else 4).forEach { row ->
            // Плитки одной высоты, даже если «по плану» заняло две строки.
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (value, word) ->
                    Sticky(Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) {}) {
                        Text(
                            value.toString(),
                            style = MoneyText.list,
                            color = if (word == "новые" || word == "по плану") n.ink else n.pencil,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                        Text(
                            word,
                            style = MaterialTheme.typography.bodySmall,
                            color = n.pencil,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                }
            }
        }
    }

    // Нужен ваш ответ: по одному вопросу на место.
    val (open, answered) = remember(review, ui.answers) {
        val unanswered = review.unanswered(ui.answers)
        unanswered to review.cards(ui.answers).filter { it !in unanswered }
    }
    if (open.isNotEmpty()) {
        var all by rememberSaveable { mutableStateOf(false) }
        val shown = if (all || open.size <= FIRST_QUESTIONS + 1) open else open.take(FIRST_QUESTIONS)
        SectionTitle("Нужен ваш ответ · ${open.size}")
        shown.forEach { card ->
            QuestionCard(
                card,
                review.statements[card.items.first().statement].name,
                budget,
                frequent,
                onAnswer = { onAnswer(card.ids, it) },
                onOwn = { onOwn(card.ids) },
                onPick = { pickFor = Pick(card.ids, if (card.isExpense) SectionKind.EXPENSE else SectionKind.INCOME) },
            )
        }
        val rest = open.drop(shown.size)
        if (rest.isNotEmpty()) {
            Column(Modifier.fillMaxWidth()) {
                val unknown = rest.filter { it.canForget }
                if (unknown.isNotEmpty()) {
                    OutlineButton(
                        onClick = { onAnswer(unknown.flatMap { it.ids }, ImportAnswer.Forgot) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) { Text("Остальные ${unknown.size} на ${moneyText(unknown.sumOfMoney { it.total })} — не помню") }
                }
                MoreLink("показать все ${open.size}", { all = true })
            }
        }
    }
    if (answered.isNotEmpty()) Answered(answered, ui.answers, budget, onReset = { onAnswer(it.ids, null) })

    // Места, статью которых уже знаем.
    val places = remember(review, ui.answers) { review.places(ui.answers) }
    if (places.isNotEmpty()) {
        var all by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            SectionTitle("Новые траты · ${places.sumOf { it.items.size }}")
            (if (all) places else places.take(FIRST_NEW)).forEach { place ->
                PlaceRow(place, budget, onPick = { pickFor = Pick(place.ids, SectionKind.EXPENSE.takeIf { place.items.first().isExpense } ?: SectionKind.INCOME) })
            }
            if (!all && places.size > FIRST_NEW) MoreLink("и ещё ${places.size - FIRST_NEW} →", { all = true })
        }
    }

    // Остальное — свёрнуто.
    FoldedGroup("По плану, отметить «прошло»", review.group(ImportGroup.PLAN), budget, showOperation = true)
    FoldedGroup("Уже записаны", review.group(ImportGroup.RECORDED), budget)
    FoldedGroup("Есть и в другой выписке, считаем один раз", review.group(ImportGroup.REPEATED), budget)
    FoldedGroup("Переводы между своими", review.group(ImportGroup.OWN), budget)
    FoldedGroup("Возвраты учтены в покупках", review.group(ImportGroup.MERGED), budget)

    // Дни, которые выписка закрывает целиком: чего в ней нет, того не тратили.
    val left = remember(review, ui.answers) { review.leftInBudgets(ui.answers) }
    if (left > Money.ZERO) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = ui.closeRest, role = Role.Checkbox, onValueChange = onCloseRest)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SelectMark(ui.closeRest)
            Column(Modifier.weight(1f)) {
                Text("Остальные ${moneyText(left)} из бюджетов не потратили", style = MaterialTheme.typography.bodyLarge)
                Text("За эти дни выписка полная. Тратили наличными — снимите галочку.", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            }
        }
    }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (open.isNotEmpty()) {
            Text(
                "Без ответа — ${open.size}: ${Words.plural(open.size, "подождёт", "подождут", "подождут")} на главной.",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
        }
        InkButton(onClick = onCommit, enabled = !ui.saving, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(review.buttonText(ui.answers))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            PenButton(onClick = onPickFile) { Text("Добавить выписку") }
            PenButton(onClick = onDrop) { Text("Убрать разбор") }
        }
    }

    pickFor?.let { pick ->
        CategoryPickerDialog(
            budget,
            pick.kind,
            onPick = { root, sub ->
                onAnswer(pick.ids, ImportAnswer.Spend(sub ?: root))
                pickFor = null
            },
            onDismiss = { pickFor = null },
        )
    }
}

/** Строки, для которых выбирают статью. */
private class Pick(val ids: List<Int>, val kind: SectionKind)

/** Трата, про которую можно честно сказать «не помню»: сумма останется верной, а в отчётах — отдельной строкой. */
private val ImportCard.canForget: Boolean
    get() = isExpense && (question == ImportQuestion.PLACE || question == ImportQuestion.CASH || question == ImportQuestion.PERSON)

/** Название вопроса: место, человек или «Снятие наличных». */
private val ImportCard.title: String get() = if (question == ImportQuestion.CASH) "Снятие наличных" else items.first().merchant

/** «18 декабря» или «3 раза, 4–18 декабря». */
private fun List<ImportItem>.whenText(): String {
    val from = minOf { it.line.date }
    val to = maxOf { it.line.date }
    return if (size == 1) Words.dayMonth(from) else "$size ${Words.plural(size, "раз", "раза", "раз")}, ${Words.period(from, to)}"
}

/** Сумма строки со знаком: расход — минусом. */
private fun ImportItem.signed(): Money = if (isExpense) -amount else amount

/** Вопрос про одно место: сколько и когда там платили, ниже — ответы одним касанием. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(
    card: ImportCard,
    bank: String,
    budget: Budget,
    frequent: List<Category>,
    onAnswer: (ImportAnswer) -> Unit,
    onOwn: () -> Unit,
    onPick: () -> Unit,
) {
    val n = LocalNotebook.current
    val item = card.items.first()
    val transfer = Reconcile.isTransfer(item.line.text)
    // Из плана на ту же сумму — первой подсказкой, дальше частые.
    val suggested = remember(card, frequent) {
        (listOfNotNull(item.hint?.categoryId?.let { budget.category(it) }) + frequent).distinctBy { it.id }.take(SUGGESTED)
    }
    // Шрифт от 150 %: сумма — под названием, иначе магазин рвётся посреди слова.
    val large = largeFont()
    val sum: @Composable (Modifier) -> Unit = { m -> Amount(if (card.isExpense) -card.total else card.total, MoneyText.list, m, color = n.text) }
    Sticky(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(card.title, style = MaterialTheme.typography.titleMedium, color = n.text, maxLines = titleLines(), overflow = TextOverflow.Ellipsis)
                Text("$bank · ${card.items.whenText()}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                if (large) sum(Modifier.align(Alignment.End))
            }
            if (!large) sum(Modifier)
        }
        val op = card.operation
        val record = op?.let { "«${budget.nameOf(it)}» — ${moneyText(it.amount)}, ${Words.dayMonth(it.date)}" }
        Text(
            when (card.question) {
                ImportQuestion.PLACE -> "Какая это статья?"
                ImportQuestion.CASH -> "На что ушли эти деньги?"
                ImportQuestion.PERSON -> "Кому и за что? «Мой счёт» запомню для следующих выписок."
                ImportQuestion.INCOME -> "Что это за поступление?"
                ImportQuestion.PLAN -> "Это из плана: $record?"
                ImportQuestion.SAME -> "Похоже, уже записано: $record. Это оно?"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = n.text,
            modifier = Modifier.padding(top = 4.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (card.question) {
                ImportQuestion.PLACE, ImportQuestion.CASH -> {
                    suggested.forEach { c -> CategoryChip(budget, c, selected = false) { onAnswer(ImportAnswer.Spend(c.id)) } }
                    Answer(if (suggested.isEmpty()) "Выбрать статью…" else "Другая…", onPick)
                    Answer("Не помню") { onAnswer(ImportAnswer.Forgot) }
                    if (card.question == ImportQuestion.CASH) Answer("Не трата") { onAnswer(ImportAnswer.Skip) }
                }
                ImportQuestion.PERSON -> {
                    Answer("Мой счёт", onOwn)
                    Answer("Трата…", onPick)
                    Answer("Не помню") { onAnswer(ImportAnswer.Forgot) }
                    Answer("Не трата") { onAnswer(ImportAnswer.Skip) }
                }
                ImportQuestion.INCOME -> {
                    Answer("Доход…", onPick)
                    if (transfer) Answer("Мой счёт", onOwn)
                    Answer("Не учитывать") { onAnswer(ImportAnswer.Skip) }
                }
                ImportQuestion.PLAN -> {
                    Answer("Да") { onAnswer(ImportAnswer.Same()) }
                    // Статью места знаем — «нет» её и поставит; не знаем — спросим.
                    Answer("Нет, другое") { item.categoryId?.let { onAnswer(ImportAnswer.Spend(it)) } ?: onPick() }
                    if (transfer) Answer("Мой счёт", onOwn)
                }
                ImportQuestion.SAME -> {
                    Answer("Да") { onAnswer(if (item.operation != null) ImportAnswer.Same() else ImportAnswer.Same(card.categoryId)) }
                    Answer("Нет, другая трата") {
                        (card.categoryId ?: item.categoryId ?: op?.categoryId)?.let { onAnswer(ImportAnswer.Spend(it, another = true)) } ?: onPick()
                    }
                }
            }
        }
    }
}

@Composable
private fun Answer(text: String, onClick: () -> Unit) = ActionChip(onClick = onClick) { Text(text) }

/** Отвеченное — свёрнуто, чтобы не мешать следующим вопросам; «Изменить» возвращает вопрос. */
@Composable
private fun Answered(cards: List<ImportCard>, answers: Map<Int, ImportAnswer>, budget: Budget, onReset: (ImportCard) -> Unit) {
    val n = LocalNotebook.current
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        FoldTitle("Отвечено", cards.size, open) { open = !open }
        if (open) {
            cards.forEach { card ->
                val all = card.items.mapNotNull { answers[it.id] }
                val category = all.firstNotNullOfOrNull { (it as? ImportAnswer.Spend)?.categoryId ?: (it as? ImportAnswer.Same)?.categoryId }
                val text = when {
                    category != null -> budget.category(category).name
                    all.any { it is ImportAnswer.Same } -> if (card.question == ImportQuestion.PLAN) "по плану" else "уже записано"
                    ImportAnswer.Forgot in all -> "не помню"
                    card.isExpense -> "не трата"
                    else -> "не учитываем"
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(card.title, style = MaterialTheme.typography.bodyLarge, maxLines = titleLines(), overflow = TextOverflow.Ellipsis)
                        Text("$text · ${moneyText(card.total)}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                    }
                    PenButton(onClick = { onReset(card) }) { Text("Изменить") }
                }
            }
        }
    }
}

/** Место, статью которого знаем: сколько раз и на сколько; касание — другая статья, сразу для всех покупок там. */
@Composable
private fun PlaceRow(place: ImportPlace, budget: Budget, onPick: () -> Unit) {
    val n = LocalNotebook.current
    val item = place.items.first()
    val category = budget.category(place.categoryId).name
    val times = place.items.size.takeIf { it > 1 }?.let { " · $it ${Words.plural(it, "раз", "раза", "раз")}" }.orEmpty()
    val refund = if (place.items.any { it.refund > Money.ZERO }) " · с учётом возврата" else ""
    val spoken = if (LocalHideAmounts.current) "сумма скрыта" else (if (item.isExpense) "минус " else "плюс ") + Spoken.money(place.total)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Выбрать другую статью", onClick = onPick)
            .semantics(mergeDescendants = true) { contentDescription = "${item.merchant}$times$refund, $spoken, статья $category" }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val large = largeFont()
        val sum: @Composable (Modifier) -> Unit = { m -> Amount(if (item.isExpense) -place.total else place.total, MoneyText.list, m, color = n.text) }
        CategoryBadge(budget, place.categoryId, size = 28.dp)
        Column(Modifier.weight(1f)) {
            Text(item.merchant, style = MaterialTheme.typography.bodyLarge, maxLines = titleLines(), overflow = TextOverflow.Ellipsis)
            Text("$category$times$refund ▾", style = MaterialTheme.typography.bodySmall, color = n.ink)
            if (large) sum(Modifier.align(Alignment.End))
        }
        if (!large) sum(Modifier)
    }
    HorizontalDivider(color = n.grid)
}

/** Заголовок свёрнутого списка. */
@Composable
private fun FoldTitle(title: String, count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = if (open) "Свернуть" else "Показать", onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Неразрывный пробел: число не остаётся одно на новой строке.
        Text("$title ·\u00A0$count", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(if (open) "▴" else "▾", color = LocalNotebook.current.pencil, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun FoldedGroup(title: String, items: List<ImportItem>, budget: Budget, showOperation: Boolean = false) {
    if (items.isEmpty()) return
    val n = LocalNotebook.current
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        FoldTitle(title, items.size, open) { open = !open }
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
