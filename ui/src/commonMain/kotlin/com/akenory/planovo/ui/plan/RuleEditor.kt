@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.plan

import com.akenory.planovo.core.calc.looksLikeLoan
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import com.akenory.planovo.core.edit.setStatus
import kotlinx.datetime.minus
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.isUsedUp
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.RulePreview
import com.akenory.planovo.core.calc.preview
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.addRule
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.consequence
import com.akenory.planovo.core.edit.updateRule
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.WeekendShift
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.CategoryBadge
import com.akenory.planovo.ui.edit.CategoryPickerDialog
import com.akenory.planovo.ui.edit.Choice
import com.akenory.planovo.ui.edit.ChoiceDialog
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.edit.PickDateDialog
import com.akenory.planovo.ui.theme.LocalSemanticColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.MarginRow
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.WriteField
import androidx.compose.foundation.BorderStroke
import com.akenory.planovo.ui.components.ScreenTitle
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.marginDate
import com.akenory.planovo.ui.components.dayTitle
import com.akenory.planovo.ui.edit.CategoryLine
import com.akenory.planovo.ui.theme.MoneyText
import androidx.compose.foundation.layout.Spacer
import com.akenory.planovo.ui.components.SaveLine

private val MONTHS = listOf(
    "январь", "февраль", "март", "апрель", "май", "июнь",
    "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь",
)

/** Какой календарь открыт в редакторе. */
private enum class DatePick { START, END, APPLY_FROM, DELETE_FROM }

/**
 * Редактор регулярной (ТЗ 5.4): статья, название, сумма, расписание и его параметры, начало, конец,
 * последний платёж, сдвиг с выходных, заметка. Превью — 5 ближайших дат и сколько всего раз;
 * последствие для остатка и дна видно до сохранения. Ошибки — под полем, «Сохранить» неактивна.
 */
