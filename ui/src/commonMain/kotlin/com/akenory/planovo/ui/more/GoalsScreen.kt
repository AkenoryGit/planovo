@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.edit.setOwnCushion
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.DebtPlan
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Goals
import com.akenory.planovo.core.calc.LevelState
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.purchaseList
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.saveDebt
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.components.Amount
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.LocalHideAmounts
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.MarkerProgress
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PaperSheet
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.components.paper
import com.akenory.planovo.ui.components.rememberPaper
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.components.spokenMoney
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.plan.answerText
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.datetime.LocalDate

/**
 * «Ещё» → «Цели» (0.12): к какой ступени лестницы идём и когда её возьмём, долги по плану (каждый — когда
 * закроется), подушка, копилки из «Покупок» и вся лестница семьи. Долги вписываются из статей кредитов:
 * остаток по банку один раз, дальше он считается по платежам плана. [onOpenPurchase] — покупка в «Плане».
 */
@Composable
fun GoalsContent(
    forecast: Forecast,
    goals: Goals,
    cushionDraft: CushionDraft?,
    editor: Editor,
    onOpenPurchase: (Purchase) -> Unit = {},
    onOpenPurchases: () -> Unit = {},
) {
    Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(8.dp)) { NowBlock(goals) }
    DebtsBlock(forecast, goals, editor)
    CushionBlock(goals, cushionDraft, editor)
    PotsBlock(forecast, onOpenPurchase, onOpenPurchases)
    LadderBlock(goals)
}

