@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.edit.HORIZONS
import com.akenory.planovo.core.edit.setCoolingDays
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.DevicePrefs
import com.akenory.planovo.ui.Fmt
import com.akenory.planovo.ui.ThemeMode
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.NoteChip
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.NoteDialog
import com.akenory.planovo.ui.components.rememberFontLicenses
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.ui.text.style.TextDecoration
import com.akenory.planovo.ui.components.ButtonPair
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.TightButton
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.MoneyText
import com.akenory.planovo.ui.components.largeFont

/**
 * Черновик настроек расчёта (ТЗ 5.5): горизонт, минимум (может быть ниже нуля), лимиты кредиток,
 * порог крупной операции. Поля как их ввели; сохраняются одной правкой с «Отменить».
 */
data class SettingsDraft(
    val horizon: Int,
    val minimum: String,
    val minimumNegative: Boolean,
    val limit: String,
    val large: String,
) {
    /** Пустой минимум — 0 ₽. */
    val minimumMoney: Money?
        get() = if (minimum.isBlank()) Money.ZERO else Money.parse(minimum)?.abs()?.let { if (minimumNegative) -it else it }
    val limitMoney: Money? get() = if (limit.isBlank()) Money.ZERO else Money.parse(limit)?.takeIf { !it.isNegative }
    val largeMoney: Money? get() = Money.parse(large)?.takeIf { it > Money.ZERO }

    val minimumError: String? get() = if (minimumMoney == null) "Не похоже на сумму" else null
    val limitError: String? get() = if (limitMoney == null) "Сумма от нуля" else null
    val largeError: String? get() = if (largeMoney == null) "Сумма больше нуля" else null
    val isValid: Boolean get() = minimumError == null && limitError == null && largeError == null

    /** Отличается ли от того, что в бюджете. */
    fun changes(budget: Budget): Boolean =
        horizon != budget.settings.horizonMonths || minimumMoney != budget.settings.minimum ||
            limitMoney != budget.account.creditLimit || largeMoney != budget.settings.largeOperation

    companion object {
        fun of(budget: Budget): SettingsDraft {
            val min = budget.settings.minimum
            return SettingsDraft(
                horizon = budget.settings.horizonMonths,
                minimum = AmountInput.display(AmountInput.of(min.abs())),
                minimumNegative = min.isNegative,
                limit = AmountInput.display(AmountInput.of(budget.account.creditLimit)),
                large = AmountInput.display(AmountInput.of(budget.settings.largeOperation)),
            )
        }
    }
}

/** Действия экрана настроек, которые идут мимо данных бюджета: телефон, система, файлы. */
class SettingsActions(
    val setTheme: (ThemeMode) -> Unit = {},
    val setGrid: (Boolean) -> Unit = {},
    val setSecure: (Boolean) -> Unit = {},
    val setReminder: (ReminderKind, Boolean) -> Unit = { _, _ -> },
    val setReminderTime: (ReminderKind, Int) -> Unit = { _, _ -> },
    /** Уведомления разрешены системой. */
    val notificationsAllowed: Boolean = true,
    val askNotifications: () -> Unit = {},
    val pickFolder: () -> Unit = {},
    val backupNow: () -> Unit = {},
    /** Имя папки автокопий для показа. */
    val folderName: String? = null,
    val version: String = "",
    /** Телефон в семье — есть уведомление о тратах партнёра. */
    val inFamily: Boolean = false,
    val setPartnerSpends: (Boolean) -> Unit = {},
    /** Приложение для iPhone: подписи про систему — свои. */
    val iPhone: Boolean = false,
    /** «Подробный вид» главной (этап 15а). */
    val setDetailedHome: (Boolean) -> Unit = {},
    /** День недельного разбора: 1 — понедельник … 7 — воскресенье. */
    val setWeekDay: (Int) -> Unit = {},
    /** Траты из уведомлений банков (этап 19) — только Android; null — раздела нет. */
    val bankNotices: com.akenory.planovo.ui.statement.BankNoticesUi? = null,
)

