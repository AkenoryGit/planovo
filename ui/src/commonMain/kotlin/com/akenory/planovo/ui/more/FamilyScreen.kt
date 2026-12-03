@file:OptIn(ExperimentalLayoutApi::class)

package com.akenory.planovo.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.wire.AccountInfo
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.ui.Fmt
import com.akenory.planovo.ui.components.AppleSignInButton
import com.akenory.planovo.ui.components.InkButton
import com.akenory.planovo.ui.components.InkButtons
import com.akenory.planovo.ui.components.NoteDialog
import com.akenory.planovo.ui.components.OutlineButton
import com.akenory.planovo.ui.components.PenButton
import com.akenory.planovo.ui.components.SectionTitle
import com.akenory.planovo.ui.components.Sticky
import com.akenory.planovo.ui.components.WriteField
import com.akenory.planovo.ui.components.largeFont
import com.akenory.planovo.ui.theme.LocalNotebook
import com.akenory.planovo.ui.theme.LocalSemanticColors
import com.akenory.planovo.ui.theme.MoneyText
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/** Действия экрана «Семья» (на телефоне — [FamilyModel], в снимках — ничего). */
class FamilyActions(
    val setEmail: (String) -> Unit = {},
    val setCode: (String) -> Unit = {},
    val setName: (String) -> Unit = {},
    val requestCode: () -> Unit = {},
    val signIn: () -> Unit = {},
    val changeEmail: () -> Unit = {},
    val createFamily: () -> Unit = {},
    val setInviteCode: (String) -> Unit = {},
    val joinFamily: () -> Unit = {},
    val loadFamilyData: () -> Unit = {},
    val invite: () -> Unit = {},
    val share: (InviteInfo) -> Unit = {},
    val syncNow: () -> Unit = {},
    val leave: () -> Unit = {},
    val removeMember: (Long) -> Unit = {},
    val deleteFamily: () -> Unit = {},
    val deleteAccount: () -> Unit = {},
    val report: () -> Unit = {},
    /** «Вход с Apple»; null — кнопки нет (Android). */
    val apple: (() -> Unit)? = null,
    /** Сохранить имя из черновика (вошли без имени). */
    val saveName: () -> Unit = {},
) {
    companion object {
        fun of(model: FamilyModel, shareReport: (String) -> Unit = {}, share: (InviteInfo) -> Unit) = FamilyActions(
            setEmail = model::setEmail,
            setCode = model::setCode,
            setName = model::setName,
            requestCode = model::requestCode,
            signIn = model::signIn,
            changeEmail = model::changeEmail,
            createFamily = model::createFamily,
            setInviteCode = model::setInviteCode,
            joinFamily = model::joinFamily,
            loadFamilyData = model::loadFamilyData,
            invite = model::invite,
            share = share,
            syncNow = model::syncNow,
            leave = model::leaveFamily,
            removeMember = model::removeMember,
            deleteFamily = model::deleteFamily,
            deleteAccount = model::deleteAccount,
            report = { model.report(shareReport) },
            apple = if (model.canUseApple) model::signInWithApple else null,
            saveName = model::saveName,
        )
    }
}

/**
 * «Ещё» → «Семья» (шаги 11.1 и 11.3 ТЗ «Planovo для двоих», вид «Тетрадь»): вход по коду на почту; создать семью
 * из своих данных или войти по приглашению; в семье — участники, приглашение для второго человека и обмен;
 * выйти из семьи, убрать участника и удалить семью (создатель), удалить аккаунт, «Сообщить о проблеме».
 * На iPhone ещё «Вход с Apple» (шаг 12.4) — системной кнопкой Apple над входом по почте.
 * Опасное (замена данных телефона данными семьи, выход, удаление) — только после вопроса.
 * [now] — для «сегодня в 17:42» (в снимках — постоянное). [canCreate] — есть свои данные (на первом запуске
 * их нет: создать семью не из чего, можно только войти по приглашению).
 */
