package com.akenory.planovo.ui

import com.akenory.planovo.core.wire.CrashReport
import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.ReminderKind
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.ui.edit.Editor
import com.akenory.planovo.ui.home.ChartRange
import com.akenory.planovo.ui.more.FamilyModel
import com.akenory.planovo.ui.more.People
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Модель приложения глазами общих экранов (шаг 12.2): что показать и что сделать. На Android — `MainViewModel`
 * (база Room), на iPhone — своя модель; оболочка вкладок и шторок ([PlanovoScreens]) одна на обе платформы.
 */
interface AppModel {
    val state: StateFlow<AppState>

    /** Данные, которые ждут подтверждения перед заменой текущих (файл, копия). */
    val pending: StateFlow<PendingLoad?>
    val busy: StateFlow<Boolean>

    /** Копии, сделанные перед заменой данных, — новые сверху. */
    val copies: StateFlow<List<CopyItem>>

    /** «Глаз»: суммы скрыты точками. */
    val hideAmounts: StateFlow<Boolean>

    /** Короткие сообщения внизу экрана. */
    val messages: Flow<String>

    /** Все правки из экранов и черновики шторок. */
    val editor: Editor

    /** Разбор выписок банков (этап 16); null — нет (экранные тесты без него). */
    val statements: com.akenory.planovo.ui.statement.StatementImport? get() = null

    /** «Ещё» → «Семья»; null — без сервера. */
    val family: FamilyModel?

    /** Лента или вид «Месяц». */
    val monthView: StateFlow<Boolean>
    val chartRange: StateFlow<ChartRange>

    /** Настройки этого телефона. */
    val device: StateFlow<DevicePrefs>

    /** Экран, который просили открыть уведомление или виджет; null — ничего. */
    val open: StateFlow<OpenRequest?>
    val history: StateFlow<HistoryPage>
    val people: StateFlow<People>

    /** Кто внёс и кто последним правил операцию открытой карточки (в семье). */
    val cardWho: StateFlow<WhoEdited?>

    /** «Есть новая версия» (этап 14.3, Android); на iPhone — выключено (обновляет TestFlight). */
    val update: StateFlow<UpdateUi> get() = UpdateUi.Off

    /** «Ещё» → «Проверить обновление». */
    fun checkUpdate() {}

    /** «Позже» на карточке новой версии. */
    fun updateLater() {}

    /** «В прошлый раз Planovo закрылся с ошибкой» (этап 14.5): отчёт, о котором спрашиваем; null — вопроса нет. */
    val crash: StateFlow<CrashReport?> get() = NoCrash

    /** «Отправить» отчёт о сбое. */
    fun sendCrash() {}

    /** «Не надо». */
    fun dismissCrash() {}

    fun startFromScratch(answers: com.akenory.planovo.core.model.StartAnswers)

    /** «Попробовать на примере» (этап 20): семья Паши и Ани вместо пустого бюджета. */
    fun startDemo()
    fun confirmLoad()
    fun cancelLoad()
    fun onCopyChosen(item: CopyItem)
    fun setMonthView(month: Boolean)
    fun setChartRange(range: ChartRange)
    fun consumeOpen()
    fun toggleHideAmounts()
    fun openHistory()
    fun moreHistory()
    fun setTheme(mode: ThemeMode)
    fun setGrid(on: Boolean)
    fun setSecure(on: Boolean)
    fun setReminder(kind: ReminderKind, on: Boolean)
    fun setReminderTime(kind: ReminderKind, minutes: Int)
    fun backupNow()
    fun setPartnerSpends(on: Boolean)

    /** «Подробный вид» главной (этап 15а). */
    fun setDetailedHome(on: Boolean)

    /** День недельного разбора: 1 — понедельник … 7 — воскресенье. */
    fun setWeekDay(day: Int)

    /** Итоги месяца [month] («2026-11») посмотрели — карточка на главной скрывается. */
    fun setResultsSeen(month: String)

    /** Совет [id] скрыть: «Позже» — до [until], «Не актуально» — насовсем ([until] = null). */
    fun hideAdvice(id: String, until: kotlinx.datetime.LocalDate?, today: kotlinx.datetime.LocalDate)
}

/** Что даёт общим экранам оболочка платформы: системные окна, «Поделиться», ширина окна, версия. */
class PlatformUi(
    val files: FileActions,
    /** Ширина окна в dp: от 600 — широкая раскладка (развёрнутый Fold). */
    val widthDp: Int,
    /** Версия приложения: «0.10.0»; [versionCode] — номер сборки (внизу «Ещё»: «0.10.0 (1000)»). */
    val versionName: String,
    val versionCode: Int = 0,
    /** Имя папки автокопий для настроек; null — не выбрана или нет на платформе. */
    val backupFolderName: String? = null,
    /** Код приглашения в семью — в мессенджер или почту. */
    val shareInvite: (InviteInfo) -> Unit = {},
    /** «Сообщить о проблеме»: журнал обменов без сумм — в мессенджер или почту. */
    val shareReport: (String) -> Unit = {},
    /** «Поделиться картинкой» нового ранга (этап 15б): картинка и подпись — системным «Поделиться». */
    val sharePicture: (androidx.compose.ui.graphics.ImageBitmap, String) -> Unit = { _, _ -> },
    /** «Поделиться» текстом (приглашение в друзья, этап 21) — в мессенджер или почту. */
    val shareText: (String) -> Unit = {},
    /** Траты из уведомлений банков (этап 19): только Android; null — нет на платформе. */
    val bankNotices: com.akenory.planovo.ui.statement.BankNoticesUi? = null,
)

/** Без отчётов о сбоях (экранные тесты). */
private val NoCrash: StateFlow<CrashReport?> = kotlinx.coroutines.flow.MutableStateFlow(null)