/** Заголовок и описание уведомления в настройках (ТЗ 8). */
private fun reminderTitle(kind: ReminderKind): Pair<String, String> = when (kind) {
    ReminderKind.ENTER_SPENDING -> "Внести траты" to "если за день ничего не внесено и не отмечено"
    ReminderKind.BIG_DAY -> "Крупный день" to "накануне, если завтра есть операции от порога"
    ReminderKind.UNCHECKED -> "Не отмечено" to "если вчерашний план не отмечен"
    ReminderKind.THREAT -> "Угроза" to "когда впервые видно, что в ближайшие 30 дней не хватит даже кредиток"
    ReminderKind.CHECK_BANK -> "Пора сверить" to "если сверки с банком не было 7 дней"
    ReminderKind.WEEK_REVIEW -> "Неделя позади" to "раз в неделю: что прошло как в плане, что проверить"
    ReminderKind.MONTH_RESULTS -> "Итоги месяца" to "1-го числа: как прошёл прошлый месяц"
}

private fun time(minutes: Int): String = "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"

/**
 * «Ещё» → «Настройки» (ТЗ 5.5, ТЗ дизайна 7): группы — заголовками Caveat; расчёт (горизонт словами
 * с овалом, минимум, лимиты, порог), вид (тема словами с овалом, клетка),
 * уведомления (время — моноширинным), автокопия раз в неделю, «О приложении» с лицензиями шрифтов.
 */