@Composable
fun FamilyContent(ui: FamilyUi, actions: FamilyActions, now: Long = Clock.System.now().toEpochMilliseconds(), canCreate: Boolean = true) {
    val n = LocalNotebook.current
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    val owner = ui.family?.members?.firstOrNull { it.id == ui.account?.id }?.owner == true

    when (ui.phase) {
        FamilyPhase.SIGNED_OUT -> SignInPart(ui, actions)
        FamilyPhase.NO_FAMILY -> {
            if (canCreate) {
                Part("Новая семья") {
                    Hint("Данные этого телефона станут общими — второй человек увидит и сможет править то же самое. Перед этим сохраню копию.")
                    InkButton(onClick = actions.createFamily, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Создать семью из моих данных")
                    }
                }
            }
            Part("По приглашению") {
                Hint("Код из 6 цифр даст тот, кто создал семью. Данные этого телефона заменятся данными семьи, копия текущих сохранится.")
                InviteCodeField(ui, actions) { confirm = JOIN }
                OutlineButton(onClick = { confirm = JOIN }, enabled = !ui.busy && ui.inviteCode.length == 6, modifier = Modifier.fillMaxWidth()) {
                    Text("Войти в семью")
                }
            }
            AccountPart(ui, actions) { confirm = DELETE_ACCOUNT }
        }
        FamilyPhase.FAMILY_ELSEWHERE -> {
            Part("Данные семьи") {
                if (ui.family?.head == 0L && canCreate) {
                    // Семья создана, а данные ещё не ушли (оборвалось) — их можно отправить с этого телефона.
                    Hint("Семья создана, но данных в ней ещё нет. Данные этого телефона станут общими; копия сохранится.")
                    InkButton(onClick = actions.createFamily, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Отправить в семью мои данные")
                    }
                } else {
                    Hint("Вы в семье, а на этом телефоне — свои данные. Загрузите данные семьи: текущие сохранятся в копию.")
                    InkButton(onClick = { confirm = LOAD }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Загрузить данные семьи")
                    }
                }
            }
            AccountPart(ui, actions) { confirm = DELETE_ACCOUNT }
        }
        FamilyPhase.IN_FAMILY -> {
            Part("Участники") {
                ui.family?.members?.forEach { m ->
                    val me = m.id == ui.account?.id
                    val notes = listOfNotNull("вы".takeIf { me }, "создатель".takeIf { m.owner }).joinToString(", ")
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(m.name.ifBlank { "без имени" }, style = MaterialTheme.typography.bodyLarge, color = n.text, modifier = Modifier.weight(1f))
                        if (notes.isNotEmpty()) Text(notes, style = MaterialTheme.typography.bodyMedium, color = n.pencil)
                        // Создатель может убрать другого участника — после вопроса.
                        if (owner && !me) {
                            PenButton(onClick = { removing = m.id }, enabled = !ui.busy, colors = InkButtons.danger()) { Text("Убрать") }
                        }
                    }
                } ?: Hint("Участники появятся, когда будет связь.")
                SyncLine(ui, now, actions)
            }
            Part("Пригласить") {
                Hint("Второму человеку: поставить Planovo, войти по почте и ввести код в «Ещё» → «Семья». Код действует сутки, один раз.")
                val invite = ui.invite
                if (invite == null) {
                    InkButton(onClick = actions.invite, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) { Text("Получить код приглашения") }
                } else {
                    InviteNote(invite, actions)
                }
            }
            Part("Выход из семьи") {
                Hint(
                    if (owner) {
                        "Выйти — данные останутся на этом телефоне, обмен выключится; семья останется у остальных. " +
                            "Удалить семью — журнал семьи сотрётся с сервера у всех, данные останутся в телефонах."
                    } else {
                        "Данные останутся на этом телефоне, обмен выключится. Вернуться можно по новому приглашению."
                    },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PenButton(onClick = { confirm = LEAVE }, enabled = !ui.busy, colors = InkButtons.danger()) { Text("Выйти из семьи") }
                    if (owner) PenButton(onClick = { confirm = DELETE_FAMILY }, enabled = !ui.busy, colors = InkButtons.danger()) { Text("Удалить семью") }
                }
            }
            AccountPart(ui, actions) { confirm = DELETE_ACCOUNT }
        }
    }

    ui.error?.let { error ->
        Sticky(Modifier.fillMaxWidth(), border = LocalSemanticColors.current.critical) {
            Text(error, style = MaterialTheme.typography.bodyMedium, color = n.text)
        }
    }
    if (ui.busy) Text("Секунду…", style = MaterialTheme.typography.bodyMedium, color = n.pencil)

    removing?.let { id ->
        val name = ui.family?.members?.firstOrNull { it.id == id }?.name?.ifBlank { null } ?: "участника"
        Confirm(
            title = "Убрать $name из семьи?",
            text = "Обмен с телефонами $name прекратится; данные у $name останутся как есть. Вернуть — новым приглашением.",
            action = "Убрать",
            onDismiss = { removing = null },
        ) {
            removing = null
            actions.removeMember(id)
        }
    }
    when (confirm) {
        LEAVE -> Confirm(
            title = "Выйти из семьи?",
            text = "Данные останутся на этом телефоне, но правки других участников сюда больше не придут, а ваши — к ним. " +
                "Сначала отправлю то, что ещё не ушло.",
            action = "Выйти",
            onDismiss = { confirm = null },
        ) {
            confirm = null
            actions.leave()
        }
        DELETE_FAMILY -> Confirm(
            title = "Удалить семью у всех?",
            text = "Журнал семьи сотрётся с сервера, обмен выключится у всех участников. Данные останутся в каждом телефоне как есть. " +
                "Отменить нельзя.",
            action = "Удалить семью",
            onDismiss = { confirm = null },
        ) {
            confirm = null
            actions.deleteFamily()
        }
        DELETE_ACCOUNT -> Confirm(
            title = "Удалить аккаунт?",
            text = "Все ваши телефоны выйдут из аккаунта и из семьи; данные останутся в телефонах, у остальных участников — " +
                "общий бюджет. 30 дней можно передумать: войдите той же почтой — аккаунт и семья вернутся. Потом аккаунт сотрётся.",
            action = "Удалить аккаунт",
            onDismiss = { confirm = null },
        ) {
            confirm = null
            actions.deleteAccount()
        }
        JOIN, LOAD -> NoteDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (confirm == JOIN) "Войти в семью?" else "Загрузить данные семьи?") },
            text = {
                Text(
                    "Данные этого телефона заменятся данными семьи. Текущие сохранятся в «Ещё» → «Копии перед заменой» — " +
                        "их можно будет восстановить.",
                )
            },
            confirmButton = {
                InkButton(onClick = {
                    val what = confirm
                    confirm = null
                    if (what == JOIN) actions.joinFamily() else actions.loadFamilyData()
                }) { Text("Заменить") }
            },
            dismissButton = { PenButton(onClick = { confirm = null }) { Text("Не сейчас") } },
        )
    }
}

