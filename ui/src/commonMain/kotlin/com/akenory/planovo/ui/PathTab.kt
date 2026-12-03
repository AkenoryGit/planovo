package com.akenory.planovo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.dp
import com.akenory.planovo.core.calc.Advice
import com.akenory.planovo.core.calc.Ranks
import com.akenory.planovo.core.calc.advices
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.ui.path.AdviceActions
import com.akenory.planovo.ui.path.AdviceContent
import com.akenory.planovo.core.calc.newLoan
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.edit.addOneOff
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.putToCushion
import com.akenory.planovo.core.edit.reachRank
import com.akenory.planovo.core.edit.returnPlan
import com.akenory.planovo.core.edit.takeFromCushion
import com.akenory.planovo.core.edit.thinkFirst
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.ui.components.InkIconButton
import com.akenory.planovo.ui.components.PaperColumn
import com.akenory.planovo.ui.components.ScreenTitle
import com.akenory.planovo.ui.components.sheetText
import com.akenory.planovo.ui.more.CushionDraft
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.more.GoalsContent
import com.akenory.planovo.ui.path.CushionActions
import com.akenory.planovo.ui.path.CushionContent
import com.akenory.planovo.ui.path.CushionTakeContent
import com.akenory.planovo.ui.path.LevelUpContent
import com.akenory.planovo.ui.path.LoansActions
import com.akenory.planovo.ui.path.LoansContent
import com.akenory.planovo.ui.path.NewLoanContent
import com.akenory.planovo.ui.path.PathActions
import com.akenory.planovo.ui.path.PathContent
import com.akenory.planovo.ui.path.RanksContent
import com.akenory.planovo.ui.path.ShareCard
import com.akenory.planovo.ui.path.TakeActions
import com.akenory.planovo.ui.theme.LocalNotebook
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.akenory.planovo.core.calc.monthSteps
import com.akenory.planovo.core.wire.FriendCardRequest
import com.akenory.planovo.ui.path.FriendsActions
import com.akenory.planovo.ui.path.FriendsContent
import com.akenory.planovo.ui.path.FriendsModel
import com.akenory.planovo.ui.path.FriendsUi

/**
 * Вкладка «Путь» (этап 15б и 17): сам путь и его страницы — ранги, подушка, «взять из подушки», новый ранг,
 * кредиты, новый кредит, «Цели» подробно. Правки — через [editor] (с «Отменить»).
 */
