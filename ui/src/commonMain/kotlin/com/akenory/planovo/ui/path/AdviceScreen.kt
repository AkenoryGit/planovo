package com.akenory.planovo.ui.path

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Advice
import com.akenory.planovo.core.calc.Advices
import com.akenory.planovo.core.calc.DebtShare
import com.akenory.planovo.core.calc.PathFocus
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.ui.components.ButtonPair
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.MarkerProgress
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.hand
import com.akenory.planovo.ui.components.moneyText
import com.akenory.planovo.ui.theme.HandText
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors

// Советы (этап 18, доска «Советы»): не больше двух, с цифрой, действие одним касанием, «Не актуально» и «Позже».
// Считает ядро (`calc/Advice.kt`); здесь — слова и кнопки.

/** Что делать с советом: [onApply] — правка (с «Отменить»), [onHide] — «Не актуально» (later = false) или «Позже». */
class AdviceActions(
    val onApply: (advice: Advice, amount: Money?) -> Unit = { _, _ -> },
    val onHide: (advice: Advice, later: Boolean) -> Unit = { _, _ -> },
)

/** «Главный фокус» по лестнице — словами. */
fun focusText(focus: PathFocus): String = when (focus) {
    PathFocus.CUSHION -> "Сейчас главное — подушка: без неё любая поломка превращается в новый кредит."
    PathFocus.DEBTS -> "Сейчас главное — долги: каждый закрытый кредит освобождает деньги на следующий."
    PathFocus.BIG_CUSHION -> "Сейчас главное — подушка на 3 месяца жизни."
    PathFocus.SAVINGS -> "Долгов нет, подушка есть — дальше накопления на свои цели."
}

@Composable
fun AdviceContent(advices: Advices, actions: AdviceActions) {
    val n = LocalNotebook.current
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(focusText(advices.focus), style = HandText.note.hand(), color = n.text)

        if (advices.items.isEmpty()) {
            Sticky(Modifier.fillMaxWidth()) {
                Text("Пока советовать нечего", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    "Советы появляются, когда в данных есть что-то важное: освобождается платёж, статья три месяца больше плана, нет подушки.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = n.pencil,
                )
            }
        }
        advices.items.forEach { AdviceCard(it, actions) }

        // Личный разбор (этап 23): где утекают деньги и что даст «тратить меньше».
        if (advices.leaks.isNotEmpty()) {
            SectionTitle("Где утекают деньги")
            Text(
                "Необязательные траты за последние месяцы. Если тратить на них меньше и откладывать разницу, ближайшая задача — быстрее.",
                style = MaterialTheme.typography.bodySmall,
                color = n.pencil,
            )
            advices.leaks.forEach { AdviceCard(it, actions) }
        }

        if (advices.focus == PathFocus.DEBTS || advices.focus == PathFocus.CUSHION) advices.debtShare?.let { WhyDebts(it) }

        Text(
            "Советы — про ваш бюджет и долги, по вашим же цифрам. Вклады, акции и банки Planovo не советует.",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
    }
}

