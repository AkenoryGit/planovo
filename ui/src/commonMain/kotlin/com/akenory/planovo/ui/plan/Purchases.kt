@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.PurchaseAnswer
import com.akenory.planovo.core.calc.PurchaseAvailability
import com.akenory.planovo.core.calc.PurchaseItem
import com.akenory.planovo.core.calc.answerFor
import com.akenory.planovo.core.calc.purchaseAvailability
import com.akenory.planovo.core.calc.purchaseList
import com.akenory.planovo.core.edit.buyPurchase
import com.akenory.planovo.core.edit.cancelPurchase
import com.akenory.planovo.core.edit.deletePurchase
import com.akenory.planovo.core.edit.planPurchase
import com.akenory.planovo.core.edit.wantPurchase
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.ButtonPair
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PaperSheet
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.TightButton
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.rememberStillPaper
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.edit.CategoryLine
import com.akenory.planovo.ui.edit.CategoryPickerDialog
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.datetime.LocalDate
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.akenory.planovo.ui.components.SaveLine
import com.akenory.planovo.ui.components.BackButton
import com.akenory.planovo.ui.components.LocalMarginRight

/**
 * «План» → «Покупки» (ТЗ 5.4, ТЗ дизайна 7): у каждой — приоритет словом цветным «маркером», ответ
 * «можно с даты» — зелёной ручкой, «не хватает» — оранжевой. По приоритету, затем по дате «можно с».
 * Купленные и отменённые — под ссылкой. [selectedId] — покупка, открытая на правой странице Fold.
 */
@Composable
fun PurchasesContent(forecast: Forecast, editor: Editor, selectedId: Long? = null) {
    val budget = forecast.budget
    val list = remember(forecast) { forecast.purchaseList() }
    var showDone by rememberSaveable { mutableStateOf(false) }
    val n = LocalNotebook.current

    Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (list.isEmpty) {
            // ТЗ 6: «Никаких тупиков» — пустой экран говорит, что сделать.
            Text(
                "Пока нет покупок. Добавьте, что хотите купить, — Planovo скажет, с какой даты на это хватит денег " +
                    "и остаток нигде не уйдёт ниже минимума.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            InkButton(onClick = { editor.openNewPurchase(budget) }) { Text("Добавить покупку") }
        }
        if (list.active.isNotEmpty()) {
            Text(
                "«Хочу» в расчёт не входят — каждая считается отдельно. «В плане» — уже в ленте и в остатке.",
                style = MaterialTheme.typography.bodyMedium,
                color = n.pencil,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            // «Графит»: каждая покупка — плиткой: ответ «можно с …» виден сразу.
            list.active.forEach { item ->
                Sticky(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    PurchaseRow(budget, item, forecast.today, selected = item.purchase.id == selectedId) { editor.openPurchase(item.purchase) }
                }
            }
        }
        if (list.done.isNotEmpty()) {
            PenButton(onClick = { showDone = !showDone }, modifier = Modifier.padding(top = 8.dp)) {
                Text((if (showDone) "Скрыть купленные и отменённые" else "Купленные и отменённые") + " (${list.done.size})")
            }
            if (showDone) {
                list.done.forEach { item ->
                    PurchaseRow(budget, item, forecast.today, selected = item.purchase.id == selectedId) { editor.openPurchase(item.purchase) }
                }
            }
        }
    }
}

@Composable
private fun PurchaseRow(budget: Budget, item: PurchaseItem, today: LocalDate, selected: Boolean, onClick: () -> Unit) {
    val p = item.purchase
    val n = LocalNotebook.current
    val inactive = p.status == PurchaseStatus.BOUGHT || p.status == PurchaseStatus.CANCELLED
    val large = largeFont()
    val amount: @Composable (Modifier) -> Unit = { m ->
        Amount(-p.amount, MoneyText.list, modifier = m, color = if (inactive) n.pencil else n.text)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.background(n.highlight, RoundedCornerShape(16.dp)) else Modifier)
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CategoryBadge(budget, p.categoryId, size = 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Метка приоритета — рядом с названием, а если не влезает (длинное название, крупный шрифт) — строкой ниже.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    p.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (inactive) n.pencil else n.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                if (!inactive) Box(Modifier.align(Alignment.CenterVertically)) { PriorityLabel(p.priority) }
            }
            // Ответ — своей строкой, зелёной или оранжевой ручкой: ради него список и открывают.
            // Рукописный шрифт — не для сумм, поэтому обычный, но цветом.
            val (text, color) = answerText(item.answer, today)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.Medium)
            if (large) amount(Modifier.align(Alignment.End))
        }
        if (!large) amount(Modifier)
    }
}