/** Верх страницы: ступень, к которой идём, и главное число — дата уровня 2 или сколько в подушке. */
@Composable
private fun NowBlock(goals: Goals) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    if (!goals.started) {
        Text(
            "Впишите остатки кредитов и сколько в подушке — Planovo посчитает, когда закроется последний потребкредит, " +
                "и покажет путь по лестнице уровней. Ниже — кредиты из ваших статей: касание — вписать остаток.",
            style = MaterialTheme.typography.bodyLarge,
        )
        return
    }
    val level = goals.current
    val title = LEVEL_TITLES.getOrNull(level - 1)?.first
    Text(
        if (title != null) "Идём к уровню $level" else "Уровни 1–3 взяты",
        style = MaterialTheme.typography.bodyMedium,
        color = n.pencil,
    )
    if (title != null) Text(title, style = HandText.section.hand(), color = n.text, modifier = Modifier.semantics { heading() })
    when (level) {
        2 -> {
            val date = goals.levelTwo
            if (date != null && goals.levelTwoComplete) {
                Text("Последний потребкредит закроется ${Words.inMonth(date.yearMonth)}", style = MaterialTheme.typography.titleMedium, color = semantic.good)
            }
            Progress(
                label = "Осталось",
                left = goals.loansLeft,
                total = goals.loansStart,
                fraction = goals.loansProgress,
                color = semantic.good,
                done = "погашено",
            )
            LoanWarnings(goals)
        }
        1, 3 -> {
            Progress(
                label = "В подушке",
                left = goals.cushion.amount,
                total = goals.cushionTarget,
                fraction = fraction(goals.cushion.amount, goals.cushionTarget),
                color = semantic.good,
                done = "собрано",
                showLeftOf = true,
            )
            if (level == 1 && goals.levelTwo != null) {
                Text("Потребкредиты по плану закроются ${Words.inMonth(goals.levelTwo!!.yearMonth)}", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            }
        }
        else -> Text(
            "Дальше — копилки на море и развитие и капитал: их Planovo пока не меряет. Ипотеки и подушка — ниже.",
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

private fun fraction(have: Money, target: Money): Float =
    if (target <= Money.ZERO) 1f else (have.kopecks.toDouble() / target.kopecks).toFloat().coerceIn(0f, 1f)

/**
 * Сумма и полоса: «Осталось 1 434 700 ₽ из 1 600 000 ₽», под ней — сколько пройдено процентами.
 * [showLeftOf] — подушка: «из 550 000 ₽» — это цель, а не начало пути.
 */
@Composable
private fun Progress(label: String, left: Money, total: Money, fraction: Float, color: Color, done: String, showLeftOf: Boolean = false) {
    val n = LocalNotebook.current
    val percent = (fraction * 100).toInt()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.align(Alignment.CenterVertically))
        Amount(left, MoneyText.big, modifier = Modifier.align(Alignment.CenterVertically))
        // «из …» — у долгов, только когда уже что-то погашено (иначе «1 356 900 из 1 356 900»); у подушки — цель.
        if (total > Money.ZERO && (showLeftOf || total != left)) {
            val spokenTotal = "из ${spokenMoney(total)}"
            Text(
                "из ${moneyText(total)}",
                style = MaterialTheme.typography.bodyMedium,
                color = n.pencil,
                modifier = Modifier.align(Alignment.CenterVertically).semantics { contentDescription = spokenTotal },
            )
        }
    }
    MarkerProgress(fraction, color, "$done $percent процентов", Modifier.padding(top = 2.dp))
    Text(
        if (showLeftOf) "$done $percent % · до цели ${moneyText(maxOf(Money.ZERO, total - left))}" else "$done $percent %",
        style = MaterialTheme.typography.bodySmall,
        color = n.pencil,
    )
}

/** Что мешает назвать дату уровня 2: не вписаны остатки, план не закрывает кредит, лишние платежи. */
@Composable
private fun LoanWarnings(goals: Goals) {
    val semantic = LocalSemanticColors.current
    val notes = buildList {
        val missing = goals.loanSuggestions
        if (missing.isNotEmpty()) {
            add("Впишите остатки: ${missing.joinToString(", ") { "«${it.category.name}»" }} — тогда дата будет точной.")
        }
        goals.loans.filter { !it.closed && it.payoff == null }.forEach { p ->
            val last = p.lastPayment
            add(
                if (last == null) "«${p.name}»: платежей впереди нет — внесите регулярную или разовые в этой статье."
                else "«${p.name}»: после последнего платежа (${Words.date(last)}) останется ${p.leftAfterPlan.format()} — продлите регулярную или внесите досрочку.",
            )
        }
    }
    notes.forEach { text ->
        Sticky(Modifier.fillMaxWidth(), border = semantic.warning) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ——— Долги ———

@Composable
private fun DebtsBlock(forecast: Forecast, goals: Goals, editor: Editor) {
    val budget = forecast.budget
    val n = LocalNotebook.current
    Column(Modifier.sheetText()) {
        SectionTitle("Долги")
        Text(
            "Остаток вписывается один раз — по банку. Дальше Planovo считает его сам по платежам статьи: " +
                "регулярным и разовым (досрочку вносите разовой в статье кредита). Раз в пару месяцев — сверяйте.",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
        val groups = listOf(
            DebtKind.LOAN to "Потребкредиты — к уровню 2",
            DebtKind.CARD to "Кредитки — к уровню 2",
            DebtKind.MORTGAGE to "Ипотеки — к уровню 7",
            DebtKind.FAMILY to "Родным",
        )
        for ((kind, title) in groups) {
            val plans = goals.debts.filter { it.debt.kind == kind }
            val suggestions = goals.suggestions.filter { it.kind == kind }
            if (plans.isEmpty() && suggestions.isEmpty()) continue
            Text(title, style = MaterialTheme.typography.titleSmall, color = n.ink, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() })
            plans.filter { !it.closed }.forEach { DebtRow(budget, it, goals.today) { editor.openDebt(budget, it.debt.categoryId) } }
            suggestions.forEach { s ->
                SuggestionRow(budget, s.category.id, s.category.name, s.next?.let { "платёж ${moneyText(it.amount)} · ${Words.short(it.date)}" }) {
                    editor.openDebt(budget, s.category.id)
                }
            }
            plans.filter { it.closed }.forEach { DebtRow(budget, it, goals.today) { editor.openDebt(budget, it.debt.categoryId) } }
        }
        if (goals.debts.isEmpty() && goals.suggestions.isEmpty()) {
            Text(
                "Кредитов в статьях не нашлось. Платежи по кредитам — в разделе «Кредиты и ипотеки»: тогда они появятся здесь.",
                style = MaterialTheme.typography.bodyMedium,
                color = n.pencil,
            )
        }
    }
}

/** Долг: название, ставка и когда закроется; справа — остаток; ниже — полоса «погашено с первой сверки». */
@Composable
private fun DebtRow(budget: Budget, plan: DebtPlan, today: LocalDate, onClick: () -> Unit) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val large = largeFont()
    val closed = plan.closed
    val (status, color) = debtStatus(plan, today)
    val amount: @Composable (Modifier) -> Unit = { m ->
        Amount(plan.now, MoneyText.list, modifier = m, color = if (closed) n.pencil else n.text)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = if (closed) "открыть" else "сверить с банком", onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CategoryBadge(budget, plan.debt.categoryId, size = 32.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    plan.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (closed) n.pencil else n.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(status, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.Medium)
                val details = listOfNotNull(
                    plan.debt.rate?.let { "${DebtDraft.rateText(it)} %" } ?: "без процентов",
                    "сверено ${Words.short(plan.debt.date)}".takeIf { !closed },
                )
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = n.pencil)
                if (large) amount(Modifier.align(Alignment.End))
            }
            if (!large) amount(Modifier)
        }
        if (!closed) MarkerProgress(plan.progress, semantic.good, "погашено ${(plan.progress * 100).toInt()} процентов", Modifier.padding(start = 42.dp))
        if (!closed && plan.extra.isNotEmpty()) {
            val one = plan.extra.size == 1
            Text(
                "В плане после закрытия ещё ${Words.payments(plan.extra.size)} на ${moneyText(Money(plan.extra.sumOf { it.amount.kopecks }))} — " +
                    "${if (one) "уберите его" else "уберите их"} из регулярной или пустите в досрочку следующего долга",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.warning,
                modifier = Modifier.padding(start = 42.dp),
            )
        }
    }
}

