package com.akenory.planovo.ui.plan

import com.akenory.planovo.core.Money
import com.akenory.planovo.ui.components.PlanovoIcons
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.PlanRule
import com.akenory.planovo.core.calc.plan
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.schedule.lastNominalDate
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.ScreenTitle
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Spread
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.NameAndValue
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.titleLines
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import androidx.compose.foundation.layout.Box

/**
 * Вкладка «План» (ТЗ 5.4, ТЗ дизайна 7): «Регулярные» — по разделам с «≈ в месяц»; «Покупки» — с ответом
 * «можно с даты». Открытая регулярная — редактор: на узком экране вместо списка, на развёрнутом Fold —
 * на правой странице разворота; там же — открытая покупка (на узком она в шторке).
 * [purchases] — открыты «Покупки» (выбор помнит экран выше: от него зависит кнопка «+»).
 */
@Composable
fun PlanScreen(
    forecast: Forecast,
    wide: Boolean,
    draft: RuleDraft?,
    editor: Editor,
    purchases: Boolean = false,
    onPurchases: (Boolean) -> Unit = {},
    purchaseDraft: PurchaseDraft? = null,
) {
    val onOpen: (Rule) -> Unit = { editor.openRule(it, forecast.budget) }
    val list: @Composable () -> Unit = {
        PlanList(
            forecast, editor, onOpen,
            selectedRule = if (wide) draft?.ruleId else null,
            selectedPurchase = if (wide) purchaseDraft?.id else null,
            purchases = purchases,
            onPurchases = onPurchases,
        )
    }
    when {
        wide -> Spread(
            left = list,
            right = {
                when {
                    purchases && purchaseDraft != null -> PurchasePage(purchaseDraft, forecast, editor)
                    !purchases && draft != null -> RuleEditor(draft, forecast, editor)
                    purchases -> EmptyPage("Выберите покупку — она откроется здесь. Новая — кнопка «+».")
                    else -> EmptyPage("Выберите регулярную — здесь откроется редактор. Новая — кнопка «+».")
                }
            },
        )
        !purchases && draft != null -> RuleEditor(draft, forecast, editor)
        else -> list()
    }
}

/** Пустая правая страница разворота: подсказка от руки карандашом. */
@Composable
private fun EmptyPage(text: String) {
    PaperColumn {
        Text(
            text,
            style = HandText.note.hand(),
            color = LocalNotebook.current.pencil,
            modifier = Modifier.sheetText().padding(top = 72.dp),
        )
    }
}

@Composable
private fun PlanList(
    forecast: Forecast,
    editor: Editor,
    onOpen: (Rule) -> Unit,
    selectedRule: Long?,
    selectedPurchase: Long?,
    purchases: Boolean,
    onPurchases: (Boolean) -> Unit,
) {
    PaperColumn(maxWidth = 720.dp) {
        ScreenTitle("План")
        ChoiceRow(Modifier.sheetText().padding(top = 4.dp, bottom = 8.dp).widthIn(max = 360.dp).fillMaxWidth()) {
            ChoiceWord(selected = !purchases, onClick = { onPurchases(false) }) { Text("Регулярные") }
            ChoiceWord(selected = purchases, onClick = { onPurchases(true) }) { Text("Покупки") }
        }
        if (purchases) {
            PurchasesContent(forecast, editor, selectedPurchase)
        } else {
            RulesContent(forecast, editor, onOpen, selectedRule)
        }
        Spacer(Modifier.height(88.dp)) // под кнопкой «+»
    }
}

