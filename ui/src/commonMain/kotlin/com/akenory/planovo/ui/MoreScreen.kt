package com.akenory.planovo.ui

import androidx.compose.ui.draw.clip
import com.akenory.planovo.ui.components.PlanovoIcons
import com.akenory.planovo.ui.components.Sticky
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.io.Release
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.stats
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.components.selectedWords
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.MoneyText

/**
 * «Ещё» («Графит»): меню плиткой — пункт, пояснение серым, шеврон; «Данные», «Резервная копия» и
 * «О приложении» — свои плитки. [selected] — раздел, открытый на правой
 * странице разворота Fold (пункт выделен).
 */
@Composable
fun MoreScreen(
    budget: Budget,
    copies: List<CopyItem>,
    files: FileActions,
    onRestoreCopy: (CopyItem) -> Unit,
    onOpenAdjustment: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenCategories: () -> Unit,
    widthDp: Int,
    /** Версия приложения для подписи внизу: «0.10.0 (1000)». */
    version: String = "",
    onOpenSettings: () -> Unit = {},
    onExport: () -> Unit = {},
    selected: MorePage? = null,
    /** «Семья» (этап 11); null — пункта нет. */
    onOpenFamily: (() -> Unit)? = null,
    familyHint: String? = null,
    /** «История изменений» (шаг 11.3); null — пункта нет. */
    onOpenHistory: (() -> Unit)? = null,
    /** «Цели» (0.12); null — пункта нет. [goalsHint] — строка текущей цели. */
    onOpenGoals: (() -> Unit)? = null,
    goalsHint: String? = null,
    /** «Проверить обновление» (этап 14.3, Android); выключено — только версия. */
    update: UpdateUi = UpdateUi(),
    onCheckUpdate: () -> Unit = {},
    onDownloadUpdate: (Release) -> Unit = {},
    /** «Выписки банков» (этап 16); null — пункта нет. */
    onOpenImport: (() -> Unit)? = null,
) {
    val s = budget.stats
    val n = LocalNotebook.current

    // «Графит»: каждая строка — один вход, без пояснений; два блока — с деньгами и служебное.
    Sticky(Modifier.fillMaxWidth()) {
        if (onOpenGoals != null) TocItem("Цели", goalsHint, selected == MorePage.GOALS, onOpenGoals)
        if (onOpenImport != null) TocItem("Выписки банков", null, selected == MorePage.IMPORT, onOpenImport)
        TocItem("Отчёты", null, selected == MorePage.REPORTS, onOpenReports)
        TocItem("Категории", null, selected == MorePage.CATEGORIES, onOpenCategories)
        TocItem(
            "Сверка с банком",
            s.lastAdjustment?.let { "последняя — ${Fmt.date(it)}" },
            selected == MorePage.ADJUSTMENT,
            onOpenAdjustment,
        )
    }
    Sticky(Modifier.fillMaxWidth()) {
        if (onOpenFamily != null) TocItem("Семья", familyHint, selected == MorePage.FAMILY, onOpenFamily)
        if (onOpenHistory != null) TocItem("История изменений", null, selected == MorePage.HISTORY, onOpenHistory)
        TocItem("Настройки", null, selected == MorePage.SETTINGS, onOpenSettings)
    }

    Sticky(Modifier.fillMaxWidth()) {
        SectionTitle("Данные")
        DataLine("На старте, ${Fmt.date(s.startDate)}", s.startBalance.format(), money = true)
        DataLine("Лимиты кредиток", budget.account.creditLimit.format(), money = true)
        // Этап 15а: без служебных счётчиков (изменённые вхождения и т. п.) — только то, что понятно без пояснений.
        DataLine("Регулярных · разовых", "${s.rules} · ${s.operations}")
        DataLine("Разделов · статей", "${s.sections} · ${s.categories}")
        DataLine("Последняя сверка с банком", s.lastAdjustment?.let { Fmt.date(it) } ?: "не было")
    }

    Sticky(Modifier.fillMaxWidth()) {
        SectionTitle("Резервная копия")
        InkButton(onClick = files.saveCopy, modifier = Modifier.fillMaxWidth()) { Text("Сохранить копию") }
        OutlineButton(onClick = files.pickFile, modifier = Modifier.fillMaxWidth()) { Text("Загрузить из файла") }
        OutlineButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text("Операции в CSV для Excel") }
    }

    if (copies.isNotEmpty()) {
        Sticky(Modifier.fillMaxWidth()) {
            SectionTitle("Копии перед заменой")
            copies.forEach { copy ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Fmt.dateTime(copy.createdAt), style = MaterialTheme.typography.bodyLarge)
                        copy.reason?.let { Text(it.title, style = MaterialTheme.typography.bodySmall, color = n.pencil) }
                    }
                    PenButton(onClick = { onRestoreCopy(copy) }) { Text("Восстановить") }
                }
            }
        }
    }

    Sticky(Modifier.fillMaxWidth()) {
        SectionTitle("О приложении")
        Text(
            "Planovo $version",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
        if (update.enabled) {
            OutlineButton(onClick = onCheckUpdate, enabled = !update.checking, modifier = Modifier.fillMaxWidth()) {
                Text(if (update.checking) "Проверяю…" else "Проверить обновление")
            }
            update.status?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = n.pencil) }
            update.available?.let { release ->
                InkButton(onClick = { onDownloadUpdate(release) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Скачать Planovo ${release.version}")
                }
            }
        }
    }
}

/**
 * Пункт меню («Графит»): название, ниже — пояснение серым, справа — шеврон. Выбранный (открыт справа на Fold) —
 * подложкой выделения. Шеврон — украшение, TalkBack его не читает.
 */
@Composable
private fun TocItem(title: String, hint: String?, selected: Boolean, onClick: () -> Unit) {
    val n = LocalNotebook.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(if (selected) Modifier.background(n.highlight) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .selectedWords(selected)
            .heightIn(min = 52.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = n.text)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = n.pencil, modifier = Modifier.padding(top = 2.dp)) }
        }
        Icon(PlanovoIcons.Chevron, contentDescription = null, tint = n.pencil, modifier = Modifier.padding(start = 8.dp).size(20.dp))
    }
}

/** Строка раздела «Данные» (и «что в файле»): подпись карандашом слева, значение справа (сумма — моноширинным). */
@Composable
internal fun DataLine(label: String, value: String, money: Boolean = false) {
    val n = LocalNotebook.current
    val valueStyle = if (money) MoneyText.list else MaterialTheme.typography.bodyLarge
    if (largeFont()) {
        // Крупный шрифт: подпись над значением, иначе обе половины рвутся.
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            Text(value, style = valueStyle, color = n.text)
        }
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = n.pencil, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Text(value, style = valueStyle, color = n.text, textAlign = TextAlign.End)
    }
}