/** Приоритет словом на цветной «таблетке» (без красного — он только для «ниже лимитов»). */
@Composable
fun PriorityLabel(priority: Int) {
    val palette = LocalSemanticColors.current.categories
    val color = when (priority) {
        1 -> palette[0]
        2 -> palette[1]
        3 -> palette[2]
        else -> palette[6]
    }
    val shape = RoundedCornerShape(50)
    Text(
        priorityTitle(priority),
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.16f), shape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** «можно с 15.08.2027», «в плане на 01.06 · хватает», «не хватает 59 000 ₽» (ТЗ 5.4). */
@Composable
internal fun answerText(a: PurchaseAnswer, today: LocalDate): Pair<String, Color> {
    val semantic = LocalSemanticColors.current
    val muted = LocalNotebook.current.pencil
    return when (a) {
        is PurchaseAnswer.CanFrom ->
            (if (a.date <= today) "можно уже сейчас" else "можно с ${Words.date(a.date)}") to semantic.good
        is PurchaseAnswer.NotEnough -> "не хватает ${moneyText(a.shortfall)}" to semantic.warning
        is PurchaseAnswer.Planned ->
            if (a.enough) "в плане на ${dateText(a.date, today)} · хватает" to semantic.good
            else "в плане на ${dateText(a.date, today)} · не хватает ${moneyText(a.shortfall)}" to semantic.warning
        is PurchaseAnswer.Bought -> (a.date?.let { "куплено ${dateText(it, today)}" } ?: "куплено") to muted
        PurchaseAnswer.Cancelled -> "отменено" to muted
    }
}

private fun dateText(d: LocalDate, today: LocalDate): String = if (d.year == today.year) Words.short(d) else Words.date(d)

/** Шторка покупки (на узком экране): лист с полями, как «+». */
@Composable
fun PurchaseSheet(draft: PurchaseDraft, forecast: Forecast, editor: Editor) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperSheet(onDismissRequest = editor::closePurchase, sheetState = sheet) {
        PurchaseEditorContent(draft, forecast, editor)
    }
}

/** Покупка на правой странице разворота Fold (ТЗ дизайна 8): тот же лист, «назад» — на полях. */
@Composable
fun PurchasePage(draft: PurchaseDraft, forecast: Forecast, editor: Editor) {
    Box(Modifier.fillMaxSize().paper(rememberStillPaper())) {
        PurchaseEditorContent(draft, forecast, editor, onClose = editor::closePurchase)
    }
}

/** Какой календарь открыт в шторке покупки. */
private enum class PurchaseDate { DESIRED, PLAN }

/**
 * Покупка: поля — строки для записи, статья — строкой, приоритет — словами с овалом, ответ «можно с даты» —
 * листочек до сохранения, действия по статусу — кнопками парами. [onClose] — стрелка «назад» на полях (Fold).
 */
