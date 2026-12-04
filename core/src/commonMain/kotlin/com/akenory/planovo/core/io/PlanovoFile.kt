package com.akenory.planovo.core.io

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.YearMonth
import com.akenory.planovo.core.model.Account
import com.akenory.planovo.core.model.Adjustment
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.CalendarDay
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.Cushion
import com.akenory.planovo.core.model.CushionMove
import com.akenory.planovo.core.model.CushionReason
import com.akenory.planovo.core.model.PathState
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.model.Rule
import com.akenory.planovo.core.model.RuleEnd
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.Section
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.model.Settings
import com.akenory.planovo.core.model.WeekendShift
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Файл Planovo (JSON): импорт из Excel, а на этапе 2 — и резервные копии.
 * Суммы — целые копейки, даты — «ГГГГ-ММ-ДД», дни недели — 1 (Пн) … 7 (Вс).
 * Версия: 1 — бюджет; 2 (0.12) — ещё долги и подушка «Целей». Файл без них пишется версией 1 — его читают
 * и прежние версии приложения; с ними — версией 2: прежняя попросит обновиться, а не потеряет их молча.
 */
object PlanovoFile {
    const val FORMAT = "planovo"

    /** Самая новая версия, которую это приложение читает и пишет. */
    const val VERSION = 3

    /** Версия файла для бюджета: 3 — Путь (ранг, движения подушки, договор кредита); 2 — данные «Целей». */
    fun versionFor(budget: Budget): Int = when {
        budget.cushionMoves.isNotEmpty() || budget.path != PathState() || budget.debts.any { it.usesV3() } -> 3
        budget.debts.isNotEmpty() || budget.cushion != Cushion() -> 2
        else -> 1
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = false
        explicitNulls = false
    }

    /** Читает файл и проверяет связи; ошибки — [PlanovoFileException] с понятным текстом. */
    fun decode(text: String): Budget = read(text).budget

