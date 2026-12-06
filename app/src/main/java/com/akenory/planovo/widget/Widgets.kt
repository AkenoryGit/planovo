package com.akenory.planovo.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.akenory.planovo.MainActivity
import com.akenory.planovo.PlanovoApplication
import com.akenory.planovo.R
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.calc.bottom
import com.akenory.planovo.core.calc.dayOperations
import com.akenory.planovo.core.calc.upcoming
import com.akenory.planovo.core.calc.zoneOf
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import com.akenory.planovo.notify.today
import com.akenory.planovo.ui.OpenRequest
import com.akenory.planovo.ui.components.labelOf
import com.akenory.planovo.ui.components.signed
import com.akenory.planovo.ui.edit.OpRef
import com.akenory.planovo.ui.edit.find
import com.akenory.planovo.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

// Виджеты на рабочий стол (ТЗ 8; «Графит», этап 22) — плитки: суммы — системным моноширинным (свои шрифты Glance
// не подключает), «+» — салатовый круг. С 06.12 (Дмитрий) — только крупные цифры: большой — «можно сегодня» и
// «на картах», растянутый выше — ещё сегодняшние траты с квадратиком «прошло»; малый — «можно сегодня» и
// «на картах» строкой ниже. Скрытые суммы — точки.

/** Данные виджета — из базы, на сегодня; null — данных ещё нет. */
suspend fun WidgetModel.Companion.load(context: Context): WidgetModel? {
    val app = context.applicationContext as PlanovoApplication
    val budget = app.data.repository.load() ?: return null
    return of(Forecast(budget, today()), app.hideAmounts.value)
}

/**
 * Живые данные для открытого виджета: каждая правка в базе и «глаз» сразу перерисовывают его
 * (пока Glance держит виджет, [GlanceAppWidget.provideGlance] заново не вызывается).
 */
fun WidgetModel.Companion.flow(context: Context): Flow<WidgetModel?> {
    val app = context.applicationContext as PlanovoApplication
    return combine(app.data.repository.budget, app.hideAmounts) { budget, hide ->
        budget?.let { of(Forecast(it, today()), hide) }
    }.flowOn(Dispatchers.Default)
}

/** Ключ параметра: какой экран открыть (как у уведомлений). */
private val OpenKey = ActionParameters.Key<String>(OpenRequest.EXTRA)

/** Ключ параметра: какую операцию отметить. */
private val RefKey = ActionParameters.Key<String>("planovo.op")

/** Ключ параметра: что показывал квадратик — отмечено ли «прошло» (касание ставит обратное). */
private val DoneKey = ActionParameters.Key<Boolean>("planovo.done")

private fun open(request: OpenRequest) = actionStartActivity<MainActivity>(actionParametersOf(OpenKey to request.encode()))

/**
 * Квадратик на виджете: «прошло как в плане» одним касанием, прямо с рабочего стола (ТЗ дизайна 10).
 * Ставит то, что видел человек (пустой квадратик — «прошло», с галочкой — обратно в план): если виджет
 * отстал от приложения, касание не перевернёт статус наоборот. После правки — проверка «Угрозы», как в приложении.
 */
class MarkDoneAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val ref = parameters[RefKey]?.let(::decodeRef) ?: return
        val shownDone = parameters[DoneKey] ?: false
        val app = context.applicationContext as PlanovoApplication
        val budget = runCatching { app.data.repository.load() }.getOrNull() ?: return
        val op = Forecast(budget, today()).find(ref) ?: return
        val target = if (shownDone) OpStatus.PLAN else OpStatus.FACT
        if (op.status != target) runCatching { app.data.repository.apply(budget.setStatus(op, target)) }
        runCatching { app.data.repository.load()?.let { app.checkThreat(Forecast(it, today())) } }
        runCatching { Widgets.updateAll(context) }
    }
}

// ——— Цвета: те же, что в приложении, днём и ночью ———

private val TextColor = ColorProvider(day = Palette.LightNotebook.text, night = Palette.DarkNotebook.text)
private val Pencil = ColorProvider(day = Palette.LightNotebook.pencil, night = Palette.DarkNotebook.pencil)
private val Critical = ColorProvider(day = Palette.LightSemantic.critical, night = Palette.DarkSemantic.critical)
private val Good = ColorProvider(day = Palette.LightSemantic.good, night = Palette.DarkSemantic.good)
private val SheetColor = ColorProvider(day = Palette.LightNotebook.sheet, night = Palette.DarkNotebook.sheet)
private val RuleLine = ColorProvider(day = Palette.LightNotebook.grid, night = Palette.DarkNotebook.grid)
/** Салатовая плитка малого виджета: одинаковая днём и ночью, текст на ней — тёмный. */
private val Accent = ColorProvider(day = Palette.LightNotebook.accent, night = Palette.DarkNotebook.accent)
private val OnAccent = ColorProvider(day = Palette.LightNotebook.onAccent, night = Palette.DarkNotebook.onAccent)

