package com.akenory.planovo.ui.path

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Ranks
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.wire.ChallengeInfo
import com.akenory.planovo.core.wire.FriendCard
import com.akenory.planovo.ui.components.ChoiceRow
import com.akenory.planovo.ui.components.ChoiceWord
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.RankBadge
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors

// «Друзья» (этап 21, доска «Друзья»): только ранги и шаги — без сумм. Дружат семьи; рейтинг «По рангу» и
// «Шаги за месяц»; вызов месяца — «держится» или «сорвался»; приглашение кодом, как в семью.

/** Что делать с экрана «Друзья». */
class FriendsActions(
    val onSort: (FriendsSort) -> Unit = {},
    val onSharing: (Boolean) -> Unit = {},
    val onInvite: () -> Unit = {},
    val onShareInvite: (String) -> Unit = {},
    val onCode: (String) -> Unit = {},
    val onAccept: () -> Unit = {},
    val onRemove: (Long) -> Unit = {},
    val onChallengeText: (String) -> Unit = {},
    val onCreateChallenge: () -> Unit = {},
    val onJoin: (Long) -> Unit = {},
    val onFailed: (Long, Boolean) -> Unit = { _, _ -> },
    val onOpenFamily: () -> Unit = {},
    val onSharePicture: () -> Unit = {},
)

/** «Шаг 4 из 17» для строки рейтинга. */
fun friendStatus(c: FriendCard): String =
    "${Ranks.name(c.rank)} · " + if (c.stepsTotal > 0) "шаг ${minOf(c.stepsDone + 1, c.stepsTotal)} из ${c.stepsTotal}" else "ранг ${c.rank}"

fun monthText(n: Int): String = if (n <= 0) "" else "+$n ${Words.plural(n, "шаг", "шага", "шагов")}"

