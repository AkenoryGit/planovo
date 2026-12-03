package com.akenory.planovo.ui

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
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
 * «Ещё» как оглавление тетради (ТЗ дизайна 7): пункт · пунктир · стрелка, под ним пояснение карандашом;
 * «Данные» и «Резервная копия» — разделы с заголовками Caveat. [selected] — раздел, открытый на правой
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

    Column {
        if (onOpenGoals != null) {
            TocItem("Цели", goalsHint ?: "Когда закроются кредиты, подушка, копилки и лестница уровней", selected == MorePage.GOALS, onOpenGoals)
        }
        TocItem(
            "Сверка с банком",
            "Вписать остаток из банка: разница станет одной операцией" +
                (s.lastAdjustment?.let { ". Последняя — ${Fmt.date(it)}" } ?: ""),
            selected == MorePage.ADJUSTMENT,
            onOpenAdjustment,
        )
        if (onOpenImport != null) {
            TocItem("Выписки банков", "PDF, Excel или CSV: траты — по статьям, переводы между своими — мимо", selected == MorePage.IMPORT, onOpenImport)
        }
        TocItem("Отчёты", "Итоги по месяцам и месяц подробно: план, факт и разница по статьям", selected == MorePage.REPORTS, onOpenReports)
        TocItem("Категории", "Разделы, статьи и подкатегории: значки, цвета, порядок, архив", selected == MorePage.CATEGORIES, onOpenCategories)
        TocItem("Настройки", "Горизонт, минимум, лимиты, тема, уведомления, автокопия", selected == MorePage.SETTINGS, onOpenSettings)
        if (onOpenFamily != null) {
            TocItem("Семья", familyHint ?: "Общий бюджет на двоих: вход по почте и приглашение", selected == MorePage.FAMILY, onOpenFamily)
        }
        if (onOpenHistory != null) {
            TocItem("История изменений", "Кто и что менял — новые сверху", selected == MorePage.HISTORY, onOpenHistory)
        }
    }

    Column {
        SectionTitle("Данные")
        DataLine("На старте, ${Fmt.date(s.startDate)}", s.startBalance.format(), money = true)
        DataLine("Лимиты кредиток", budget.account.creditLimit.format(), money = true)
        // Этап 15а: без служебных счётчиков (изменённые вхождения и т. п.) — только то, что понятно без пояснений.
        DataLine("Регулярных · разовых", "${s.rules} · ${s.operations}")
        DataLine("Разделов · статей", "${s.sections} · ${s.categories}")
        DataLine("Последняя сверка с банком", s.lastAdjustment?.let { Fmt.date(it) } ?: "не было")
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Резервная копия")
        Text(
            "Файл со всеми данными — в память телефона или в облако (${if (files.iPhone) "iCloud Drive" else "Google Диск"}, Яндекс Диск): " +
                "так данные не потеряются при смене телефона.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        InkButton(onClick = files.saveCopy, modifier = Modifier.fillMaxWidth()) { Text("Сохранить копию") }
        OutlineButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text("Операции в CSV для Excel") }
        Text("Загрузить из файла", style = MaterialTheme.typography.titleMedium, color = n.ink, modifier = Modifier.padding(top = 12.dp))
        Text(
            "Файл из таблицы «Финансы по дням» или резервная копия. Сначала покажу, что в файле; " +
                "текущие данные перед заменой сохранятся в копию ниже.",
            style = MaterialTheme.typography.bodyMedium,
            color = n.pencil,
        )
        OutlineButton(onClick = files.pickFile, modifier = Modifier.fillMaxWidth()) { Text("Выбрать файл") }
    }

    if (copies.isNotEmpty()) {
        Column {
            SectionTitle("Копии перед заменой")
            Text("Хранятся в приложении, последние 10.", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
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

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("О приложении")
        Text(
            "Planovo $version · ширина экрана $widthDp dp",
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
 * Пункт оглавления: название чернилами · пунктир карандашом · стрелка; ниже — пояснение карандашом.
 * Выбранный (открыт справа на Fold) — цветом выделения. Пунктир и стрелка — украшение, TalkBack их не читает.
 */
@Composable
private fun TocItem(title: String, hint: String, selected: Boolean, onClick: () -> Unit) {
    val n = LocalNotebook.current
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.background(n.highlight, RoundedCornerShape(4.dp)) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .selectedWords(selected)
            .heightIn(min = 64.dp)
            .padding(vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = n.ink)
            // Пунктир от названия до стрелки — по нижней части строки, точками через 6 dp.
            Box(
                Modifier
                    .weight(1f)
                    .height(20.dp)
                    .padding(horizontal = 6.dp)
                    .drawBehind {
                        val step = 6.dp.toPx()
                        val r = 1.dp.toPx()
                        val y = size.height * 0.72f
                        var x = r
                        while (x < size.width - r) {
                            drawCircle(n.pencil, r, Offset(x, y))
                            x += step
                        }
                    },
            )
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = n.ink, modifier = Modifier.size(20.dp))
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = n.pencil, modifier = Modifier.padding(top = 2.dp, end = 26.dp))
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