/** «закроется в декабре 2027» — зелёной ручкой; не закрывается планом — оранжевой; закрыт — карандашом. */
@Composable
private fun debtStatus(plan: DebtPlan, today: LocalDate): Pair<String, Color> {
    val semantic = LocalSemanticColors.current
    val pencil = LocalNotebook.current.pencil
    val payoff = plan.payoff
    return when {
        plan.closed -> "закрыт ${payoff?.let { Words.date(it) } ?: ""}".trim() to pencil
        payoff == null -> "план не закрывает: останется ${moneyText(plan.leftAfterPlan)}" to semantic.warning
        payoff.yearMonth == today.yearMonth -> "закроется в этом месяце" to semantic.good
        else -> "закроется ${Words.inMonth(payoff.yearMonth)}" to semantic.good
    }
}

/** Статья-кредит без остатка: «впишите остаток» чернилами, подчёркнуто. */
@Composable
private fun SuggestionRow(budget: Budget, categoryId: Long, name: String, next: String?, onClick: () -> Unit) {
    val n = LocalNotebook.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "вписать остаток", onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CategoryBadge(budget, categoryId, size = 32.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "впишите остаток",
                style = MaterialTheme.typography.labelLarge.copy(textDecoration = TextDecoration.Underline),
                color = n.ink,
            )
            next?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = n.pencil) }
        }
    }
}

// ——— Подушка ———