@Composable
private fun AdviceCard(a: Advice, actions: AdviceActions) {
    val n = LocalNotebook.current
    Sticky(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (a) {
                is Advice.Freed -> {
                    Text("СОВЕТ · ОСВОБОДЯТСЯ ДЕНЬГИ", style = MaterialTheme.typography.labelMedium, color = n.pencil)
                    Text("${moneyText(a.freed)} в месяц — на «${a.to.name}»", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(
                        "«${a.from.name}» закрывается — с ${Words.dayMonth(a.freeFrom, withYear = true)} его платёж свободен. " +
                            "Если направить его на «${a.to.name}» (самый дорогой из оставшихся), он закроется на " +
                            "${a.monthsEarlier} ${Words.plural(a.monthsEarlier, "месяц", "месяца", "месяцев")} раньше, " +
                            "переплата меньше ≈ на ${moneyText(a.saved)}.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    InkButton(onClick = { actions.onApply(a, null) }, modifier = Modifier.fillMaxWidth()) { Text("Направить на «${a.to.name}»") }
                }
                is Advice.Cushion -> {
                    Text("СОВЕТ · ПОДУШКА", style = MaterialTheme.typography.labelMedium, color = n.pencil)
                    Text("Откладывать по ${moneyText(a.pace.perMonth)} в месяц", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(
                        "В подушке ${moneyText(a.have)}, до первой нормы не хватает ${moneyText(a.need)}. " +
                            "По ${moneyText(a.pace.perMonth)} ${a.pace.day}-го — подушка будет к ${Words.dayMonth(a.pace.until, withYear = true)}, " +
                            "остаток на картах не опустится ниже минимума.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    InkButton(onClick = { actions.onApply(a, null) }, modifier = Modifier.fillMaxWidth()) { Text("Поставить в план") }
                }
                is Advice.Leak -> {
                    Text("ЛИЧНЫЙ РАЗБОР", style = MaterialTheme.typography.labelMedium, color = n.pencil)
                    Text("«${a.name}» — ≈ ${moneyText(a.perMonth)} в месяц", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(
                        "${a.count} ${Words.plural(a.count, "трата", "траты", "трат")} за ${a.days} ${Words.plural(a.days, "день", "дня", "дней")}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = n.pencil,
                    )
                    val months = { m: Int -> "$m ${Words.plural(m, "месяц", "месяца", "месяцев")}" }
                    val earlier = a.monthsEarlier
                    val now = a.monthsNow
                    Text(
                        "Тратить на ${moneyText(a.cut)} меньше и откладывать разницу — " +
                            (if (earlier != null && now != null) "${a.goalName} через ${months(a.monthsWith)} вместо ${months(now)}."
                            else "${a.goalName} через ${months(a.monthsWith)}."),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (earlier != null && earlier > 0) {
                        Text("На ${months(earlier)} раньше", style = MaterialTheme.typography.titleSmall, color = LocalSemanticColors.current.good)
                    }
                    InkButton(onClick = { actions.onApply(a, null) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (a.goal == com.akenory.planovo.core.calc.LeakGoal.CUSHION) "Откладывать ${moneyText(a.cut)} в подушку" else "${moneyText(a.cut)} в месяц — досрочно")
                    }
                }
                is Advice.Overspend -> {
                    Text("СОВЕТ · ТРИ МЕСЯЦА БОЛЬШЕ ПЛАНА", style = MaterialTheme.typography.labelMedium, color = n.pencil)
                    Text(a.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(
                        a.months.map { (m, fact) -> "${Words.month(m).substringBefore(" ").lowercase()} ${moneyText(fact)}" }.joinToString(", ") +
                            " при плане ${moneyText(a.plan)}.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (a.rule != null) {
                        Text("Держать план и тратить меньше — или поставить план честно, чтобы прогноз не врал:", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                        ButtonPair(
                            first = { m -> OutlineButton(onClick = { actions.onApply(a, a.keep) }, modifier = m) { Text("Держать ${moneyText(a.keep)}") } },
                            second = { m -> InkButton(onClick = { actions.onApply(a, a.realistic) }, modifier = m) { Text("План ${moneyText(a.realistic)}") } },
                        )
                    } else {
                        Text("Поправьте план статьи во вкладке «План» — у неё несколько регулярных.", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                    }
                }
            }
            ButtonPair(
                first = { m -> PenButton(onClick = { actions.onHide(a, false) }, modifier = m) { Text("Не актуально") } },
                second = { m -> PenButton(onClick = { actions.onHide(a, true) }, modifier = m) { Text("Позже") } },
            )
        }
    }
}

/** «Почему сейчас главное — долги»: доля платежей в доходе. */
@Composable
private fun WhyDebts(s: DebtShare) {
    val n = LocalNotebook.current
    val semantic = LocalSemanticColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Почему сейчас главное — долги")
        Text(
            "За ближайшие 30 дней платежи по кредитам — ${moneyText(s.payments)} из ${moneyText(s.income)} дохода, ${s.percent} %. " +
                if (s.comfortable) "Это в пределах комфортных ${DebtShare.COMFORT} %." else "Комфортно — до ${DebtShare.COMFORT} %: каждый закрытый кредит возвращает деньги в бюджет.",
            style = MaterialTheme.typography.bodyMedium,
        )
        MarkerProgress(
            fraction = (s.percent / 100f).coerceIn(0f, 1f),
            color = if (s.comfortable) semantic.good else semantic.warning,
            description = "Платежи — ${s.percent} процентов дохода, комфортно до ${DebtShare.COMFORT}",
        )
        Text("Только про бюджет: на что идут деньги, не куда их вкладывать.", style = MaterialTheme.typography.bodySmall, color = n.pencil)
    }
}