/** Смысловые цвета (ТЗ 7) для светлой и тёмной темы. */
private fun zoneColor(zone: Zone): ColorProvider = when (zone) {
    Zone.OK -> Good
    Zone.BELOW_MINIMUM -> ColorProvider(day = Palette.LightSemantic.warning, night = Palette.DarkSemantic.warning)
    Zone.BELOW_LIMIT -> Critical
}

private val MONTHS_SHORT = listOf("янв", "фев", "мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")
private val MONTHS_SHORT_GEN = listOf("янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")

/** «9 фев», «сегодня», «завтра»; год — только если дата дальше чем через 10 месяцев. */
private fun shortDate(d: LocalDate, today: LocalDate): String = when (val days = today.daysUntil(d)) {
    0 -> "сегодня"
    1 -> "завтра"
    else -> "${d.dayOfMonth} ${MONTHS_SHORT_GEN[d.monthNumber - 1]}" + if (d.year != today.year && days > 300) " ${d.year}" else ""
}

/** Сумма без «₽» — в строке «трудный день … · конец …» им тесно. */
private fun String.noRub(): String = removeSuffix("${Money.NBSP}₽").removeSuffix(" ₽")

/** Дата на полях: «9.10». */
private fun marginDate(d: LocalDate): String = "${d.dayOfMonth}.${d.monthNumber.toString().padStart(2, '0')}"

// ——— Размеры листа ———

/** «Графит»: отступ текста от края плитки и колонка даты у строк. */
private val TextX = 16.dp
private val DateX = 58.dp
private val SmallTextX = 14.dp

private fun mono(size: Int, color: ColorProvider, bold: Boolean = true) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium, fontFamily = FontFamily.Monospace)

private fun plain(size: Int, color: ColorProvider) = TextStyle(color = color, fontSize = size.sp)

class BigWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = runCatching { WidgetModel.load(context) }.getOrNull()
        val live = WidgetModel.flow(context).catch { emit(initial) }
        provideContent {
            val model by live.collectAsState(initial)
            BigContent(model, LocalSize.current)
        }
    }
}

class SmallWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = runCatching { WidgetModel.load(context) }.getOrNull()
        val live = WidgetModel.flow(context).catch { emit(initial) }
        provideContent {
            val model by live.collectAsState(initial)
            SmallContent(model, LocalSize.current)
        }
    }
}

class BigWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BigWidget()
}

class SmallWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SmallWidget()
}

/** Обновить все виджеты (после правки, смены дня, «глаза»). */
object Widgets {
    suspend fun updateAll(context: Context) {
        BigWidget().updateAll(context)
        SmallWidget().updateAll(context)
    }
}

/** Плитка «Графита»: скругление 24 dp, цвет [color] (обычно — плитка темы). */
@Composable
private fun Sheet(modifier: GlanceModifier = GlanceModifier, color: ColorProvider = SheetColor, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().cornerRadius(24.dp).background(color)) { content() }
}

/** «+» — салатовый круг с тёмным плюсом; касание — быстрое добавление. */
@Composable
private fun Plus() {
    Box(
        GlanceModifier.size(48.dp).background(ImageProvider(R.drawable.widget_plus), ContentScale.FillBounds).clickable(open(OpenRequest.QuickAdd)),
        contentAlignment = Alignment.Center,
    ) {
        Text("+", style = TextStyle(color = OnAccent, fontSize = 26.sp, fontWeight = FontWeight.Bold))
    }
}

/**
 * Большой виджет (06.12, Дмитрий: «мелкий текст не читаю — 1–2 цифры крупно»): слева «можно сегодня» крупно
 * на салатовой плитке, справа «на картах» и «+». Растянули выше — ещё сегодняшние траты с квадратиком «прошло».
 */
@Composable
internal fun BigContent(m: WidgetModel?, size: DpSize) {
    val context = LocalContext.current
    Sheet(GlanceModifier.clickable(open(OpenRequest.Home))) {
        if (m == null) {
            Box(GlanceModifier.fillMaxSize().padding(start = TextX, top = 16.dp)) {
                Text("Planovo: данных пока нет", style = plain(14, TextColor))
            }
            return@Sheet
        }
        val density = context.resources.displayMetrics.density
        val numbersHeight = if (size.height < 120.dp) size.height else 110.dp
        val todayRows = ((size.height.value - numbersHeight.value - 16f) / 30f).toInt().coerceIn(0, m.todayOps.size)
        Column(GlanceModifier.fillMaxSize().padding(8.dp)) {
            Row(GlanceModifier.fillMaxWidth().height(numbersHeight - 16.dp), verticalAlignment = Alignment.CenterVertically) {
                DailyTile(m, GlanceModifier.defaultWeight().fillMaxHeight())
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("На картах", style = plain(12, Pencil), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                        Plus()
                    }
                    Text(m.full(m.balance), style = mono(20, zoneColor(m.balanceZone)), maxLines = 1)
                }
            }
            if (todayRows > 0) {
                Box(GlanceModifier.fillMaxWidth().padding(start = TextX - 8.dp, top = 8.dp, end = 4.dp)) {
                    Spacer(GlanceModifier.fillMaxWidth().height(1.dp).background(RuleLine))
                }
                m.todayOps.take(todayRows).forEachIndexed { i, op -> TodayRow(m, op, showDate = i == 0, density = density) }
            }
        }
    }
}