/** «Регулярные»: разделы плитками с «≈ в месяц», «Завершённые» — ссылкой. */
@Composable
private fun RulesContent(forecast: Forecast, editor: Editor, onOpen: (Rule) -> Unit, selectedId: Long?) {
    val budget = forecast.budget
    val today = forecast.today
    val n = LocalNotebook.current
    var showFinished by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(setOf<Long>()) }
    val plan = remember(budget, today) { budget.plan(today) }

    Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (plan.isEmpty) {
            // ТЗ 6: «Никаких тупиков» — пустой экран говорит, что сделать.
            Text("Пока нет регулярных — добавьте зарплату.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 12.dp))
            InkButton(onClick = { editor.openNewRule(today, income = true) }) { Text("Добавить зарплату") }
        }
        // «Графит»: сверху — итог месяца одной цифрой; разделы — плитки «название · N · ≈ в месяц», статьи — по касанию.
        val active = plan.sections.filter { it.rules.isNotEmpty() }
        if (active.isNotEmpty()) {
            val income = active.filter { it.section.kind == SectionKind.INCOME }.fold(Money.ZERO) { a, x -> a + x.monthly }
            val expense = active.filter { it.section.kind != SectionKind.INCOME }.fold(Money.ZERO) { a, x -> a + x.monthly }
            val rest = income - expense
            Sticky(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text("Остаётся в месяц", style = MaterialTheme.typography.titleSmall, color = n.pencil)
                Amount(rest, MoneyText.hero, color = if (rest < Money.ZERO) LocalSemanticColors.current.warning else n.text, showPlus = true)
                Text("приход ${moneyText(income)} · расход ${moneyText(expense)}", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            }
        }
        active.forEach { s ->
            val income = s.section.kind == SectionKind.INCOME
            val key = s.section.id
            val open = key in expanded || s.rules.any { it.rule.id == selectedId }
            Sticky(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(onClickLabel = if (open) "свернуть" else "показать статьи", role = Role.Button) {
                            expanded = if (key in expanded) expanded - key else expanded + key
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val sum: @Composable () -> Unit = {
                        Amount(
                            if (income) s.monthly else -s.monthly,
                            MoneyText.list,
                            color = if (income) LocalSemanticColors.current.good else n.text,
                            showPlus = income,
                        )
                    }
                    NameAndValue(Modifier.weight(1f), value = sum) {
                        Column {
                            Text(s.section.name, style = MaterialTheme.typography.titleMedium, color = n.text, modifier = Modifier.semantics { heading() })
                            Text(
                                "${s.rules.size} ${Words.plural(s.rules.size, "статья", "статьи", "статей")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = n.pencil,
                            )
                        }
                    }
                    Icon(
                        PlanovoIcons.Chevron,
                        contentDescription = null,
                        tint = n.pencil,
                        modifier = Modifier.padding(start = 8.dp).size(20.dp).rotate(if (open) 90f else 0f),
                    )
                }
                if (open) {
                    s.rules.forEach { r ->
                        RuleRow(budget, r, income, selected = r.rule.id == selectedId) { onOpen(r.rule) }
                    }
                }
            }
        }
        if (plan.finished.isNotEmpty()) {
            PenButton(onClick = { showFinished = !showFinished }, modifier = Modifier.padding(top = 8.dp)) {
                Text((if (showFinished) "Скрыть завершённые" else "Завершённые") + " (${plan.finished.size})")
            }
            if (showFinished) {
                plan.finished.forEach { r ->
                    RuleRow(budget, r, budget.kindOf(r.rule.categoryId) == SectionKind.INCOME, selected = r.rule.id == selectedId) { onOpen(r.rule) }
                }
            }
        }
    }
}

/**
 * Строка регулярной на бумаге: значок статьи, название и расписание карандашом, сумма; «≈ в мес» — когда
 * за раз и за месяц выходит по-разному. Открытая на Fold — цветом выделения. От 150 % сумма — под названием.
 */
@Composable
private fun RuleRow(budget: Budget, r: PlanRule, income: Boolean, selected: Boolean, onClick: () -> Unit) {
    val rule = r.rule
    val n = LocalNotebook.current
    val category = budget.category(rule.categoryId)
    val title = rule.title.ifBlank { category.name }
    // Одна строка под названием — как часто; остальное — в редакторе регулярной.
    val details = buildList {
        add(Words.schedule(rule))
        if (rule.reserve) add("запас")
        if (r.upcoming) add("с ${Words.date(rule.start)}")
        if (r.finished) rule.lastNominalDate()?.let { add("последний ${Words.date(it)}") }
    }.joinToString(" · ")
    val large = largeFont()
    val perMonth = rule.schedule !is Schedule.MonthlyOnDay && rule.schedule != Schedule.LastDayOfMonth
    val amount: @Composable (Modifier) -> Unit = { m ->
        Column(m, horizontalAlignment = Alignment.End) {
            Amount(
                if (income) rule.amount else -rule.amount,
                MoneyText.list,
                color = if (income && !r.finished) LocalSemanticColors.current.good else if (r.finished) n.pencil else n.text,
                showPlus = income,
            )
            if (perMonth && !large) Text("≈ ${moneyText(r.monthly)} в мес", style = MoneyText.caption, color = n.pencil)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.background(n.highlight, RoundedCornerShape(16.dp)) else Modifier)
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CategoryBadge(budget, rule.categoryId, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (r.finished) n.pencil else n.text,
                maxLines = titleLines(),
                overflow = TextOverflow.Ellipsis,
            )
            Text(details, style = MaterialTheme.typography.bodySmall, color = n.pencil, maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis)
            if (large) amount(Modifier.align(Alignment.End))
        }
        if (!large) amount(Modifier)
    }
}