@Composable
fun RuleEditor(draft: RuleDraft, forecast: Forecast, editor: Editor) {
    val budget = forecast.budget
    val today = forecast.today
    val colors = MaterialTheme.colorScheme
    // Пустая новая форма не ругается: «Сумма больше нуля» — когда поле уже трогали
    // (у существующей — сразу, иначе непонятно, почему «Сохранить» неактивна).
    val errors = draft.errors.filterKeys { f ->
        when (f) {
            Field.CATEGORY -> false // «Сохранить» неактивна, пока статья не выбрана, — этого достаточно
            Field.AMOUNT -> draft.amount.isNotBlank() || draft.ruleId != null
            else -> true
        }
    }
    val isNew = draft.ruleId == null
    var pickingCategory by rememberSaveable { mutableStateOf(false) }
    var datePick by rememberSaveable { mutableStateOf<DatePick?>(null) }
    var askFrom by rememberSaveable { mutableStateOf(false) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    val edit: ((RuleDraft) -> RuleDraft) -> Unit = editor::editRuleDraft

    // Что получится при сохранении «с сегодня» — для превью, последствия и диалога «С какой даты».
    val rule = draft.toRule()
    val original = remember(budget, draft.ruleId) { draft.ruleId?.let { id -> budget.rules.firstOrNull { it.id == id } } }
    val fromToday = remember(rule, budget) {
        if (rule == null || original == null) null else runCatching { budget.updateRule(original, rule, today) }.getOrNull()
    }

    PaperColumn(maxWidth = 720.dp) {
        // Заголовок Caveat, «назад» — на полях, «Удалить» — красной ручкой (ТЗ дизайна 7).
        ScreenTitle(
            if (isNew) "Новая регулярная" else "Регулярная",
            onBack = editor::closeRule,
            actions = {
                if (!isNew) PenButton(onClick = { askDelete = true }, colors = InkButtons.danger()) { Text("Удалить") }
            },
        )
        Column(
            Modifier.sheetText().padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Этап 17, защита от дублей (п. 2): регулярная похожа на кредит, а кредита у статьи нет — подсказка.
            if (rule != null && budget.debts.none { it.categoryId == rule.categoryId } && budget.looksLikeLoan(rule)) {
                Text(
                    "Это кредит? Заведите его в «Путь» → «Кредиты» — посчитаем переплату и досрочку. Не обязательно: можно оставить просто платежом.",
                    style = MaterialTheme.typography.bodySmall,
                    color = com.akenory.planovo.ui.theme.LocalNotebook.current.pencil,
                )
            }
            ChoiceRow(Modifier.fillMaxWidth()) {
                ChoiceWord(
                    selected = !draft.income,
                    onClick = { if (draft.income) edit { it.copy(income = false, categoryId = null) } },
                ) { Text("Расход") }
                ChoiceWord(
                    selected = draft.income,
                    onClick = { if (!draft.income) edit { it.copy(income = true, categoryId = null) } },
                ) { Text("Доход") }
            }

            // Статья — строкой для записи: значок, название, раздел; «Выбрать» — подчёркнуто.
            CategoryLine(budget, draft.categoryId, onClick = { pickingCategory = true })
            errors[Field.CATEGORY]?.let { ErrorText(it) }

            WriteField(
                value = draft.title,
                onValueChange = { v -> edit { it.copy(title = v) } },
                label = { Text("Название — необязательно") },
                placeholder = { draft.categoryId?.let { Text(budget.category(it).name) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            MoneyField("Сумма за раз, ₽", draft.amount, errors[Field.AMOUNT]) { v -> edit { it.copy(amount = v) } }

            // Расписание (ТЗ 4.2)
            // Тип расписания и конец — словами, выбранное обведено овалом (ТЗ дизайна 7).
            Label("Расписание")
            ChoiceRow(Modifier.fillMaxWidth()) {
                ScheduleType.entries.forEach { t ->
                    ChoiceWord(selected = draft.type == t, onClick = { edit { it.copy(type = t) } }) { Text(t.title) }
                }
            }
            when (draft.type) {
                ScheduleType.MONTHLY -> NumberField(
                    "Число месяца", draft.day, errors[Field.DAY],
                    // Подсказка — только когда она про это число: 29–31 есть не в каждом месяце.
                    draft.day.toIntOrNull()?.takeIf { it in 29..31 }?.let { "В месяцах без $it-го — в последний день" },
                ) { v ->
                    edit { it.copy(day = v) }
                }
                ScheduleType.YEARLY -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.weight(1f)) { NumberField("Число", draft.day, errors[Field.DAY], null) { v -> edit { it.copy(day = v) } } }
                    MonthPicker(draft.month, Modifier.weight(1f)) { m -> edit { it.copy(month = m) } }
                }
                ScheduleType.WEEKLY -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Words.WEEKDAYS_SHORT.forEachIndexed { i, name ->
                            val day = i + 1
                            NoteChip(
                                selected = day in draft.weekdays,
                                onClick = { edit { it.copy(weekdays = if (day in it.weekdays) it.weekdays - day else it.weekdays + day) } },
                                label = { Text(name) },
                            )
                        }
                    }
                    errors[Field.WEEKDAYS]?.let { ErrorText(it) }
                }
                ScheduleType.EVERY_N -> NumberField("Каждые N дней", draft.everyN, errors[Field.EVERY_N], "Отсчёт — от даты начала") { v ->
                    edit { it.copy(everyN = v) }
                }
                ScheduleType.LAST_DAY, ScheduleType.DAILY -> Unit
            }

            // Начало и конец
            DateLine("Начало", Words.date(draft.start)) { datePick = DatePick.START }
            Label("Конец")
            ChoiceRow(Modifier.fillMaxWidth()) {
                EndType.entries.forEach { t ->
                    ChoiceWord(selected = draft.endType == t, onClick = { edit { it.copy(endType = t) } }) { Text(t.title) }
                }
            }
            when (draft.endType) {
                EndType.DATE -> {
                    DateLine("Последний раз не позже", draft.endDate?.let { Words.date(it) } ?: "Выбрать") { datePick = DatePick.END }
                    errors[Field.END_DATE]?.let { ErrorText(it) }
                }
                EndType.COUNT -> NumberField("Сколько раз всего, с начала", draft.count, errors[Field.COUNT], null) { v -> edit { it.copy(count = v) } }
                EndType.NEVER -> Unit
            }
            if (draft.endType != EndType.NEVER) {
                MoneyField("Последний раз другой суммой — необязательно", draft.lastAmount, errors[Field.LAST_AMOUNT], "Как последний платёж по кредиту") { v ->
                    edit { it.copy(lastAmount = v) }
                }
            }

            Label("Если дата выпала на выходной или праздник")
            ChoiceRow(Modifier.fillMaxWidth()) {
                listOf(WeekendShift.NONE to "Не сдвигать", WeekendShift.PREVIOUS_WORKDAY to "На пятницу", WeekendShift.NEXT_WORKDAY to "На понедельник").forEach { (s, t) ->
                    ChoiceWord(selected = draft.shift == s, onClick = { edit { it.copy(shift = s) } }) { Text(t) }
                }
            }

            if (!draft.income) ReserveRow(draft.reserve) { on -> edit { it.copy(reserve = on) } }

            WriteField(
                value = draft.note,
                onValueChange = { v -> edit { it.copy(note = v) } },
                label = { Text("Заметка") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Превью (ТЗ 5.4, ТЗ дизайна 7): ближайшие даты — списком, даты на полях; у существующей — как будет
        // после сохранения «с сегодня»: даты новой части, «всего раз» — как в поле.
        val p = if (rule == null) null else remember(rule, budget, fromToday) { previewAfterSave(budget, original, rule, fromToday, today) }
        if (rule != null && p != null) {
            Column(Modifier.sheetText().padding(top = 8.dp)) {
                Label("Ближайшие даты")
                if (p.next.isEmpty()) Text("впереди дат нет", style = MaterialTheme.typography.bodyLarge, color = LocalNotebook.current.pencil, modifier = Modifier.padding(vertical = 8.dp))
            }
            p.next.forEach { d ->
                MarginRow(note = marginDate(d), spoken = Words.dayMonth(d, withYear = d.year != today.year)) {
                    Text(
                        dayTitle(d, today) + if (d.year != today.year) ", ${d.year}" else "",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }
        }

        Column(
            Modifier.sheetText().padding(top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (rule != null) {
                // Последствие — до сохранения (ТЗ 5.4: «Дно: было → стало»), листочек.
                val consequence by produceState<String?>(null, rule, forecast, fromToday) {
                    value = withContext(Dispatchers.Default) {
                        runCatching {
                            val change = if (isNew) budget.addRule(rule) else fromToday ?: return@runCatching null
                            if (change.isEmpty) null else forecast.consequence(change, today).text()
                        }.getOrNull()
                    }
                }
                consequence?.let {
                    Sticky(Modifier.fillMaxWidth(), fill = LocalNotebook.current.highlight) {
                        Text((if (isNew) "" else "Если с сегодня: ") + it, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            // Что сохранится — прямо над «Сохранить»: статья, сумма, расписание, сколько раз.
            if (rule != null) {
                val name = rule.title.ifBlank { budget.categories.firstOrNull { it.id == rule.categoryId }?.name.orEmpty() }
                val withKopecks = rule.amount.kopecks % 100 != 0L
                val money = if (draft.income) rule.amount.format(withKopecks, showPlus = true) else (-rule.amount).format(withKopecks)
                val times = p?.total?.let { "всего ${Words.times(it)}" } ?: "без конца"
                SaveLine("$name · $money · ${Words.schedule(rule)} · $times", leading = { CategoryBadge(budget, rule.categoryId, size = 24.dp) })
            }
            InkButton(
                onClick = {
                    when {
                        isNew -> editor.saveRule(null)
                        rule != null && rule == original -> editor.closeRule() // ничего не поменяли
                        else -> askFrom = true
                    }
                },
                enabled = draft.isValid,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Сохранить") }

            // Удалённые «только этот раз», пропущенные и бюджеты, закрытые ответом «больше не тратили», в ленте не
            // видны (решение 04.12) — вернуть их можно здесь.
            val removed = remember(forecast, draft.ruleId) {
                val id = draft.ruleId
                if (id == null) emptyList() else forecast.operations.filter {
                    it.source == com.akenory.planovo.core.calc.OperationSource.RULE && it.sourceId == id &&
                        (it.status == com.akenory.planovo.core.model.OpStatus.SKIPPED || it.status == com.akenory.planovo.core.model.OpStatus.FACT && it.isUsedUp) &&
                        it.date >= today.minus(60, kotlinx.datetime.DateTimeUnit.DAY)
                }
            }
            if (removed.isNotEmpty()) {
                Label("Убранные разы")
                removed.forEach { op ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(removedDay(op, today), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        OutlineButton(onClick = {
                            editor.apply("Вернули ${Words.short(op.date)}", op.date) { setStatus(op, com.akenory.planovo.core.model.OpStatus.PLAN) }
                        }) { Text("Вернуть") }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (pickingCategory) {
        CategoryPickerDialog(
            budget = budget,
            kind = if (draft.income) SectionKind.INCOME else SectionKind.EXPENSE,
            onPick = { root, sub ->
                pickingCategory = false
                edit { it.copy(categoryId = sub ?: root) }
            },
            onDismiss = { pickingCategory = false },
        )
    }

    datePick?.let { pick ->
        val initial = when (pick) {
            DatePick.START -> draft.start
            DatePick.END -> draft.endDate ?: maxOf(draft.start, today)
            DatePick.APPLY_FROM, DatePick.DELETE_FROM -> today
        }
        PickDateDialog(
            initial = initial,
            first = minOf(draft.start, forecast.startDate, today).let { if (pick == DatePick.END) draft.start else it },
            last = maxOf(forecast.horizonEnd, draft.endDate ?: forecast.horizonEnd).let { if (pick == DatePick.END) LocalDate(it.year + 30, 12, 31) else it },
            confirmText = "Выбрать",
            onPick = { d ->
                datePick = null
                when (pick) {
                    DatePick.START -> edit { it.copy(start = d) }
                    DatePick.END -> edit { it.copy(endDate = d) }
                    DatePick.APPLY_FROM -> editor.saveRule(d)
                    DatePick.DELETE_FROM -> draft.ruleId?.let { editor.removeRule(it, d) }
                }
            },
            onDismiss = { datePick = null },
        )
    }

    if (askFrom) {
        // «С сегодня» ничего не даст: регулярная уже закончилась, а правка её не продлевает.
        val todayIdle = remember(fromToday, budget) { fromToday != null && budget.apply(fromToday) == budget }
        ChoiceDialog(
            title = "С какой даты применить?",
            text = "Прошлые разы не меняются, а отмеченные «прошло» сохраняют свои суммы. " +
                "Новое действует с первого раза не раньше выбранной даты.",
            choices = listOf(
                Choice(
                    "С сегодня, ${Words.dayMonth(today)}",
                    if (todayIdle) "ничего не изменит — регулярная уже закончилась" else "по умолчанию",
                ) { askFrom = false; editor.saveRule(today) },
                Choice("С выбранной даты…") { askFrom = false; datePick = DatePick.APPLY_FROM },
                Choice("Ко всем, включая прошлые", "меняется вся история этой регулярной") { askFrom = false; editor.saveRule(null) },
            ),
            onDismiss = { askFrom = false },
        )
    }
    if (askDelete) {
        val title = draft.title.ifBlank { draft.categoryId?.let { budget.category(it).name } ?: "регулярную" }
        ChoiceDialog(
            title = "Удалить «$title»?",
            text = null,
            choices = listOf(
                Choice("Убрать будущие", "с сегодня; прошлые останутся в истории") { askDelete = false; draft.ruleId?.let { editor.removeRule(it, today) } },
                Choice("Убрать с выбранной даты…") { askDelete = false; datePick = DatePick.DELETE_FROM },
                Choice("Удалить всё, включая прошлые", "вместе с отметками прошлых раз", danger = true) {
                    askDelete = false
                    draft.ruleId?.let { editor.removeRule(it, null) }
                },
            ),
            onDismiss = { askDelete = false },
        )
    }
}

/**
 * «Запас на непредвиденное» (04.12): переключатель и одна строка; что это и зачем — по «Что это?» (глубже, чтобы
 * не перегружать форму).
 */
@Composable
private fun ReserveRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    val n = LocalNotebook.current
    var more by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Запас на непредвиденное", style = MaterialTheme.typography.bodyLarge)
                Text("не потратили — день исчезнет сам", style = MaterialTheme.typography.bodySmall, color = n.pencil)
            }
            Switch(checked = checked, onCheckedChange = null)
        }
        Text(
            if (more) "Скрыть" else "Что это?",
            style = MaterialTheme.typography.labelLarge,
            color = n.ink,
            modifier = Modifier.clickable(onClickLabel = if (more) "скрыть пояснение" else "показать пояснение") { more = !more }
                .heightIn(min = 40.dp).padding(vertical = 10.dp),
        )
        if (more) {
            Sticky(Modifier.fillMaxWidth(), fill = n.highlight) {
                Text("Запас — деньги, которые вы заранее держите на случай: лекарства, ремонт, подарок, штраф.", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Прогноз считает их потраченными на каждый день впереди — так видно, сколько остаётся на самом деле, " +
                        "и «Самый низкий» не обманывает.",
                    style = MaterialTheme.typography.bodySmall, color = n.pencil,
                )
                Text(
                    "Если день прошёл и вы ничего не отметили — запас за этот день исчезает сам: деньги остались у вас. " +
                        "Удалять его каждый день не нужно.",
                    style = MaterialTheme.typography.bodySmall, color = n.pencil,
                )
                Text(
                    "Случилась непредвиденная трата — запишите её обычной тратой своей суммой. Захотите откладывать больше — " +
                        "поменяйте сумму запаса.",
                    style = MaterialTheme.typography.bodySmall, color = n.pencil,
                )
            }
        }
    }
}

/** День убранного раза; у бюджета на период — за какие дни он был. */
private fun removedDay(op: Operation, today: LocalDate): String {
    val e = op.envelope?.takeIf { it.from != it.to } ?: return Words.dayMonth(op.date, withYear = op.date.year != today.year)
    return Words.period(e.from, e.to)
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Дата в редакторе: подпись слева, дата — подчёркнутым словом чернилами; касание — календарь. */
@Composable
private fun DateLine(label: String, value: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        PenButton(onClick = onClick) { Text(value) }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun MoneyField(label: String, value: String, error: String?, hint: String? = null, onChange: (String) -> Unit) {
    val support = error ?: hint
    WriteField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        suffix = { Text("₽") },
        isError = error != null,
        supportingText = if (support != null) { { Text(support) } } else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NumberField(label: String, value: String, error: String?, hint: String?, onChange: (String) -> Unit) {
    val support = error ?: hint
    WriteField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(4)) },
        label = { Text(label) },
        isError = error != null,
        supportingText = if (support != null) { { Text(support) } } else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun MonthPicker(month: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier.padding(top = 8.dp)) {
        OutlineButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text(MONTHS[month - 1], fontWeight = FontWeight.Normal)
        }
        // Меню — плитка с тонкой рамкой.
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = LocalNotebook.current.sheet,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, LocalNotebook.current.border),
        ) {
            MONTHS.forEachIndexed { i, name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; onPick(i + 1) })
            }
        }
    }
}

/**
 * Превью после сохранения: у новой — сама регулярная; у существующей — часть, что будет действовать
 * после правки «с сегодня» (у поделённой — новая), а «всего раз» — как в поле «Сколько раз».
 */
private fun previewAfterSave(budget: Budget, original: Rule?, rule: Rule, change: Change?, today: LocalDate): RulePreview {
    val whole = rule.preview(today, budget.workCalendar)
    if (original == null || change == null || change.rules.isEmpty()) return whole
    val parts = change.rules.values.filterNotNull()
    val part = parts.firstOrNull { it.id != original.id } ?: parts.firstOrNull() ?: return RulePreview(emptyList(), whole.total)
    return RulePreview(part.preview(today, budget.workCalendar).next, whole.total)
}