private const val JOIN = "join"
private const val LOAD = "load"
private const val LEAVE = "leave"
private const val DELETE_FAMILY = "delete-family"
private const val DELETE_ACCOUNT = "delete-account"

/** Вопрос перед опасным действием: листочек, действие — красной ручкой, «Не сейчас». */
@Composable
private fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    NoteDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { PenButton(onClick = onConfirm, colors = InkButtons.danger()) { Text(action) } },
        dismissButton = { PenButton(onClick = onDismiss) { Text("Не сейчас") } },
    )
}

/** Аккаунт: кто вошёл, «Сообщить о проблеме», «Удалить аккаунт» (требование Apple — из приложения). */
@Composable
private fun AccountPart(ui: FamilyUi, actions: FamilyActions, onDelete: () -> Unit) {
    val account = ui.account ?: return
    Part("Аккаунт") {
        AccountLine(account)
        if (account.name.isBlank()) {
            // Вошли без имени (Apple его не дал или не написали) — в семье подпись «участник семьи».
            WriteField(
                value = ui.draft.name,
                onValueChange = actions.setName,
                label = { Text("Как вас подписывать") },
                supportingText = { Text("видно в семье: «Внесла Марина»") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ui.draft.name.isNotBlank() && !ui.busy) actions.saveName() }),
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
            )
            OutlineButton(onClick = actions.saveName, enabled = ui.draft.name.isNotBlank() && !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Сохранить имя")
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PenButton(onClick = actions.report) { Text("Сообщить о проблеме") }
            PenButton(onClick = onDelete, enabled = !ui.busy, colors = InkButtons.danger()) { Text("Удалить аккаунт") }
        }
        Hint("«Сообщить о проблеме» — журнал последних обменов без сумм: пришлите его в чат.")
    }
}

/** Вход: почта → код из письма и имя (для нового аккаунта). */
@Composable
private fun SignInPart(ui: FamilyUi, actions: FamilyActions) {
    val n = LocalNotebook.current
    val d = ui.draft
    Hint(
        "Общий бюджет на двоих: у каждого свой вход, правки одного появляются у другого. " +
            "Без входа Planovo работает как сейчас — только на этом телефоне.",
    )
    if (ui.link != null) {
        Sticky(Modifier.fillMaxWidth(), border = LocalSemanticColors.current.warning) {
            Text(
                if (actions.apple != null) {
                    "Этот телефон в семье, но вход устарел. Войдите так же, как раньше (с Apple или той же почтой) — правки подождут в телефоне."
                } else {
                    "Этот телефон в семье, но вход устарел. Войдите той же почтой — правки подождут в телефоне."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = n.text,
            )
        }
    }
    Part("Вход") {
        if (!d.codeSent) {
            if (actions.apple != null) {
                AppleSignInButton(onClick = actions.apple, enabled = !ui.busy, modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp))
                Hint("Или по почте:")
            }
            WriteField(
                value = d.email,
                onValueChange = actions.setEmail,
                label = { Text("Почта") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (d.emailLooksValid && !ui.busy) actions.requestCode() }),
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
            )
            Hint("Пришлю код из 6 цифр — паролей нет.")
            InkButton(onClick = actions.requestCode, enabled = d.emailLooksValid && !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Получить код")
            }
        } else {
            Text("Код отправлен на ${d.email}", style = MaterialTheme.typography.bodyLarge, color = n.text)
            WriteField(
                value = d.code,
                onValueChange = actions.setCode,
                label = { Text("Код из письма") },
                singleLine = true,
                textStyle = MoneyText.big,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
            )
            WriteField(
                value = d.name,
                onValueChange = actions.setName,
                label = { Text("Как вас подписывать") },
                supportingText = { Text("видно в семье: «Внесла Марина»; если уже входили — можно не писать") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (d.codeComplete && !ui.busy) actions.signIn() }),
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
            )
            InkButton(onClick = actions.signIn, enabled = d.codeComplete && !ui.busy, modifier = Modifier.fillMaxWidth()) { Text("Войти") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PenButton(onClick = actions.requestCode, enabled = !ui.busy) { Text("Код ещё раз") }
                PenButton(onClick = actions.changeEmail, enabled = !ui.busy) { Text("Другая почта") }
            }
        }
    }
}