@Composable
private fun CushionBlock(goals: Goals, draft: CushionDraft?, editor: Editor) {
    val n = LocalNotebook.current
    val d = draft ?: CushionDraft.of(goals)
    Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Подушка")
        Text(
            "Конверт и вклады на чёрный день — вне счёта Planovo, на прогноз не влияют. Ступени: ${moneyText(goals.norms.one)} — " +
                "уровень 1, ${moneyText(goals.norms.threeFirst)} и ${moneyText(goals.norms.three)} — уровень 3" +
                if (goals.norms.own) " (свои суммы)." else " (от трат: полмесяца, 3 и 6 месяцев).",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
        val date = goals.cushion.date
        if (date != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Amount(goals.cushion.amount, MoneyText.big, modifier = Modifier.align(Alignment.CenterVertically))
                Text("на ${Words.dayMonth(date, withYear = date.year != goals.today.year)}", style = MaterialTheme.typography.bodyMedium, color = n.pencil, modifier = Modifier.align(Alignment.CenterVertically))
            }
            val target = goals.cushionTarget
            MarkerProgress(fraction(goals.cushion.amount, target), LocalSemanticColors.current.good, "до ${spokenMoney(target)} собрано ${(fraction(goals.cushion.amount, target) * 100).toInt()} процентов")
            Text(
                if (goals.cushion.amount >= goals.norms.three) "Все ступени подушки взяты"
                else "до ${moneyText(target)} — ещё ${moneyText(target - goals.cushion.amount)}",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
        }
        val error = d.error
        WriteField(
            value = d.amount,
            onValueChange = { v -> editor.editCushionDraft(d) { it.copy(amount = v) } },
            label = { Text("Сколько в подушке сейчас") },
            suffix = { Text("₽") },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        val changed = d.money != null && (d.money != goals.cushion.amount || date == null)
        if (draft != null || date == null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                InkButton(onClick = editor::saveCushion, enabled = changed && draft != null, modifier = Modifier.height(48.dp)) { Text("Сохранить") }
                if (draft != null) PenButton(onClick = editor::closeCushion) { Text("Как было") }
            }
        }
        OwnNorms(goals, editor)
    }
}

/**
 * Свои суммы подушки (этап 20): первая ступень и «на 6 месяцев». Ниже расчёта от трат не действуют —
 * так ранги честные и у друзей. Пусто — считать от трат.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OwnNorms(goals: Goals, editor: Editor) {
    val n = LocalNotebook.current
    val norms = goals.norms
    var open by rememberSaveable { mutableStateOf(false) }
    var one by rememberSaveable { mutableStateOf("") }
    var three by rememberSaveable { mutableStateOf("") }
    if (!open) {
        PenButton(onClick = {
            one = if (norms.own) com.akenory.planovo.core.text.AmountInput.of(norms.one) else ""
            three = if (norms.own) com.akenory.planovo.core.text.AmountInput.of(norms.three) else ""
            open = true
        }) { Text(if (norms.own) "Свои суммы подушки" else "Задать свои суммы подушки") }
        return
    }
    Text(
        "По тратам: ${moneyText(norms.calcOne)} и ${moneyText(norms.calcThree)}. Свои суммы — не меньше, иначе действует расчёт.",
        style = MaterialTheme.typography.bodySmall,
        color = n.pencil,
    )
    val oneMoney = com.akenory.planovo.core.text.AmountInput.parse(one)
    val threeMoney = com.akenory.planovo.core.text.AmountInput.parse(three)
    WriteField(
        value = one,
        onValueChange = { one = it },
        label = { Text("Подушка — уровень 1") },
        suffix = { Text("₽") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
    WriteField(
        value = three,
        onValueChange = { three = it },
        label = { Text("Подушка на 6 месяцев — уровень 3") },
        suffix = { Text("₽") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        InkButton(
            onClick = {
                editor.apply("Свои суммы подушки", null) { setOwnCushion(oneMoney, threeMoney) }
                open = false
            },
            modifier = Modifier.height(48.dp),
        ) { Text("Сохранить") }
        PenButton(onClick = {
            editor.apply("Подушка — от трат", null) { setOwnCushion(null, null) }
            open = false
        }) { Text("Считать от трат") }
    }
}

// ——— Копилки ———

@Composable
private fun PotsBlock(forecast: Forecast, onOpenPurchase: (Purchase) -> Unit, onOpenPurchases: () -> Unit) {
    val n = LocalNotebook.current
    val list = remember(forecast) { forecast.purchaseList() }
    Column(Modifier.sheetText()) {
        SectionTitle("Копилки")
        if (list.active.isEmpty()) {
            Text(
                "Цели со сроком — резину, отпуск, школу — заведите покупками «В плане» на их даты: прогноз заранее " +
                    "держит под них деньги, а здесь видно, хватает ли.",
                style = MaterialTheme.typography.bodyMedium,
                color = n.pencil,
            )
        }
        list.active.forEach { item ->
            val p = item.purchase
            val (text, color) = answerText(item.answer, forecast.today)
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = { onOpenPurchase(p) }).heightIn(min = 56.dp).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(p.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.Medium)
                }
                Amount(p.amount, MoneyText.list)
            }
        }
        PenButton(onClick = onOpenPurchases, modifier = Modifier.padding(top = 4.dp)) {
            Text(if (list.active.isEmpty()) "Завести в «Покупках»" else "Все покупки")
        }
    }
}

// ——— Лестница ———

@Composable
private fun LadderBlock(goals: Goals) {
    val hide = LocalHideAmounts.current
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Column(Modifier.sheetText()) {
        SectionTitle("Лестница")
        Text("Ступени семьи — из плана «Финансы». Первые три Planovo отмечает сам.", style = MaterialTheme.typography.bodySmall, color = n.pencil)
    }
    LEVEL_TITLES.forEachIndexed { i, (title, goal) ->
        val number = i + 1
        val state = goals.levels.getOrElse(i) { LevelState.LATER }
        val mark = when (state) {
            LevelState.DONE -> "взят"
            LevelState.NOW -> "идём сейчас"
            LevelState.LATER -> null
        }
        val extra = if (number == 7 && goals.mortgages.isNotEmpty()) mortgageLine(goals) { if (hide) "•••" else it.formatBrief() } else null
        val markColor = if (state == LevelState.DONE) semantic.good else n.ink
        MarginRow(
            note = "$number",
            color = if (state == LevelState.LATER) n.pencil else markColor,
            modifier = Modifier
                .padding(vertical = 2.dp)
                .then(if (state == LevelState.NOW) Modifier.background(n.highlight, RoundedCornerShape(4.dp)) else Modifier)
                .clearAndSetSemantics {
                    contentDescription = listOfNotNull("Уровень $number", title, goal, mark, extra).joinToString(". ")
                },
        ) {
            Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = if (state == LevelState.LATER) n.text else n.ink)
                    mark?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = markColor, modifier = Modifier.align(Alignment.CenterVertically)) }
                }
                Text(goal, style = MaterialTheme.typography.bodySmall, color = n.pencil)
                extra?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = n.text) }
            }
        }
    }
}

/** «ипотеки по графику — до 2055 · осталось 8,54 млн». */
private fun mortgageLine(goals: Goals, money: (Money) -> String): String {
    val open = goals.mortgages.filter { !it.closed }
    if (open.isEmpty()) return "ипотеки закрыты"
    val left = Money(open.sumOf { it.now.kopecks })
    val end = open.mapNotNull { it.payoff ?: it.lastPayment }.maxOrNull()
    return listOfNotNull(end?.let { "по графику — до ${it.year}" }, "осталось ${money(left)}").joinToString(" · ")
}

