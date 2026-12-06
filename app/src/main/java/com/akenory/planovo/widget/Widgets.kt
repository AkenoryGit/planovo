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

/** Крупная сумма: жирный обычный шрифт — у моноширинного пробел между тысячами широкий, как цифра (06.12). */
private fun big(size: Int, color: ColorProvider) = TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.Bold)

/**
 * Размер шрифта, при котором [text] займёт место [width] × [height] (06.12, Дмитрий: «большая площадь почти пустая,
 * цифры мелкие»). Ширина знаков жирного Roboto в долях кегля: цифра ≈ 0,58, пробел ≈ 0,26, ₽ и минус ≈ 0,62.
 * Кегль в sp растёт вместе с крупным шрифтом телефона — делим на него, чтобы сумма не вылезала.
 */
internal fun fitSp(text: String, width: Dp, height: Dp, fontScale: Float, max: Int = 96, min: Int = 14): Int {
    val ems = text.sumOf { c ->
        when {
            c.isDigit() -> 0.58
            c == ' ' || c == '\u00A0' || c == '\u2009' || c == '\u202F' -> 0.26
            c == '.' || c == ',' -> 0.28
            else -> 0.62
        }
    }.coerceAtLeast(1.0)
    val byWidth = width.value / ems
    val byHeight = height.value / 1.2
    return (minOf(byWidth, byHeight) / fontScale.coerceAtLeast(0.5f)).toInt().coerceIn(min, max)
}

@Composable
private fun fontScale(): Float = LocalContext.current.resources.configuration.fontScale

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
 * Большой виджет (06.12, Дмитрий: «мелкий текст не читаю — 1–2 цифры крупно»; «площадь пустая — крупнее»): слева
 * «сегодня» на салатовой плитке, справа «на картах» и «+»; суммы занимают всё место ([fitSp]). Самый большой
 * (от 4 × 3) — ещё сегодняшние траты с кружком «прошло».
 */
@Composable
internal fun BigContent(m: WidgetModel?, size: DpSize) {
    Sheet(GlanceModifier.clickable(open(OpenRequest.Home))) {
        if (m == null) {
            Box(GlanceModifier.fillMaxSize().padding(start = TextX, top = 16.dp)) {
                Text("Planovo: данных пока нет", style = plain(16, TextColor))
            }
            return@Sheet
        }
        val scale = fontScale()
        val tall = size.height >= 230.dp
        val numbersHeight = if (tall) (size.height * 0.5f).coerceIn(120.dp, 170.dp) else size.height
        val todayRows = if (!tall) 0 else ((size.height.value - numbersHeight.value - 8f) / 48f).toInt().coerceIn(0, m.todayOps.size)
        val inner = numbersHeight - 16.dp
        val half = (size.width - 16.dp - 8.dp) / 2
        val label = (inner.value * 0.13f / scale).toInt().coerceIn(14, 22)
        Column(GlanceModifier.fillMaxSize().padding(8.dp)) {
            Row(GlanceModifier.fillMaxWidth().height(inner), verticalAlignment = Alignment.CenterVertically) {
                DailyTile(m, GlanceModifier.width(half).fillMaxHeight(), half - 28.dp, inner, label, scale)
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("на картах", style = plain(label, Pencil), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                        Plus()
                    }
                    val text = m.full(m.balance).noRub()
                    Text(text, style = big(fitSp(text, half - 12.dp, inner * 0.45f, scale), zoneColor(m.balanceZone)), maxLines = 1)
                }
            }
            if (todayRows > 0) {
                Spacer(GlanceModifier.height(4.dp))
                m.todayOps.take(todayRows).forEach { op -> TodayRow(m, op) }
            }
        }
    }
}

/** «Сегодня» крупно на салатовой плитке; урезано до нуля или перерасход — серая плитка, сумма оранжевым. */
@Composable
private fun DailyTile(m: WidgetModel, modifier: GlanceModifier, textWidth: Dp, height: Dp, label: Int, scale: Float) {
    val d = m.daily
    val warn = d == null || d.overPlan || d.overToday || d.perDay == Money.ZERO
    val ink = if (warn) TextColor else OnAccent
    Box(modifier.cornerRadius(18.dp).background(if (warn) RuleLine else Accent).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
        Column {
            val (word, text, color) = if (d == null) {
                Triple("на картах", m.full(m.balance), zoneColor(m.balanceZone))
            } else {
                val left = if (d.overPlan || d.overToday) Money.ZERO else d.todayLeft
                Triple("сегодня", m.full(left), if (warn) zoneColor(Zone.BELOW_MINIMUM) else OnAccent)
            }
            Text(word, style = plain(label, ink), maxLines = 1)
            Text(text, style = big(fitSp(text, textWidth, height * 0.55f, scale), color), maxLines = 1)
        }
    }
}

/** Сегодняшняя трата: кружок (касание — «прошло» / обратно в план), название, сумма — крупно. */
@Composable
private fun TodayRow(m: WidgetModel, op: WidgetOp) {
    Row(
        GlanceModifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp).clickable(open(OpenRequest.Feed(m.today))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            GlanceModifier.size(40.dp).clickable(actionRunCallback<MarkDoneAction>(actionParametersOf(RefKey to op.ref, DoneKey to op.done))),
            contentAlignment = Alignment.CenterStart,
        ) {
            Image(
                provider = ImageProvider(if (op.done) R.drawable.widget_box_done else R.drawable.widget_box),
                contentDescription = if (op.done) "прошло — вернуть в план" else "отметить: прошло",
                modifier = GlanceModifier.size(24.dp),
            )
        }
        Text(op.title, style = plain(19, if (op.done) Pencil else TextColor), maxLines = 1, modifier = GlanceModifier.defaultWeight())
        Text(" " + m.money(op.amount, showPlus = op.income).noRub(), style = big(20, if (op.income) Good else TextColor), maxLines = 1)
    }
}

/** Малый виджет: только «сегодня» и сумма во всё место (06.12); нет суммы на день — «на картах». */
@Composable
internal fun SmallContent(m: WidgetModel?, size: DpSize) {
    val d = m?.daily
    val warn = m != null && (d == null && m.balanceZone != Zone.OK || d != null && (d.overPlan || d.overToday || d.perDay == Money.ZERO))
    val main = if (warn) TextColor else OnAccent
    val scale = fontScale()
    val label = (size.height.value * 0.13f / scale).toInt().coerceIn(13, 20)
    Sheet(GlanceModifier.clickable(open(OpenRequest.Home)), color = if (warn) SheetColor else Accent) {
        Column(
            GlanceModifier.fillMaxSize().padding(start = SmallTextX, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (m == null) {
                Text("Planovo", style = plain(16, main))
                return@Column
            }
            val (word, text, color) = if (d == null) {
                Triple("на картах", m.full(m.balance), if (warn) zoneColor(m.balanceZone) else OnAccent)
            } else {
                val left = if (d.overPlan || d.overToday) Money.ZERO else d.todayLeft
                Triple("сегодня", m.full(left), if (warn) zoneColor(Zone.BELOW_MINIMUM) else OnAccent)
            }
            Text(word, style = plain(label, main), maxLines = 1)
            Text(text, style = big(fitSp(text, size.width - SmallTextX - 10.dp, size.height * 0.5f, scale), color), maxLines = 1)
        }
    }
}

/** Тёмная ли сейчас тема у виджета (для картинок, которые не перекрашиваются). */
internal fun Context.isNight(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