/** Поле кода приглашения: цифры моноширинным, «Готово» на клавиатуре — то же, что кнопка. */
@Composable
private fun InviteCodeField(ui: FamilyUi, actions: FamilyActions, onDone: () -> Unit) {
    WriteField(
        value = ui.inviteCode,
        onValueChange = actions.setInviteCode,
        label = { Text("Код приглашения") },
        singleLine = true,
        textStyle = MoneyText.big,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (ui.inviteCode.length == 6 && !ui.busy) onDone() }),
        modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
    )
}

/** Обмен: когда последний раз, что ждёт отправки, что мешает; «Обменяться сейчас». */
@Composable
private fun SyncLine(ui: FamilyUi, now: Long, actions: FamilyActions) {
    val n = LocalNotebook.current
    val s = ui.status
    val text = when {
        s.syncing -> "Обмен…"
        s.problem != null -> s.problem
        s.lastOk != null -> "Обмен: ${whenText(s.lastOk, now)}"
        else -> "Обмена ещё не было"
    }
    val color = when {
        s.problem != null && !s.offline -> LocalSemanticColors.current.critical
        s.problem != null -> LocalSemanticColors.current.warning
        else -> n.pencil
    }
    Column(Modifier.padding(top = 8.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
        if (ui.pending > 0) Text("Ждут отправки: ${ui.pending}", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
        PenButton(onClick = actions.syncNow, enabled = !s.syncing) { Text("Обменяться сейчас") }
    }
}

/** Приглашение: код крупно (как на бумажке), до какого времени, ссылка; «Поделиться» — мессенджер, почта. */
@Composable
private fun InviteNote(invite: InviteInfo, actions: FamilyActions) {
    val n = LocalNotebook.current
    val spaced = invite.code.chunked(3).joinToString(" ")
    Sticky(Modifier.fillMaxWidth()) {
        Text(
            spaced,
            style = MoneyText.hero,
            color = n.ink,
            modifier = Modifier.semantics { contentDescription = "Код приглашения: ${invite.code.toList().joinToString(" ")}" },
        )
        Text("действует до ${expiry(invite.expiresAt)}, один раз", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
        Text(invite.link, style = MaterialTheme.typography.bodyMedium, color = n.text, modifier = Modifier.padding(top = 4.dp))
    }
    OutlineButton(onClick = { actions.share(invite) }, modifier = Modifier.fillMaxWidth()) { Text("Поделиться") }
}

/** «Вы вошли: Дима · dima@example.ru». */
@Composable
private fun AccountLine(account: AccountInfo?) {
    account ?: return
    val n = LocalNotebook.current
    val who = account.name.ifBlank { "без имени" }
    val line = listOfNotNull(who, account.email).joinToString(" · ")
    if (largeFont()) {
        Column {
            Text("Вы вошли", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
            Text(line, style = MaterialTheme.typography.bodyLarge, color = n.text)
        }
    } else {
        Text("Вы вошли: $line", style = MaterialTheme.typography.bodyMedium, color = n.pencil)
    }
}

/** Раздел страницы: заголовок от руки и содержимое с отступами. */
@Composable
private fun Part(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        content()
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalNotebook.current.pencil)
}

/** «сегодня в 17:42», «вчера в 09:10» или «08.10.2026 17:42». */
fun whenText(millis: Long, now: Long): String {
    val zone = TimeZone.currentSystemDefault()
    val t = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
    val hm = "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
    return when (t.date) {
        today -> "сегодня в $hm"
        today.minus(1, DateTimeUnit.DAY) -> "вчера в $hm"
        else -> Fmt.dateTime(t)
    }
}

/** Срок приглашения с сервера (UTC) — по часам телефона; непонятный — как есть. */
private fun expiry(text: String): String =
    runCatching { Fmt.dateTime(Instant.parse(text).toLocalDateTime(TimeZone.currentSystemDefault())) }.getOrDefault(text)