    /** Как [decode], но ещё с датой создания и источником — для экрана «что в файле». */
    fun read(text: String): PlanovoDocument {
        val dto = try {
            json.decodeFromString(FileDto.serializer(), text)
        } catch (e: SerializationException) {
            throw PlanovoFileException("Файл не похож на файл Planovo: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw PlanovoFileException("Файл повреждён: ${e.message}", e)
        }
        if (dto.format != FORMAT) throw PlanovoFileException("Это не файл Planovo (format=«${dto.format}»)")
        if (dto.version > VERSION) {
            throw PlanovoFileException("Файл из более новой версии Planovo (${dto.version}) — обновите приложение")
        }
        val budget = try {
            dto.toBudget()
        } catch (e: PlanovoFileException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw PlanovoFileException("Ошибка в данных файла: ${e.message}", e)
        }
        validate(budget)
        return PlanovoDocument(budget, dto.createdAt, dto.source, dto.version)
    }

    fun encode(budget: Budget, createdAt: String? = null, source: String? = null): String =
        json.encodeToString(FileDto.serializer(), budget.toDto(createdAt, source))

    private fun validate(b: Budget) {
        fun <T> uniqueIds(what: String, items: List<T>, id: (T) -> Long) {
            val seen = HashSet<Long>()
            for (item in items) if (!seen.add(id(item))) throw PlanovoFileException("$what: id ${id(item)} повторяется")
        }
        uniqueIds("Разделы", b.sections) { it.id }
        uniqueIds("Категории", b.categories) { it.id }
        uniqueIds("Регулярные", b.rules) { it.id }
        uniqueIds("Операции", b.oneOffs) { it.id }
        uniqueIds("Покупки", b.purchases) { it.id }
        uniqueIds("Корректировки", b.adjustments) { it.id }
        uniqueIds("Заработок", b.earners) { it.id }
        uniqueIds("Долги", b.debts) { it.id }

        val sectionIds = b.sections.mapTo(HashSet()) { it.id }
        val categories = b.categories.associateBy { it.id }
        for (c in b.categories) {
            if (c.sectionId !in sectionIds) throw PlanovoFileException("Категория «${c.name}»: нет раздела ${c.sectionId}")
            val parentId = c.parentId ?: continue
            val parent = categories[parentId] ?: throw PlanovoFileException("Категория «${c.name}»: нет родителя $parentId")
            if (parent.parentId != null) throw PlanovoFileException("Категория «${c.name}»: подкатегорий третьего уровня не бывает")
            if (parent.sectionId != c.sectionId) throw PlanovoFileException("Подкатегория «${c.name}» в другом разделе, чем родитель")
        }
        fun checkCategory(where: String, id: Long) {
            if (id !in categories) throw PlanovoFileException("$where: нет категории $id")
        }
        b.rules.forEach { checkCategory("Регулярная ${it.id}", it.categoryId) }
        b.oneOffs.forEach { checkCategory("Операция ${it.id}", it.categoryId) }
        b.purchases.forEach { checkCategory("Покупка ${it.id}", it.categoryId) }
        b.debts.forEach { checkCategory("Долг ${it.id}", it.categoryId) }
        b.debts.groupBy { it.categoryId }.forEach { (category, list) ->
            if (list.size > 1) throw PlanovoFileException("У статьи $category два долга — бывает только один")
        }
        val ruleIds = b.rules.mapTo(HashSet()) { it.id }
        val editKeys = HashSet<Pair<Long, LocalDate>>()
        for (e in b.edits) {
            if (e.ruleId !in ruleIds) throw PlanovoFileException("Исключение на ${e.originalDate}: нет регулярной ${e.ruleId}")
            if (!editKeys.add(e.ruleId to e.originalDate)) {
                throw PlanovoFileException("Исключение регулярной ${e.ruleId} на ${e.originalDate} повторяется")
            }
        }
    }
}

class PlanovoFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Прочитанный файл Planovo: данные и сведения о файле.
 * [createdAt] — когда файл сделан («2026-10-08T17:24:15»), [source] — откуда (таблица, копия приложения).
 */
data class PlanovoDocument(
    val budget: Budget,
    val createdAt: String?,
    val source: String?,
    val version: Int,
)

// ——— Формат файла ———

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class FileDto(
    @EncodeDefault val format: String = PlanovoFile.FORMAT,
    @EncodeDefault val version: Int = 1,
    val createdAt: String? = null,
    val source: String? = null,
    val account: AccountDto,
    val settings: SettingsDto = SettingsDto(),
    val sections: List<SectionDto>,
    val categories: List<CategoryDto>,
    val rules: List<RuleDto> = emptyList(),
    val edits: List<EditDto> = emptyList(),
    val operations: List<OperationDto> = emptyList(),
    val purchases: List<PurchaseDto> = emptyList(),
    val adjustments: List<AdjustmentDto> = emptyList(),
    val earners: List<EarnerDto> = emptyList(),
    /** Производственный календарь; нет — выходные только сб и вс (на этапе 2 подставляется встроенный). */
    val calendar: List<CalendarDayDto> = emptyList(),
    /** «Цели» (версия 2): долги и подушка. */
    val debts: List<DebtDto> = emptyList(),
    val cushion: CushionDto? = null,
    /** Путь (версия 3): движения подушки, ранг и срок «подумать». */
    val cushionMoves: List<CushionMoveDto> = emptyList(),
    val path: PathDto? = null,
)

@Serializable
internal data class AccountDto(val startDate: String, val startBalance: Long, val creditLimit: Long = 0)

@Serializable
internal data class SettingsDto(val horizonMonths: Int = 24, val minimum: Long = 0, val largeOperation: Long = 500_000)

@Serializable
internal data class SectionDto(val id: Long, val name: String, val kind: String, val order: Int = 0)

@Serializable
internal data class CategoryDto(
    val id: Long,
    val section: Long,
    val name: String,
    val parent: Long? = null,
    val icon: String? = null,
    val color: Long? = null,
    val order: Int = 0,
    val archived: Boolean = false,
)

/** type: monthly (day), lastDay, weekly (days), daily, everyNDays (n), yearly (month, day). */
@Serializable
internal data class ScheduleDto(
    val type: String,
    val day: Int? = null,
    val days: List<Int>? = null,
    val n: Int? = null,
    val month: Int? = null,
)

@Serializable
internal data class RuleDto(
    val id: Long,
    val category: Long,
    val amount: Long,
    val schedule: ScheduleDto,
    val start: String,
    val endDate: String? = null,
    val count: Int? = null,
    val lastAmount: Long? = null,
    val weekendShift: String = "none",
    val title: String = "",
    val note: String = "",
    val reserve: Boolean = false,
)

@Serializable
internal data class EditDto(
    val rule: Long,
    val date: String,
    val newDate: String? = null,
    val newAmount: Long? = null,
    val status: String = "plan",
    val note: String? = null,
)

@Serializable
internal data class OperationDto(
    val id: Long,
    val date: String,
    val amount: Long,
    val category: Long,
    val status: String = "plan",
    val plannedAmount: Long? = null,
    val note: String = "",
    val purchase: Long? = null,
)

@Serializable
internal data class PurchaseDto(
    val id: Long,
    val title: String,
    val amount: Long,
    val category: Long,
    val priority: Int = 3,
    val status: String = "want",
    val desiredDate: String? = null,
    val note: String = "",
)

@Serializable
internal data class AdjustmentDto(val id: Long, val date: String, val actual: Long, val calculated: Long, val note: String = "")

@Serializable
internal data class EarnerDto(
    val id: Long,
    val name: String,
    val workdays: List<Int>,
    /** Рабочие дни — по производственному календарю, а не по [workdays]. */
    val productionCalendar: Boolean = false,
    /** «ГГГГ-ММ» → заработок за месяц. */
    val monthly: Map<String, Long> = emptyMap(),
    /** «ГГГГ-ММ-ДД» → факт за день. */
    val daily: Map<String, Long> = emptyMap(),
)

/** kind: loan / mortgage / family; rate — сотые доли процента; start — первая сверка (нет — как последняя). */
@Serializable
internal data class DebtDto(
    val id: Long,
    val category: Long,
    val balance: Long,
    val date: String,
    val rate: Int? = null,
    val kind: String = "loan",
    val startBalance: Long? = null,
    val startDate: String? = null,
    val amount: Long? = null,
    val issued: String? = null,
    val months: Int? = null,
    val payment: Long? = null,
)

@Serializable
internal data class CushionDto(val amount: Long, val date: String? = null)

/** amount: + взяли из подушки, − положили; reason: health / breakdown / essential / income / want. */
@Serializable
internal data class CushionMoveDto(val id: Long, val date: String, val amount: Long, val reason: String? = null, val note: String = "")

@Serializable
internal data class PathDto(
    val rank: Int = 0,
    val rankDate: String? = null,
    val coolingDays: Int = PathState.DEFAULT_COOLING,
    val cushionOne: Long? = null,
    val cushionThree: Long? = null,
)

/** workday = true — рабочий выходной (перенос); иначе праздник или перенесённый выходной. */
@Serializable
internal data class CalendarDayDto(val date: String, val name: String, val workday: Boolean = false)

// ——— Перевод в модель и обратно ———

private fun date(text: String, where: String): LocalDate = try {
    LocalDate.parse(text)
} catch (e: IllegalArgumentException) {
    throw PlanovoFileException("$where: неверная дата «$text»", e)
}

private fun status(text: String): OpStatus = when (text) {
    "plan" -> OpStatus.PLAN
    "fact" -> OpStatus.FACT
    "skipped" -> OpStatus.SKIPPED
    else -> throw PlanovoFileException("Неизвестный статус «$text»")
}

private fun OpStatus.code() = when (this) {
    OpStatus.PLAN -> "plan"
    OpStatus.FACT -> "fact"
    OpStatus.SKIPPED -> "skipped"
}

private fun kind(text: String): SectionKind = when (text) {
    "income" -> SectionKind.INCOME
    "expense" -> SectionKind.EXPENSE
    else -> throw PlanovoFileException("Неизвестный тип раздела «$text»")
}

private fun shift(text: String): WeekendShift = when (text) {
    "none" -> WeekendShift.NONE
    "previous" -> WeekendShift.PREVIOUS_WORKDAY
    "next" -> WeekendShift.NEXT_WORKDAY
    else -> throw PlanovoFileException("Неизвестный сдвиг с выходных «$text»")
}

private fun WeekendShift.code() = when (this) {
    WeekendShift.NONE -> "none"
    WeekendShift.PREVIOUS_WORKDAY -> "previous"
    WeekendShift.NEXT_WORKDAY -> "next"
}

private fun purchaseStatus(text: String): PurchaseStatus = when (text) {
    "want" -> PurchaseStatus.WANT
    "planned" -> PurchaseStatus.PLANNED
    "bought" -> PurchaseStatus.BOUGHT
    "cancelled" -> PurchaseStatus.CANCELLED
    else -> throw PlanovoFileException("Неизвестный статус покупки «$text»")
}

private fun PurchaseStatus.code() = when (this) {
    PurchaseStatus.WANT -> "want"
    PurchaseStatus.PLANNED -> "planned"
    PurchaseStatus.BOUGHT -> "bought"
    PurchaseStatus.CANCELLED -> "cancelled"
}

private fun weekday(n: Int): DayOfWeek {
    if (n !in 1..7) throw PlanovoFileException("День недели должен быть от 1 до 7, а не $n")
    return DayOfWeek(n)
}

private fun ScheduleDto.toSchedule(where: String): Schedule {
    fun need(value: Int?, name: String): Int = value ?: throw PlanovoFileException("$where: у расписания «$type» нет поля $name")
    return when (type) {
        "monthly" -> Schedule.MonthlyOnDay(need(day, "day"))
        "lastDay" -> Schedule.LastDayOfMonth
        "weekly" -> Schedule.Weekly((days ?: throw PlanovoFileException("$where: нет дней недели")).map(::weekday).toSet())
        "daily" -> Schedule.Daily
        "everyNDays" -> Schedule.EveryNDays(need(n, "n"))
        "yearly" -> Schedule.Yearly(need(month, "month"), need(day, "day"))
        else -> throw PlanovoFileException("$where: неизвестное расписание «$type»")
    }
}

private fun Schedule.toDto(): ScheduleDto = when (this) {
    is Schedule.MonthlyOnDay -> ScheduleDto("monthly", day = day)
    Schedule.LastDayOfMonth -> ScheduleDto("lastDay")
    is Schedule.Weekly -> ScheduleDto("weekly", days = days.map { it.isoDayNumber }.sorted())
    Schedule.Daily -> ScheduleDto("daily")
    is Schedule.EveryNDays -> ScheduleDto("everyNDays", n = n)
    is Schedule.Yearly -> ScheduleDto("yearly", month = month, day = day)
}

private fun FileDto.toBudget(): Budget = Budget(
    account = account.toModel(),
    settings = settings.toModel(),
    sections = sections.map { it.toModel() },
    categories = categories.map { it.toModel() },
    rules = rules.map { it.toModel() },
    edits = edits.map { it.toModel() },
    oneOffs = operations.map { it.toModel() },
    purchases = purchases.map { it.toModel() },
    adjustments = adjustments.map { it.toModel() },
    earners = earners.map { it.toModel() },
    calendar = calendar.map { it.toModel() },
    debts = debts.map { it.toModel() },
    cushion = cushion?.toModel() ?: Cushion(),
    cushionMoves = cushionMoves.map { it.toModel() },
    path = path?.toModel() ?: PathState(),
)

private fun Budget.toDto(createdAt: String?, source: String?): FileDto = FileDto(
    version = PlanovoFile.versionFor(this),
    createdAt = createdAt,
    source = source,
    account = account.toDto(),
    settings = settings.toDto(),
    sections = sections.map { it.toDto() },
    categories = categories.map { it.toDto() },
    rules = rules.map { it.toDto() },
    edits = edits.map { it.toDto() },
    operations = oneOffs.map { it.toDto() },
    purchases = purchases.map { it.toDto() },
    adjustments = adjustments.map { it.toDto() },
    earners = earners.map { it.toDto() },
    calendar = calendar.map { it.toDto() },
    debts = debts.map { it.toDto() },
    cushion = cushion.takeIf { it != Cushion() }?.toDto(),
    cushionMoves = cushionMoves.map { it.toDto() },
    path = path.takeIf { it != PathState() }?.toDto(),
)

// ——— Записи по одной: общие для файла и журнала изменений ([ChangeCodec]) ———

internal fun AccountDto.toModel() = Account(date(startDate, "Сумма на старте"), Money(startBalance), Money(creditLimit))

internal fun Account.toDto() = AccountDto(startDate.toString(), startBalance.kopecks, creditLimit.kopecks)

internal fun SettingsDto.toModel() = Settings(horizonMonths, Money(minimum), Money(largeOperation))

internal fun Settings.toDto() = SettingsDto(horizonMonths, minimum.kopecks, largeOperation.kopecks)

internal fun SectionDto.toModel() = Section(id, name, kind(kind), order)

internal fun Section.toDto() = SectionDto(id, name, if (kind == SectionKind.INCOME) "income" else "expense", order)

internal fun CategoryDto.toModel() = Category(id, section, name, parent, icon, color, order, archived)

internal fun Category.toDto() = CategoryDto(id, sectionId, name, parentId, icon, color, order, archived)

internal fun RuleDto.toModel(): Rule {
    val where = "Регулярная $id"
    if (endDate != null && count != null) throw PlanovoFileException("$where: конец задан и датой, и числом раз")
    return Rule(
        id = id,
        categoryId = category,
        amount = Money(amount),
        schedule = schedule.toSchedule(where),
        start = date(start, where),
        end = when {
            endDate != null -> RuleEnd.OnDate(date(endDate, where))
            count != null -> RuleEnd.AfterCount(count)
            else -> RuleEnd.Never
        },
        lastAmount = lastAmount?.let(::Money),
        weekendShift = shift(weekendShift),
        title = title,
        note = note,
        reserve = reserve,
    )
}

internal fun Rule.toDto() = RuleDto(
    id = id,
    category = categoryId,
    amount = amount.kopecks,
    schedule = schedule.toDto(),
    start = start.toString(),
    endDate = (end as? RuleEnd.OnDate)?.date?.toString(),
    count = (end as? RuleEnd.AfterCount)?.count,
    lastAmount = lastAmount?.kopecks,
    weekendShift = weekendShift.code(),
    title = title,
    note = note,
    reserve = reserve,
)

internal fun EditDto.toModel(): OccurrenceEdit {
    val where = "Исключение регулярной $rule"
    return OccurrenceEdit(
        ruleId = rule,
        originalDate = date(date, where),
        newDate = newDate?.let { date(it, where) },
        newAmount = newAmount?.let(::Money),
        status = status(status),
        note = note,
    )
}

internal fun OccurrenceEdit.toDto() =
    EditDto(ruleId, originalDate.toString(), newDate?.toString(), newAmount?.kopecks, status.code(), note)

internal fun OperationDto.toModel() = OneOff(
    id = id,
    date = date(date, "Операция $id"),
    amount = Money(amount),
    categoryId = category,
    // Пропущенная разовая бывает: карточка операции даёт «Пропустить» и ей (до 0.9 такой файл не читался).
    status = status(status),
    plannedAmount = plannedAmount?.let(::Money),
    note = note,
    purchaseId = purchase,
)

internal fun OneOff.toDto() =
    OperationDto(id, date.toString(), amount.kopecks, categoryId, status.code(), plannedAmount?.kopecks, note, purchaseId)

internal fun PurchaseDto.toModel() = Purchase(
    id, title, Money(amount), category, priority, purchaseStatus(status),
    desiredDate?.let { date(it, "Покупка $id") }, note,
)

internal fun Purchase.toDto() =
    PurchaseDto(id, title, amount.kopecks, categoryId, priority, status.code(), desiredDate?.toString(), note)

internal fun AdjustmentDto.toModel() = Adjustment(id, date(date, "Корректировка $id"), Money(actual), Money(calculated), note)

internal fun Adjustment.toDto() = AdjustmentDto(id, date.toString(), actual.kopecks, calculated.kopecks, note)

internal fun EarnerDto.toModel() = Earner(
    id = id,
    name = name,
    workdays = workdays.map(::weekday).toSet(),
    productionCalendar = productionCalendar,
    monthly = monthly.entries.associate { (k, v) -> YearMonth.parse(k) to Money(v) },
    dailyFacts = daily.entries.associate { (k, v) -> date(k, "Заработок $name") to Money(v) },
)

internal fun Earner.toDto() = EarnerDto(
    id = id,
    name = name,
    workdays = workdays.map { it.isoDayNumber }.sorted(),
    productionCalendar = productionCalendar,
    monthly = monthly.entries.sortedBy { it.key }.associate { (k, v) -> k.toString() to v.kopecks },
    daily = dailyFacts.entries.sortedBy { it.key }.associate { (k, v) -> k.toString() to v.kopecks },
)

internal fun CalendarDayDto.toModel() = CalendarDay(date(date, "Календарь"), name, workday)

internal fun CalendarDay.toDto() = CalendarDayDto(date.toString(), name, workday)

private fun debtKind(text: String): DebtKind = when (text) {
    "loan" -> DebtKind.LOAN
    "mortgage" -> DebtKind.MORTGAGE
    "family" -> DebtKind.FAMILY
    "card" -> DebtKind.CARD
    else -> throw PlanovoFileException("Неизвестный вид долга «$text»")
}

private fun DebtKind.code() = when (this) {
    DebtKind.LOAN -> "loan"
    DebtKind.MORTGAGE -> "mortgage"
    DebtKind.FAMILY -> "family"
    DebtKind.CARD -> "card"
}

/** Долг требует версии 3: кредитка или данные договора. */
internal fun Debt.usesV3(): Boolean = kind == DebtKind.CARD || amount != null || issued != null || months != null || payment != null

internal fun DebtDto.toModel(): Debt {
    val where = "Долг $id"
    val day = date(date, where)
    return Debt(
        id = id,
        categoryId = category,
        balance = Money(balance),
        date = day,
        rate = rate,
        kind = debtKind(kind),
        startBalance = Money(startBalance ?: balance),
        startDate = startDate?.let { date(it, where) } ?: day,
        amount = amount?.let(::Money),
        issued = issued?.let { date(it, where) },
        months = months,
        payment = payment?.let(::Money),
    )
}

internal fun Debt.toDto() = DebtDto(
    id = id,
    category = categoryId,
    balance = balance.kopecks,
    date = date.toString(),
    rate = rate,
    kind = kind.code(),
    startBalance = startBalance.kopecks.takeIf { startBalance != balance || startDate != date },
    startDate = startDate.toString().takeIf { startBalance != balance || startDate != date },
    amount = amount?.kopecks,
    issued = issued?.toString(),
    months = months,
    payment = payment?.kopecks,
)

internal fun CushionDto.toModel() = Cushion(Money(amount), date?.let { date(it, "Подушка") })

internal fun Cushion.toDto() = CushionDto(amount.kopecks, date?.toString())

private fun reason(text: String?): CushionReason? = when (text) {
    null -> null
    "health" -> CushionReason.HEALTH
    "breakdown" -> CushionReason.BREAKDOWN
    "essential" -> CushionReason.ESSENTIAL
    "income" -> CushionReason.INCOME
    "want" -> CushionReason.WANT
    else -> throw PlanovoFileException("Неизвестная причина «$text»")
}

internal fun CushionReason.code(): String = when (this) {
    CushionReason.HEALTH -> "health"
    CushionReason.BREAKDOWN -> "breakdown"
    CushionReason.ESSENTIAL -> "essential"
    CushionReason.INCOME -> "income"
    CushionReason.WANT -> "want"
}

internal fun CushionMoveDto.toModel() = CushionMove(id, date(date, "Подушка"), Money(amount), reason(reason), note)

internal fun CushionMove.toDto() = CushionMoveDto(id, date.toString(), amount.kopecks, reason?.code(), note)

internal fun PathDto.toModel() = PathState(rank, rankDate?.let { date(it, "Путь") }, coolingDays, cushionOne?.let(::Money), cushionThree?.let(::Money))

internal fun PathState.toDto() = PathDto(rank, rankDate?.toString(), coolingDays, cushionOne?.kopecks, cushionThree?.kopecks)