/** «Можно сегодня» крупно на салатовой плитке; урезано до нуля или перерасход — обычная плитка, сумма оранжевым. */
@Composable
private fun DailyTile(m: WidgetModel, modifier: GlanceModifier) {
    val d = m.daily
    val warn = d == null || d.overPlan || d.overToday || d.perDay == Money.ZERO
    val ink = if (warn) TextColor else OnAccent
    Box(modifier.cornerRadius(18.dp).background(if (warn) RuleLine else Accent).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
        Column {
            if (d == null) {
                Text("на картах", style = plain(12, ink), maxLines = 1)
                Text(m.full(m.balance), style = mono(24, zoneColor(m.balanceZone)), maxLines = 1)
            } else {
                Text("можно сегодня", style = plain(12, ink), maxLines = 1)
                val left = if (d.overPlan || d.overToday) Money.ZERO else d.todayLeft
                Text(m.full(left), style = mono(28, if (warn) zoneColor(Zone.BELOW_MINIMUM) else OnAccent), maxLines = 1)
                d.daysToIncome?.let { Text("до дохода $it дн", style = plain(11, ink), maxLines = 1) }
            }
        }
    }
}

/** Дата слева у строки — серым моноширинным («9.10»); TalkBack читает «9 октября». */
@Composable
private fun MarginDate(date: LocalDate?, @Suppress("UNUSED_PARAMETER") density: Float) {
    Box(GlanceModifier.width(DateX).fillMaxHeight().padding(start = TextX), contentAlignment = Alignment.CenterStart) {
        if (date != null) {
            Text(
                marginDate(date),
                style = mono(12, Pencil, bold = false),
                maxLines = 1,
                modifier = GlanceModifier.semantics { contentDescription = Words.dayMonth(date) },
            )
        }
    }
}

/** Сегодняшняя операция: квадратик (касание — «прошло» / обратно в план), название, сумма. */
@Composable
private fun TodayRow(m: WidgetModel, op: WidgetOp, showDate: Boolean, density: Float) {
    Row(
        GlanceModifier.fillMaxWidth().height(30.dp).clickable(open(OpenRequest.Feed(m.today))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarginDate(if (showDate) m.today else null, density)
        Box(
            GlanceModifier.size(30.dp).clickable(actionRunCallback<MarkDoneAction>(actionParametersOf(RefKey to op.ref, DoneKey to op.done))),
            contentAlignment = Alignment.CenterStart,
        ) {
            Image(
                provider = ImageProvider(if (op.done) R.drawable.widget_box_done else R.drawable.widget_box),
                contentDescription = if (op.done) "прошло — вернуть в план" else "отметить: прошло",
                modifier = GlanceModifier.size(22.dp),
            )
        }
        Text(
            op.title + if (op.done) "" else " · по плану",
            style = plain(14, if (op.done) Pencil else TextColor),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        Text(" " + m.money(op.amount, showPlus = op.income), style = mono(13, if (op.income) Good else TextColor), maxLines = 1)
    }
}

/**
 * Малый виджет: «можно сегодня» крупно на салатовой плитке, под ним — «на картах» (06.12, Дмитрий).
 * Нет суммы на день (нет раздела повседневных трат) — крупно «на картах».
 */
@Composable
internal fun SmallContent(m: WidgetModel?, @Suppress("UNUSED_PARAMETER") size: DpSize) {
    val d = m?.daily
    val warn = m != null && (d == null && m.balanceZone != Zone.OK || d != null && (d.overPlan || d.overToday || d.perDay == Money.ZERO))
    val main = if (warn) TextColor else OnAccent
    Sheet(GlanceModifier.clickable(open(OpenRequest.Home)), color = if (warn) SheetColor else Accent) {
        Column(
            GlanceModifier.fillMaxSize().padding(start = SmallTextX, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (m == null) {
                Text("Planovo", style = plain(14, main))
                return@Column
            }
            if (d == null) {
                Text("на картах", style = plain(11, main), maxLines = 1)
                Text(m.full(m.balance), style = mono(24, if (warn) zoneColor(m.balanceZone) else OnAccent), maxLines = 1)
            } else {
                Text("можно сегодня", style = plain(11, main), maxLines = 1)
                val left = if (d.overPlan || d.overToday) Money.ZERO else d.todayLeft
                Text(m.full(left), style = mono(24, if (warn) zoneColor(Zone.BELOW_MINIMUM) else OnAccent), maxLines = 1)
                Row(GlanceModifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("на картах ", style = plain(11, main), maxLines = 1)
                    Text(m.money(m.balance), style = mono(11, if (warn) zoneColor(m.balanceZone) else OnAccent), maxLines = 1)
                }
            }
        }
    }
}

/** Тёмная ли сейчас тема у виджета (для картинок, которые не перекрашиваются). */
internal fun Context.isNight(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