@Composable
internal fun PathTab(
    state: AppState.Ready,
    page: PathPage?,
    onPage: (PathPage?) -> Unit,
    onBack: () -> Unit,
    wide: Boolean,
    editor: Editor,
    cushionDraft: CushionDraft?,
    familyNames: String?,
    platform: PlatformUi,
    onOpenMore: (() -> Unit)?,
    onOpenPurchases: (Purchase?) -> Unit,
    hiddenAdvice: Set<String> = emptySet(),
    onHideAdvice: (id: String, later: Boolean) -> Unit = { _, _ -> },
    /** «Друзья» (этап 21): модель — у семьи; null — без сервера (ссылки нет). */
    friends: FriendsModel? = null,
    onOpenFamily: () -> Unit = {},
) {
    val budget = state.forecast.budget
    val today = state.today
    val path = state.path
    val advices = remember(state.forecast, state.goals, path, hiddenAdvice) { state.forecast.advices(state.goals, path, hiddenAdvice) }
    when (page) {
        null -> PaperColumn(maxWidth = if (wide) 1000.dp else 720.dp) {
            ScreenTitle(if (familyNames != null) "Путь семьи" else "Мой путь", subtitle = path.title) {
                if (onOpenMore != null) InkIconButton(Icons.Filled.Menu, contentDescription = "Ещё: настройки, отчёты, семья", onClick = onOpenMore)
            }
            Column(Modifier.sheetText().padding(top = 8.dp, bottom = 16.dp)) {
                PathContent(
                    budget, path, state.goals,
                    PathActions(
                        onRanks = { onPage(PathPage.RANKS) },
                        onCushion = { onPage(PathPage.CUSHION) },
                        onLoans = { onPage(PathPage.LOANS) },
                        onLevelUp = { onPage(PathPage.LEVEL_UP) },
                    ),
                )
                com.akenory.planovo.ui.components.MoreLink(
                    if (advices.items.isEmpty()) "Советы" else "Советы: ${advices.items.size}",
                    onClick = { onPage(PathPage.ADVICE) },
                )
                if (friends != null) {
                    com.akenory.planovo.ui.components.MoreLink("Друзья: ранги без сумм", onClick = { onPage(PathPage.FRIENDS) })
                }
                com.akenory.planovo.ui.components.MoreLink("Цели подробно: долги, подушка, копилки", onClick = { onPage(PathPage.GOALS) })
                Spacer(Modifier.height(24.dp))
            }
        }
        PathPage.RANKS -> ScrollPage(wide, "Ранги", onBack = onBack) { RanksContent(path.rank) }
        PathPage.CUSHION -> ScrollPage(wide, "Подушка", onBack = onBack) {
            CushionContent(
                state.forecast, path,
                CushionActions(
                    onTake = { onPage(PathPage.TAKE) },
                    onPut = { m -> editor.apply("Положили в подушку", today) { putToCushion(m, today) } },
                    onReturnPlan = { need, pace -> editor.apply("Возврат в подушку — в плане", pace.first) { returnPlan(need, pace) } },
                    onSetCushion = { onPage(PathPage.GOALS) },
                ),
            )
        }
        PathPage.TAKE -> ScrollPage(wide, "Взять из подушки", onBack = onBack) {
            CushionTakeContent(
                state.forecast, path,
                TakeActions(
                    onTake = { amount, reason, note ->
                        editor.apply("Взяли из подушки", today) { takeFromCushion(amount, today, reason, note) }
                        onPage(PathPage.CUSHION)
                    },
                    onThink = { title, amount, category ->
                        editor.apply("Покупка подождёт в «Покупках»", today) { thinkFirst(title, amount, category, today) }
                        onPage(PathPage.CUSHION)
                    },
                ),
            )
        }
        PathPage.LEVEL_UP -> {
            val up = path.levelUp ?: path.rank
            val nextStep = remember(budget, up) { budget.apply(budget.reachRank(up, today)).path(today).steps?.size }
            val layer = rememberGraphicsLayer()
            val scope = rememberCoroutineScope()
            ScrollPage(wide, "Новый ранг", onBack = onBack) {
                LevelUpContent(
                    rank = up,
                    nextStep = nextStep,
                    onForward = {
                        if (path.levelUp != null) editor.apply("Новый ранг: «${Ranks.name(up)}»", today) { reachRank(up, today) }
                        onPage(null)
                    },
                    onShare = {
                        scope.launch {
                            val picture = layer.toImageBitmap()
                            platform.sharePicture(picture, (familyNames ?: "Мы") + " теперь — «${Ranks.name(up)}». Planovo")
                        }
                    },
                )
                Text("Так будет выглядеть картинка — без сумм:", style = MaterialTheme.typography.bodySmall, color = LocalNotebook.current.pencil)
                ShareCard(
                    up, familyNames,
                    Modifier.drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    },
                )
            }
        }
        PathPage.LOANS -> ScrollPage(wide, "Кредиты", onBack = onBack) {
            LoansContent(
                state.forecast, state.goals,
                LoansActions(
                    onNew = { onPage(PathPage.NEW_LOAN) },
                    onOpen = { editor.openDebt(budget, it) },
                    onEarly = { category, date, amount ->
                        editor.apply("Досрочный платёж — в плане", date) { addOneOff(date, amount, category, "Досрочный платёж", today) }
                    },
                ),
            )
        }
        PathPage.NEW_LOAN -> ScrollPage(wide, "Новый кредит", onBack = onBack) {
            NewLoanContent(state.forecast) { i ->
                editor.apply("Новый кредит", i.firstPayment ?: today) {
                    newLoan(i.name, i.kind, i.balance, i.balanceDate, i.rate, i.payment, i.firstPayment, i.months, i.amount, i.issued, i.linkRule)
                }
                onPage(PathPage.LOANS)
            }
        }
        PathPage.ADVICE -> ScrollPage(wide, "Советы", onBack = onBack) {
            AdviceContent(
                advices,
                AdviceActions(
                    onApply = { a, amount ->
                        when (a) {
                            is Advice.Freed -> editor.apply("Платёж — на «${a.to.name}»", a.freeFrom) { a.change }
                            is Advice.Cushion -> editor.apply("Подушка — в плане", a.pace.first) { a.change }
                            is Advice.Overspend -> {
                                val from = today.yearMonth.plusMonths(1).firstDay
                                editor.apply("План «${a.name}» поменян", from) {
                                    a.change(this, amount ?: a.realistic, from) ?: com.akenory.planovo.core.edit.Change()
                                }
                            }
                        }
                    },
                    onHide = { a, later -> onHideAdvice(a.id, later) },
                ),
            )
        }
        PathPage.FRIENDS -> {
            val layer = rememberGraphicsLayer()
            val scope = rememberCoroutineScope()
            val model = friends
            val ui = model?.ui?.collectAsState()?.value ?: FriendsUi()
            LaunchedEffect(model, path) {
                model?.open(
                    FriendCardRequest(
                        name = model.defaultName(),
                        rank = path.rank,
                        stepsDone = path.steps?.done ?: 0,
                        stepsTotal = path.steps?.total ?: 0,
                        month = today.yearMonth.toString(),
                        monthSteps = budget.monthSteps(today),
                    ),
                    today.yearMonth.toString(),
                )
            }
            ScrollPage(wide, "Друзья", onBack = onBack) {
                FriendsContent(
                    ui,
                    FriendsActions(
                        onSort = { model?.setSort(it) },
                        onSharing = { model?.setSharing(it) },
                        onInvite = { model?.invite() },
                        onShareInvite = platform.shareText,
                        onCode = { model?.setCode(it) },
                        onAccept = { model?.accept() },
                        onRemove = { model?.remove(it) },
                        onChallengeText = { model?.setChallenge(it) },
                        onCreateChallenge = { model?.createChallenge() },
                        onJoin = { model?.join(it) },
                        onFailed = { id, failed -> model?.setFailed(id, failed) },
                        onOpenFamily = onOpenFamily,
                        onSharePicture = {
                            scope.launch {
                                val picture = layer.toImageBitmap()
                                platform.sharePicture(picture, (familyNames ?: "Мы") + " — «${Ranks.name(path.rank)}». Planovo")
                            }
                        },
                    ),
                    shareCard = {
                        ShareCard(
                            path.rank, familyNames,
                            Modifier.drawWithContent {
                                layer.record { this@drawWithContent.drawContent() }
                                drawLayer(layer)
                            },
                        )
                    },
                )
            }
        }
        PathPage.GOALS -> ScrollPage(wide, "Цели", onBack = onBack, fullWidth = true) {
            GoalsContent(
                state.forecast,
                state.goals,
                cushionDraft,
                editor,
                onOpenPurchase = { onOpenPurchases(it) },
                onOpenPurchases = { onOpenPurchases(null) },
            )
        }
    }
}