@Composable
fun FriendsContent(ui: FriendsUi, actions: FriendsActions, shareCard: @Composable () -> Unit = {}) {
    val n = LocalNotebook.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Только ранги и шаги — без сумм", style = MaterialTheme.typography.bodyMedium, color = n.pencil)

        if (!ui.inFamily) {
            Sticky(Modifier.fillMaxWidth()) {
                Text("Друзья — у семьи", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    "Ранг у семьи общий, поэтому друзьями становятся семьи. Войдите и создайте семью — можно из одного человека.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                PenButton(onClick = actions.onOpenFamily) { Text("Открыть «Семью»") }
            }
            return@Column
        }

        ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = LocalSemanticColors.current.critical) }

        // Карточка для друзей и «Поделиться картинкой».
        shareCard()
        OutlineButton(onClick = actions.onSharePicture, modifier = Modifier.fillMaxWidth()) { Text("Поделиться картинкой") }

        val info = ui.info
        Text("Показываться друзьям", style = MaterialTheme.typography.bodyLarge)
        ChoiceRow {
            ChoiceWord(selected = info?.sharing == true, onClick = { actions.onSharing(true) }) { Text("Да") }
            ChoiceWord(selected = info?.sharing == false, onClick = { actions.onSharing(false) }) { Text("Нет") }
        }

        // Рейтинг.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle("Рейтинг")
            ChoiceRow {
                ChoiceWord(selected = ui.sort == FriendsSort.RANK, onClick = { actions.onSort(FriendsSort.RANK) }) { Text("По рангу") }
                ChoiceWord(selected = ui.sort == FriendsSort.MONTH, onClick = { actions.onSort(FriendsSort.MONTH) }) { Text("Шаги за месяц") }
            }
            val cards = info?.cards.orEmpty().let { list ->
                when (ui.sort) {
                    FriendsSort.RANK -> list.sortedWith(compareByDescending<FriendCard> { it.rank }.thenByDescending { it.stepsDone })
                    FriendsSort.MONTH -> list.sortedWith(compareByDescending<FriendCard> { it.monthSteps }.thenByDescending { it.rank })
                }
            }
            if (ui.loading && info == null) Text("Загружаю…", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            if (info != null && cards.none { !it.me }) {
                Text("Пока никого — пригласите друга кодом.", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            }
            cards.forEachIndexed { i, c -> FriendRow(i + 1, c, actions) }
        }

        // Вызовы месяца.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle("Вызовы")
            info?.challenges.orEmpty().forEach { ChallengeCard(it, info?.cards.orEmpty(), actions) }
            WriteField(
                value = ui.challenge,
                onValueChange = actions.onChallengeText,
                label = { Text("Свой вызов на месяц") },
                placeholder = { Text("например, без доставки еды") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlineButton(onClick = actions.onCreateChallenge, enabled = ui.challenge.isNotBlank()) { Text("Бросить вызов") }
        }

        // Приглашения.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle("Пригласить")
            val invite = ui.invite
            if (invite == null) {
                InkButton(onClick = actions.onInvite, modifier = Modifier.fillMaxWidth()) { Text("Пригласить друга") }
            } else {
                val code = invite.code.chunked(3).joinToString(" ")
                Text("Код для друга: $code", style = MaterialTheme.typography.titleMedium)
                Text("Действует 7 дней, подходит один раз.", style = MaterialTheme.typography.bodySmall, color = n.pencil)
                InkButton(
                    onClick = {
                        actions.onShareInvite(
                            "Давай дружить в Planovo — видны только ранги и шаги, без сумм. Код $code: «Путь» → «Друзья» → " +
                                "«У меня есть код».\n${invite.link}",
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Отправить код") }
            }
            WriteField(
                value = ui.code,
                onValueChange = actions.onCode,
                label = { Text("У меня есть код") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlineButton(onClick = actions.onAccept, enabled = ui.code.length == 6) { Text("Принять") }
        }

        Text(
            "Друзья не видят ни сумм, ни долгов, ни трат. Ранг у семьи общий. Не хотите — «Показываться друзьям: нет».",
            style = MaterialTheme.typography.bodySmall,
            color = n.pencil,
        )
    }
}

@Composable
private fun FriendRow(place: Int, c: FriendCard, actions: FriendsActions) {
    val n = LocalNotebook.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(if (c.me) n.highlight else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(16.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("$place", style = MaterialTheme.typography.titleSmall, color = n.pencil, textAlign = TextAlign.Center, modifier = Modifier.width(18.dp))
        RankBadge(c.rank, size = 44.dp, describe = false)
        Column(Modifier.weight(1f)) {
            Text(if (c.me) "${c.name} (вы)" else c.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
            Text(friendStatus(c), style = MaterialTheme.typography.bodySmall, color = n.pencil)
        }
        Text(monthText(c.monthSteps), style = MaterialTheme.typography.labelMedium, color = LocalSemanticColors.current.good)
        if (!c.me) PenButton(onClick = { actions.onRemove(c.family) }) { Text("Убрать") }
    }
}

@Composable
private fun ChallengeCard(ch: ChallengeInfo, cards: List<FriendCard>, actions: FriendsActions) {
    val n = LocalNotebook.current
    val myFamily = cards.firstOrNull { it.me }?.family
    val me = ch.members.firstOrNull { it.family == myFamily }
    Sticky(Modifier.fillMaxWidth(), border = n.pencil) {
        Text("Вызов: ${ch.title}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        val others = ch.members.filter { it.family != myFamily }
        if (others.isNotEmpty()) {
            Text(
                others.joinToString(" · ") { "${it.name} — ${if (it.failed) "сорвался" else "держится"}" },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text("Друзья увидят только «держится» или «сорвался».", style = MaterialTheme.typography.bodySmall, color = n.pencil)
        if (me == null) {
            InkButton(onClick = { actions.onJoin(ch.id) }, modifier = Modifier.padding(top = 4.dp)) { Text("Принять") }
        } else {
            ChoiceRow {
                ChoiceWord(selected = !me.failed, onClick = { actions.onFailed(ch.id, false) }) { Text("Держимся") }
                ChoiceWord(selected = me.failed, onClick = { actions.onFailed(ch.id, true) }) { Text("Сорвались") }
            }
        }
    }
}