@Composable
fun SettingsContent(budget: Budget, draft: SettingsDraft?, device: DevicePrefs, editor: Editor, actions: SettingsActions) {
    val n = LocalNotebook.current
    val large = largeFont()
    val d = draft ?: SettingsDraft.of(budget)
    val edit: ((SettingsDraft) -> SettingsDraft) -> Unit = { change -> editor.editSettingsDraft(d, change) }
    var pickingTime by rememberSaveable { mutableStateOf<ReminderKind?>(null) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }

    // ——— Расчёт ———
    Section("Расчёт") {
        Text("Горизонт прогноза", style = MaterialTheme.typography.bodyLarge)
        ChoiceRow(Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
            HORIZONS.forEach { months ->
                ChoiceWord(selected = d.horizon == months, onClick = { edit { it.copy(horizon = months) } }) { Text("$months мес") }
            }
        }
        val minimumError = d.minimumError
        // Крупный шрифт: «в минус» — под полем, иначе подпись поля рвётся по слогам.
        FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WriteField(
                value = d.minimum,
                onValueChange = { v -> edit { it.copy(minimum = v.filterNot { c -> c == '-' || c == '−' }) } },
                label = { Text("Минимум остатка") },
                prefix = { Text(if (d.minimumNegative) "−" else "") },
                suffix = { Text("₽") },
                isError = minimumError != null,
                supportingText = if (minimumError != null) { { Text(minimumError) } } else { { Text("ниже — оранжевая зона; по умолчанию 0") } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = if (large) Modifier.fillMaxWidth() else Modifier.weight(1f),
            )
            NoteChip(
                selected = d.minimumNegative,
                onClick = { edit { it.copy(minimumNegative = !it.minimumNegative) } },
                label = { Text("в минус") },
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
        MoneyInput("Лимиты кредиток, всего", d.limit, d.limitError, "ниже «минус лимит» — красная зона") { v -> edit { it.copy(limit = v) } }
        MoneyInput("Крупная операция — от", d.large, d.largeError, "для «Ближайших 7 дней» и уведомлений") { v -> edit { it.copy(large = v) } }
        val changed = d.changes(budget)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            InkButton(onClick = editor::saveSettings, enabled = changed && d.isValid, modifier = Modifier.height(48.dp)) { Text("Сохранить") }
            if (draft != null) PenButton(onClick = editor::closeSettings) { Text("Как было") }
        }
    }

    // ——— Подушка (этап 15б): срок «подумать» перед покупкой из подушки — общий для семьи ———
    Section("Подушка") {
        Text("Сколько подумать перед покупкой из подушки", style = MaterialTheme.typography.bodyLarge)
        ChoiceRow(Modifier.fillMaxWidth()) {
            COOLING.forEach { days ->
                ChoiceWord(
                    selected = budget.path.coolingDays == days,
                    onClick = {
                        editor.apply("На подумать — ${coolingText(days)}", null) {
                            setCoolingDays(days)
                        }
                    },
                ) { Text(coolingText(days)) }
            }
        }
        Text(
            "«Хочу купить» на деньги подушки — сначала подождать: покупка уходит в «Покупки» с напоминанием. " +
                "Беда (здоровье, поломка, обязательное, доход) — берёте сразу.",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
    }

    // ——— Траты из уведомлений банков (этап 19, Android) ———
    actions.bankNotices?.let { ui ->
        Section("Траты из уведомлений банков") { com.akenory.planovo.ui.statement.BankNoticesSettings(ui) }
    }

    // ——— Вид ———
    Section("Вид") {
        Text("Тема", style = MaterialTheme.typography.bodyLarge)
        // Словами, выбранная обведена; не влезают в строку — переносятся.
        ChoiceRow {
            ThemeMode.entries.forEach { mode ->
                ChoiceWord(selected = device.theme == mode, onClick = { actions.setTheme(mode) }) { Text(mode.title) }
            }
        }
        SwitchRow("Клетка на фоне", "выключите — останется чистая бумага с полями", device.grid, actions.setGrid)
        SwitchRow(
            "Подробный вид главной",
            "график остатка, самый низкий остаток, «можно сверх плана» и все цифры — как раньше",
            device.detailedHome,
            actions.setDetailedHome,
        )
        SwitchRow(
            if (actions.iPhone) "Скрывать экран в переключателе" else "Скрывать экран в недавних",
            if (actions.iPhone) "в переключателе приложений — чистый лист вместо сумм" else "в списке приложений — пустой экран; снимки экрана тоже запрещены",
            device.secure,
            actions.setSecure,
        )
    }

    // ——— Уведомления ———
    Section("Уведомления") {
        if (!actions.notificationsAllowed) {
            Sticky(Modifier.fillMaxWidth(), border = LocalSemanticColors.current.warning) {
                FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (actions.iPhone) "Уведомления выключены в настройках iPhone" else "Уведомления выключены в Android",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
                    )
                    PenButton(onClick = actions.askNotifications) { Text("Включить") }
                }
            }
        }
        ReminderKind.entries.forEach { kind ->
            val (title, hint) = reminderTitle(kind)
            val on = device.isOn(kind)
            val controls: @Composable () -> Unit = {
                if (kind != ReminderKind.THREAT) {
                    // Время — моноширинным, подчёркнуто: касание — выбрать время.
                    PenButton(onClick = { pickingTime = kind }, enabled = on) {
                        Text(time(device.timeOf(kind)), style = MoneyText.list.copy(textDecoration = TextDecoration.Underline))
                    }
                }
                Switch(checked = on, onCheckedChange = { actions.setReminder(kind, it) })
            }
            if (large) {
                // Крупный шрифт: время и переключатель — строкой ниже, название и пояснение — во всю ширину.
                Column(Modifier.fillMaxWidth()) {
                    Text(title, style = MaterialTheme.typography.bodyLarge)
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = n.pencil)
                    Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) { controls() }
                }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                        Text(hint, style = MaterialTheme.typography.bodySmall, color = n.pencil)
                    }
                    controls()
                }
            }
            // Недельный разбор: день — словами (по умолчанию воскресенье, решение 03.12).
            if (kind == ReminderKind.WEEK_REVIEW && on) {
                ChoiceRow {
                    Words.WEEKDAYS_SHORT.forEachIndexed { i, day ->
                        ChoiceWord(selected = device.weekDay == i + 1, onClick = { actions.setWeekDay(i + 1) }) { Text(day) }
                    }
                }
            }
        }
        // Семья (ТЗ «для двоих»): по умолчанию выключено — включает, кому нужно.
        if (actions.inFamily) {
            SwitchRow(
                "Крупные траты партнёра",
                "когда другой участник семьи вносит трату от порога крупной операции; на заблокированном экране — без сумм",
                device.partnerSpends,
                actions.setPartnerSpends,
            )
        }
    }

    // ——— Автокопия ———
    Section("Автокопия") {
        Text(
            "Раз в неделю — файл со всеми данными в выбранную папку (телефон или облако). Хранятся последние 8 автокопий; " +
                "копии, сохранённые вручную, не трогаются.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        val folder = device.backupFolder
        Text(
            if (folder == null) "Папка не выбрана — автокопии не делаются" else "Папка: ${actions.folderName ?: "выбрана"}",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (device.lastAutoBackup > 0) {
            Text("Последняя автокопия — ${Fmt.dateTime(device.lastAutoBackup)}", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
        }
        device.autoBackupError?.let {
            Text("Не удалось: $it", style = MaterialTheme.typography.bodyMedium, color = LocalSemanticColors.current.warning)
        }
        if (folder == null) {
            OutlineButton(onClick = actions.pickFolder, modifier = Modifier.fillMaxWidth()) { Text("Выбрать папку") }
        } else {
            ButtonPair(
                { m -> OutlineButton(onClick = actions.pickFolder, contentPadding = TightButton, modifier = m) { Text("Другая папка") } },
                { m -> OutlineButton(onClick = actions.backupNow, contentPadding = TightButton, modifier = m) { Text("Копия сейчас") } },
            )
        }
    }

    // ——— О приложении ———
    Section("О приложении") {
        Text("Planovo ${actions.version}", style = MaterialTheme.typography.bodyLarge)
        Text(
            (
                if (actions.inFamily) {
                    "Данные — в телефоне; правки семьи идут через сервер planovo-app.ru в России."
                } else {
                    "Без входа в семью Planovo в интернет не ходит: данные не покидают телефон."
                }
            ) + if (actions.iPhone) " Новые версии — через TestFlight." else " Новые версии — файлом из «Релизов».",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        Text(
            "Шрифты: Caveat, Golos Text, JetBrains Mono — SIL Open Font License 1.1.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        PenButton(onClick = { showLicenses = true }) { Text("Текст лицензий") }
    }

    if (showLicenses) LicensesDialog(onDismiss = { showLicenses = false })

    pickingTime?.let { kind ->
        val minutes = device.timeOf(kind)
        val state = rememberTimePickerState(initialHour = minutes / 60, initialMinute = minutes % 60, is24Hour = true)
        NoteDialog(
            onDismissRequest = { pickingTime = null },
            title = { Text(reminderTitle(kind).first) },
            text = { TimePicker(state = state) },
            confirmButton = {
                PenButton(onClick = {
                    pickingTime = null
                    actions.setReminderTime(kind, state.hour * 60 + state.minute)
                }) { Text("Готово") }
            },
            dismissButton = { PenButton(onClick = { pickingTime = null }) { Text("Отмена") } },
        )
    }
}

/** Группа настроек: заголовок Caveat, ниже — строки на бумаге без карточки. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(title)
        content()
    }
}

/** Лицензии шрифтов (OFL требует показывать их вместе с программой) — из assets/licenses, листочком. */
@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val text = rememberFontLicenses() ?: "Не удалось прочитать лицензии."
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text("Лицензии шрифтов") },
        text = {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { PenButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun SwitchRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = LocalNotebook.current.pencil)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun MoneyInput(label: String, value: String, error: String?, hint: String, onChange: (String) -> Unit) {
    WriteField(
        value = value,
        onValueChange = { v -> onChange(v.filterNot { it == '-' || it == '−' }) },
        label = { Text(label) },
        suffix = { Text("₽") },
        isError = error != null,
        supportingText = if (error != null) { { Text(error) } } else { { Text(hint) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Варианты срока «подумать» (по умолчанию 7 дней). */
private val COOLING = listOf(0, 3, 7, 14, 30)

private fun coolingText(days: Int): String =
    if (days == 0) "без ожидания" else "$days ${com.akenory.planovo.core.text.Words.plural(days, "день", "дня", "дней")}"