// ——— Шторка долга ———

/** Шторка долга: остаток по банку, дата, ставка, вид и что покажет расчёт — до сохранения. */
@Composable
fun DebtSheet(draft: DebtDraft, forecast: Forecast, editor: Editor) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperSheet(onDismissRequest = editor::closeDebt, sheetState = sheet) {
        DebtEditorContent(draft, forecast, editor)
    }
}

@Composable
fun DebtEditorContent(draft: DebtDraft, forecast: Forecast, editor: Editor) {
    val budget = forecast.budget
    val today = forecast.today
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    val category = budget.categories.firstOrNull { it.id == draft.categoryId } ?: return
    val edit: ((DebtDraft) -> DebtDraft) -> Unit = editor::editDebtDraft
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().paper(rememberPaper(scroll)).verticalScroll(scroll).padding(bottom = 24.dp)) {
        MarginRow(modifier = Modifier.padding(top = 4.dp)) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(category.name, style = MaterialTheme.typography.titleLarge, color = n.ink, modifier = Modifier.semantics { heading() })
                Text(if (draft.existing) "Сверка с банком" else "Остаток долга", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            }
        }
        Column(Modifier.sheetText(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val balanceError = draft.balanceError
            WriteField(
                value = draft.balance,
                onValueChange = { v -> edit { it.copy(balance = v) } },
                label = { Text("Остаток по банку") },
                suffix = { Text("₽") },
                isError = balanceError != null,
                supportingText = { Text(balanceError ?: "сумма для полного погашения — в приложении банка; 0 — закрыт") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("На конец дня", style = MaterialTheme.typography.bodyLarge)
                    Text("платежи этого дня уже учтены в остатке", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                }
                PenButton(onClick = { pickingDate = true }) { Text(Words.date(draft.date)) }
            }
            val rateError = draft.rateError
            WriteField(
                value = draft.rate,
                onValueChange = { v -> edit { it.copy(rate = v) } },
                label = { Text("Ставка, % годовых") },
                suffix = { Text("%") },
                isError = rateError != null,
                supportingText = { Text(rateError ?: "пусто — без процентов (рассрочка, долг родным)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Что это", style = MaterialTheme.typography.labelLarge, color = n.pencil)
            ChoiceRow(Modifier.fillMaxWidth()) {
                listOf(DebtKind.LOAN to "Кредит", DebtKind.CARD to "Кредитка", DebtKind.MORTGAGE to "Ипотека", DebtKind.FAMILY to "Родным").forEach { (kind, title) ->
                    ChoiceWord(selected = draft.kind == kind, onClick = { edit { it.copy(kind = kind) } }) { Text(title) }
                }
            }
            Text(
                when (draft.kind) {
                    DebtKind.LOAN -> "Кредиты и рассрочки: когда закроется последний — уровень 2."
                    DebtKind.CARD -> "Кредитка: остаток по банку, без графика платежей. Закрыта — шаг к уровню 2."
                    DebtKind.MORTGAGE -> "Ипотека к уровню 2 не относится — платим по графику."
                    DebtKind.FAMILY -> "Долги родным — отдельно, после уровня 2."
                },
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )

            // Что покажет расчёт — до сохранения.
            val balance = draft.balanceMoney
            if (balance != null && draft.rateError == null) {
                val plan = remember(forecast, draft) {
                    runCatching {
                        val b = budget.apply(budget.saveDebt(draft.categoryId, balance, draft.date, draft.rateValue, draft.kind))
                        b.goals(today).debts.firstOrNull { it.debt.categoryId == draft.categoryId }
                    }.getOrNull()
                }
                if (plan != null) {
                    val payoff = plan.payoff
                    val (text, color) = when {
                        plan.closed -> "Долг закрыт — на «Целях» он будет среди закрытых." to semantic.good
                        payoff == null && plan.lastPayment == null -> "Платежей по статье «${category.name}» впереди нет — внесите регулярную, тогда посчитаю." to semantic.warning
                        payoff == null -> "Платежей в плане не хватает: после последнего (${Words.date(plan.lastPayment!!)}) останется ${moneyText(plan.leftAfterPlan)}." to semantic.warning
                        else -> "Закроется ${Words.inMonth(payoff.yearMonth)}" +
                            (if (plan.interest > Money.ZERO) " · проценты по плану ≈ ${moneyText(plan.interest.roundToRuble())}" else "") + "." to semantic.good
                    }
                    Sticky(Modifier.fillMaxWidth(), border = color) {
                        Text(text, style = MaterialTheme.typography.bodyLarge, color = color, fontWeight = FontWeight.Medium)
                    }
                }
            }
            InkButton(onClick = editor::saveDebtDraft, enabled = draft.isValid, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Сохранить") }
            if (draft.existing) {
                OutlineButton(
                    onClick = editor::removeDebt,
                    colors = InkButtons.outline(semantic.critical),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Убрать из «Целей»") }
            }
            Text(
                "Дальше остаток считается сам — по платежам статьи «${category.name}»: регулярным и разовым. " +
                    "Досрочку вносите разовой в этой статье; банк уменьшил платёж — поправьте регулярную «с даты».",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
        }
    }
    if (pickingDate) {
        PickDateDialog(
            initial = draft.date,
            first = today.plusDays(-366 * 3),
            last = today,
            confirmText = "Выбрать",
            onPick = { d ->
                pickingDate = false
                edit { it.copy(date = d) }
            },
            onDismiss = { pickingDate = false },
        )
    }
}