@Composable
fun PurchaseEditorContent(draft: PurchaseDraft, forecast: Forecast, editor: Editor, onClose: (() -> Unit)? = null) {
    val budget = forecast.budget
    val today = forecast.today
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val original = budget.purchases.firstOrNull { it.id == draft.id }
    val edit: ((PurchaseDraft) -> PurchaseDraft) -> Unit = editor::editPurchaseDraft
    var pickingCategory by rememberSaveable { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf<PurchaseDate?>(null) }
    val amountError = draft.amountError
    val scroll = rememberScrollState()

    // На странице Fold снизу — место под «+»: кнопка не закрывает «Удалить».
    Column(Modifier.fillMaxWidth().paper(rememberPaper(scroll)).verticalScroll(scroll).padding(bottom = if (onClose != null) 96.dp else 24.dp)) {
        // «Назад» — на полях; на правой странице разворота (поля справа) — перед заголовком.
        val backInline = onClose != null && LocalMarginRight.current
        MarginRow(
            modifier = Modifier.padding(top = 4.dp),
            margin = onClose?.takeIf { !backInline }?.let { close -> { BackButton(close) } },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (backInline) BackButton(onClose!!)
                Text(
                    if (original == null) "Новая покупка" else "Покупка",
                    style = MaterialTheme.typography.titleLarge,
                    color = n.text,
                    modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                )
            }
        }
        Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            WriteField(
                value = draft.title,
                onValueChange = { v -> edit { it.copy(title = v) } },
                label = { Text("Что купить") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            WriteField(
                value = draft.amount,
                onValueChange = { v -> edit { it.copy(amount = v) } },
                label = { Text("Сумма") },
                suffix = { Text("₽") },
                isError = amountError != null,
                supportingText = if (amountError != null) { { Text(amountError) } } else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            CategoryLine(budget, draft.categoryId, onClick = { pickingCategory = true })

            Text("Приоритет", style = MaterialTheme.typography.labelLarge, color = n.pencil, modifier = Modifier.padding(top = 4.dp))
            ChoiceRow(Modifier.fillMaxWidth()) {
                PRIORITIES.forEach { (p, title) ->
                    ChoiceWord(selected = draft.priority == p, onClick = { edit { it.copy(priority = p) } }) { Text(title) }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Хочу не раньше", style = MaterialTheme.typography.bodyLarge)
                    Text("необязательно", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                }
                PenButton(onClick = { pickingDate = PurchaseDate.DESIRED }) {
                    Text(draft.desiredDate?.let { Words.date(it) } ?: "Выбрать")
                }
                if (draft.desiredDate != null) {
                    PenButton(onClick = { edit { it.copy(desiredDate = null) } }, colors = InkButtons.pen(n.pencil)) { Text("Убрать") }
                }
            }

            WriteField(
                value = draft.note,
                onValueChange = { v -> edit { it.copy(note = v) } },
                label = { Text("Заметка") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Ответ до сохранения (ТЗ 3: «Можно с даты X: раньше остаток уйдёт ниже минимума») — листочек.
            val status = original?.status ?: PurchaseStatus.WANT
            val money = draft.money
            if (money != null) {
                val (text, color) = when (status) {
                    PurchaseStatus.WANT -> when (val a = remember(forecast, money, draft.desiredDate) { forecast.purchaseAvailability(money, draft.desiredDate) }) {
                        is PurchaseAvailability.From ->
                            (if (a.date <= today) "Можно уже сейчас — остаток нигде не опустится ниже минимума."
                            else "Можно с ${Words.date(a.date)}: раньше остаток уйдёт ниже минимума.") to semantic.good
                        is PurchaseAvailability.NotEnough -> "Не хватает до конца горизонта: ${moneyText(a.shortfall)}." to semantic.warning
                    }
                    else -> answerText(forecast.answerFor(original!!), today).let { (t, c) -> t.replaceFirstChar { it.uppercaseChar() } to c }
                }
                Sticky(Modifier.fillMaxWidth(), border = color) {
                    Text(text, style = MaterialTheme.typography.bodyLarge, color = color, fontWeight = FontWeight.Medium)
                }
            }

            // Что сохранится — прямо над «Сохранить»: при крупном шрифте название и сумма уже уехали вверх.
            val category = draft.categoryId
            if (money != null && category != null && draft.title.isNotBlank()) {
                SaveLine("${draft.title.trim()} · ${money.format(withKopecks = money.kopecks % 100 != 0L)}", leading = { CategoryBadge(budget, category, size = 24.dp) })
            }
            val changed = original == null || draft.toPurchase(original) != original
            InkButton(
                onClick = { if (changed) editor.savePurchase() else editor.closePurchase() },
                enabled = draft.isValid,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Сохранить") }

            if (original != null && draft.isValid) {
                val title = draft.title.trim()
                when (status) {
                    PurchaseStatus.WANT -> {
                        ButtonPair(
                            { m -> InkButton(onClick = { pickingDate = PurchaseDate.PLAN }, contentPadding = TightButton, modifier = m) { Text("В план на дату") } },
                            { m ->
                                OutlineButton(onClick = { editor.purchaseAction("Куплено: $title", today) { buyPurchase(it, today) } }, contentPadding = TightButton, modifier = m) {
                                    Text("Куплено")
                                }
                            },
                        )
                        OutlineButton(onClick = { editor.purchaseAction("Отменено: $title", null) { cancelPurchase(it) } }, modifier = Modifier.fillMaxWidth()) {
                            Text("Отменить покупку")
                        }
                    }
                    PurchaseStatus.PLANNED -> {
                        ButtonPair(
                            { m ->
                                InkButton(onClick = { editor.purchaseAction("Куплено: $title", today) { buyPurchase(it, today) } }, contentPadding = TightButton, modifier = m) {
                                    Text("Куплено")
                                }
                            },
                            { m -> OutlineButton(onClick = { pickingDate = PurchaseDate.PLAN }, contentPadding = TightButton, modifier = m) { Text("Перенести") } },
                        )
                        ButtonPair(
                            { m ->
                                OutlineButton(onClick = { editor.purchaseAction("Убрано из плана: $title", today) { wantPurchase(it) } }, contentPadding = TightButton, modifier = m) {
                                    Text("Из плана")
                                }
                            },
                            { m ->
                                OutlineButton(onClick = { editor.purchaseAction("Отменено: $title", today) { cancelPurchase(it) } }, contentPadding = TightButton, modifier = m) {
                                    Text("Не покупать")
                                }
                            },
                        )
                    }
                    PurchaseStatus.CANCELLED -> OutlineButton(
                        onClick = { editor.purchaseAction("Снова «Хочу»: $title", null) { wantPurchase(it) } },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Вернуть в «Хочу»") }
                    PurchaseStatus.BOUGHT -> Text(
                        "Куплено — операция в ленте. Сумму и дату правьте в её карточке.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = n.pencil,
                    )
                }
                OutlineButton(
                    onClick = { editor.purchaseAction("Покупка удалена", null) { deletePurchase(it) } },
                    colors = InkButtons.outline(semantic.critical),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (status == PurchaseStatus.BOUGHT) "Удалить из списка" else "Удалить") }
            }
        }
    }

    if (pickingCategory) {
        CategoryPickerDialog(
            budget = budget,
            kind = SectionKind.EXPENSE,
            onPick = { root, sub ->
                pickingCategory = false
                edit { it.copy(categoryId = sub ?: root) }
            },
            onDismiss = { pickingCategory = false },
        )
    }
    pickingDate?.let { which ->
        val suggested = when (which) {
            PurchaseDate.DESIRED -> draft.desiredDate ?: today
            PurchaseDate.PLAN -> planDateSuggestion(forecast, draft, original?.id)
        }
        PickDateDialog(
            initial = suggested,
            first = today,
            last = forecast.horizonEnd,
            confirmText = if (which == PurchaseDate.PLAN) "В план" else "Выбрать",
            onPick = { d ->
                pickingDate = null
                when (which) {
                    PurchaseDate.DESIRED -> edit { it.copy(desiredDate = d) }
                    PurchaseDate.PLAN -> editor.purchaseAction("В плане на ${Words.short(d)}: ${draft.title.trim()}", d) { planPurchase(it, d) }
                }
            },
            onDismiss = { pickingDate = null },
        )
    }
}

/** Дата для «В план»: запланированная — её дата, иначе «можно с» (если хватает), желаемая или сегодня. */
private fun planDateSuggestion(forecast: Forecast, draft: PurchaseDraft, id: Long?): LocalDate {
    val today = forecast.today
    forecast.budget.oneOffs.firstOrNull { it.purchaseId != null && it.purchaseId == id }?.let { return maxOf(it.date, today) }
    val money = draft.money ?: return draft.desiredDate ?: today
    return when (val a = forecast.purchaseAvailability(money, draft.desiredDate)) {
        is PurchaseAvailability.From -> a.date
        is PurchaseAvailability.NotEnough -> draft.desiredDate ?: today
    }.coerceIn(today, forecast.horizonEnd)
}

private fun LocalDate.coerceIn(min: LocalDate, max: LocalDate): LocalDate = if (this < min) min else if (this > max) max else this
