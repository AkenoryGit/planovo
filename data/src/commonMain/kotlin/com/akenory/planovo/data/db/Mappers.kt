package com.akenory.planovo.data.db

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
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.model.Earner
import com.akenory.planovo.core.model.OccurrenceEdit
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.PathState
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

// Перевод строк базы в модели ядра и обратно. Коды — те же, что в файле Planovo.

/** Строки базы → бюджет для ядра. Ошибка в данных — исключение с понятным текстом. */
fun BudgetRows.toBudget(): Budget {
    val monthlyByEarner = earnerMonthly.groupBy { it.earnerId }
    val dailyByEarner = earnerDaily.groupBy { it.earnerId }
    return Budget(
        account = Account(date(account.startDate), Money(account.startBalance), Money(account.creditLimit)),
        settings = Settings(account.horizonMonths, Money(account.minimum), Money(account.largeOperation)),
        sections = sections.map { Section(it.id, it.name, Codes.kind(it.kind), it.sortOrder) },
        categories = categories.map {
            Category(it.id, it.sectionId, it.name, it.parentId, it.icon, it.color, it.sortOrder, it.archived)
        },
        rules = rules.map { it.toRule() },
        edits = edits.map {
            OccurrenceEdit(
                ruleId = it.ruleId,
                originalDate = date(it.originalDate),
                newDate = it.newDate?.let(::date),
                newAmount = it.newAmount?.let(::Money),
                status = Codes.status(it.status),
                note = it.note,
            )
        },
        oneOffs = oneOffs.map {
            OneOff(
                id = it.id,
                date = date(it.date),
                amount = Money(it.amount),
                categoryId = it.categoryId,
                status = Codes.status(it.status),
                plannedAmount = it.plannedAmount?.let(::Money),
                note = it.note,
                purchaseId = it.purchaseId,
            )
        },
        purchases = purchases.map {
            Purchase(
                it.id, it.title, Money(it.amount), it.categoryId, it.priority,
                Codes.purchaseStatus(it.status), it.desiredDate?.let(::date), it.note,
            )
        },
        adjustments = adjustments.map { Adjustment(it.id, date(it.date), Money(it.actual), Money(it.calculated), it.note) },
        earners = earners.map { e ->
            Earner(
                id = e.id,
                name = e.name,
                workdays = Codes.weekdays(e.workdays),
                productionCalendar = e.productionCalendar,
                monthly = monthlyByEarner[e.id].orEmpty().associate { YearMonth.parse(it.month) to Money(it.amount) },
                dailyFacts = dailyByEarner[e.id].orEmpty().associate { date(it.date) to Money(it.amount) },
            )
        },
        calendar = calendar.map { CalendarDay(date(it.date), it.name, it.workday) },
        debts = debts.map {
            Debt(
                id = it.id,
                categoryId = it.categoryId,
                balance = Money(it.balance),
                date = date(it.date),
                rate = it.rate,
                kind = Codes.debtKind(it.kind),
                startBalance = Money(it.startBalance),
                startDate = date(it.startDate),
                amount = it.amount?.let(::Money),
                issued = it.issued?.let(::date),
                months = it.months,
                payment = it.payment?.let(::Money),
            )
        },
        cushion = Cushion(Money(account.cushion), account.cushionDate?.let(::date)),
        cushionMoves = cushionMoves.map {
            CushionMove(it.id, date(it.date), Money(it.amount), it.reason?.let(Codes::cushionReason), it.note)
        },
        path = PathState(account.rank, account.rankDate?.let(::date), account.coolingDays, account.cushionOne?.let(::Money), account.cushionThree?.let(::Money)),
    )
}

/** Бюджет → строки базы; [now] — дата создания и изменения всех записей. */
fun Budget.toRows(now: Long): BudgetRows = BudgetRows(
    account = AccountEntity(
        startDate = account.startDate.toString(),
        startBalance = account.startBalance.kopecks,
        creditLimit = account.creditLimit.kopecks,
        horizonMonths = settings.horizonMonths,
        minimum = settings.minimum.kopecks,
        largeOperation = settings.largeOperation.kopecks,
        createdAt = now,
        updatedAt = now,
        cushion = cushion.amount.kopecks,
        cushionDate = cushion.date?.toString(),
        rank = path.rank,
        rankDate = path.rankDate?.toString(),
        coolingDays = path.coolingDays,
        cushionOne = path.cushionOne?.kopecks,
        cushionThree = path.cushionThree?.kopecks,
    ),
    sections = sections.map { it.toEntity(now) },
    categories = categories.map { it.toEntity(now) },
    rules = rules.map { it.toEntity(now) },
    edits = edits.map { it.toEntity(now) },
    purchases = purchases.map { it.toEntity(now) },
    oneOffs = oneOffs.map { it.toEntity(now) },
    adjustments = adjustments.map { it.toEntity(now) },
    earners = earners.map { EarnerEntity(it.id, it.name, Codes.weekdays(it.workdays), it.productionCalendar, now, now) },
    earnerMonthly = earners.flatMap { e ->
        e.monthly.entries.sortedBy { it.key }.map { (month, amount) -> EarnerMonthlyEntity(e.id, month.toString(), amount.kopecks) }
    },
    earnerDaily = earners.flatMap { e ->
        e.dailyFacts.entries.sortedBy { it.key }.map { (day, amount) -> EarnerDailyEntity(e.id, day.toString(), amount.kopecks) }
    },
    calendar = calendar.map { CalendarDayEntity(it.date.toString(), it.name, it.workday) },
    debts = debts.map { it.toEntity(now) },
    cushionMoves = cushionMoves.map { it.toEntity(now) },
)

internal fun Debt.toEntity(now: Long) = DebtEntity(
    id, categoryId, balance.kopecks, date.toString(), rate, Codes.code(kind), startBalance.kopecks, startDate.toString(), now, now,
    amount?.kopecks, issued?.toString(), months, payment?.kopecks,
)

internal fun CushionMove.toEntity(now: Long) =
    CushionMoveEntity(id, date.toString(), amount.kopecks, reason?.let { Codes.code(it) }, note, now, now)

internal fun Adjustment.toEntity(now: Long) =
    AdjustmentEntity(id, date.toString(), actual.kopecks, calculated.kopecks, note, now, now)

internal fun Section.toEntity(now: Long) = SectionEntity(id, name, Codes.code(kind), order, now, now)

internal fun Category.toEntity(now: Long) =
    CategoryEntity(id, sectionId, name, parentId, icon, color, order, archived, now, now)

internal fun Purchase.toEntity(now: Long) = PurchaseEntity(
    id, title, amount.kopecks, categoryId, priority, Codes.code(status), desiredDate?.toString(), note, now, now,
)

internal fun OccurrenceEdit.toEntity(now: Long) = OccurrenceEditEntity(
    ruleId = ruleId,
    originalDate = originalDate.toString(),
    newDate = newDate?.toString(),
    newAmount = newAmount?.kopecks,
    status = Codes.code(status),
    note = note,
    createdAt = now,
    updatedAt = now,
)

internal fun OneOff.toEntity(now: Long) = OneOffEntity(
    id, date.toString(), amount.kopecks, categoryId, Codes.code(status),
    plannedAmount?.kopecks, note, purchaseId, now, now,
)

private fun RuleEntity.toRule(): Rule {
    val schedule = when (scheduleType) {
        "monthly" -> Schedule.MonthlyOnDay(need(scheduleDay, "число месяца"))
        "lastDay" -> Schedule.LastDayOfMonth
        "weekly" -> Schedule.Weekly(Codes.weekdays(scheduleWeekdays ?: ""))
        "daily" -> Schedule.Daily
        "everyNDays" -> Schedule.EveryNDays(need(scheduleEvery, "интервал"))
        "yearly" -> Schedule.Yearly(need(scheduleMonth, "месяц"), need(scheduleDay, "число"))
        else -> throw IllegalStateException("Регулярная $id: неизвестное расписание «$scheduleType»")
    }
    return Rule(
        id = id,
        categoryId = categoryId,
        amount = Money(amount),
        schedule = schedule,
        start = date(start),
        end = when {
            endDate != null -> RuleEnd.OnDate(date(endDate))
            endCount != null -> RuleEnd.AfterCount(endCount)
            else -> RuleEnd.Never
        },
        lastAmount = lastAmount?.let(::Money),
        weekendShift = Codes.shift(weekendShift),
        title = title,
        note = note,
        reserve = reserve,
    )
}

private fun RuleEntity.need(value: Int?, what: String): Int =
    value ?: throw IllegalStateException("Регулярная $id: у расписания «$scheduleType» нет поля «$what»")

internal fun Rule.toEntity(now: Long): RuleEntity {
    val s = schedule
    return RuleEntity(
        id = id,
        categoryId = categoryId,
        amount = amount.kopecks,
        scheduleType = when (s) {
            is Schedule.MonthlyOnDay -> "monthly"
            Schedule.LastDayOfMonth -> "lastDay"
            is Schedule.Weekly -> "weekly"
            Schedule.Daily -> "daily"
            is Schedule.EveryNDays -> "everyNDays"
            is Schedule.Yearly -> "yearly"
        },
        scheduleDay = when (s) {
            is Schedule.MonthlyOnDay -> s.day
            is Schedule.Yearly -> s.day
            else -> null
        },
        scheduleWeekdays = (s as? Schedule.Weekly)?.let { Codes.weekdays(it.days) },
        scheduleEvery = (s as? Schedule.EveryNDays)?.n,
        scheduleMonth = (s as? Schedule.Yearly)?.month,
        start = start.toString(),
        endDate = (end as? RuleEnd.OnDate)?.date?.toString(),
        endCount = (end as? RuleEnd.AfterCount)?.count,
        lastAmount = lastAmount?.kopecks,
        weekendShift = Codes.code(weekendShift),
        title = title,
        note = note,
        reserve = reserve,
        createdAt = now,
        updatedAt = now,
    )
}

private fun date(text: String): LocalDate = LocalDate.parse(text)

/** Коды перечислений в базе — те же, что в файле Planovo. Не переименовывать: они уже в базе. */
internal object Codes {
    fun code(kind: SectionKind) = when (kind) {
        SectionKind.INCOME -> "income"
        SectionKind.EXPENSE -> "expense"
    }

    fun kind(code: String) = when (code) {
        "income" -> SectionKind.INCOME
        "expense" -> SectionKind.EXPENSE
        else -> throw IllegalStateException("Неизвестный тип раздела «$code»")
    }

    fun code(status: OpStatus) = when (status) {
        OpStatus.PLAN -> "plan"
        OpStatus.FACT -> "fact"
        OpStatus.SKIPPED -> "skipped"
    }

    fun status(code: String) = when (code) {
        "plan" -> OpStatus.PLAN
        "fact" -> OpStatus.FACT
        "skipped" -> OpStatus.SKIPPED
        else -> throw IllegalStateException("Неизвестный статус «$code»")
    }

    fun code(status: PurchaseStatus) = when (status) {
        PurchaseStatus.WANT -> "want"
        PurchaseStatus.PLANNED -> "planned"
        PurchaseStatus.BOUGHT -> "bought"
        PurchaseStatus.CANCELLED -> "cancelled"
    }

    fun purchaseStatus(code: String) = when (code) {
        "want" -> PurchaseStatus.WANT
        "planned" -> PurchaseStatus.PLANNED
        "bought" -> PurchaseStatus.BOUGHT
        "cancelled" -> PurchaseStatus.CANCELLED
        else -> throw IllegalStateException("Неизвестный статус покупки «$code»")
    }

    fun code(shift: WeekendShift) = when (shift) {
        WeekendShift.NONE -> "none"
        WeekendShift.PREVIOUS_WORKDAY -> "previous"
        WeekendShift.NEXT_WORKDAY -> "next"
    }

    fun shift(code: String) = when (code) {
        "none" -> WeekendShift.NONE
        "previous" -> WeekendShift.PREVIOUS_WORKDAY
        "next" -> WeekendShift.NEXT_WORKDAY
        else -> throw IllegalStateException("Неизвестный сдвиг с выходных «$code»")
    }

    fun code(kind: DebtKind) = when (kind) {
        DebtKind.LOAN -> "loan"
        DebtKind.MORTGAGE -> "mortgage"
        DebtKind.FAMILY -> "family"
        DebtKind.CARD -> "card"
    }

    fun debtKind(code: String) = when (code) {
        "loan" -> DebtKind.LOAN
        "mortgage" -> DebtKind.MORTGAGE
        "family" -> DebtKind.FAMILY
        "card" -> DebtKind.CARD
        else -> throw IllegalStateException("Неизвестный вид долга «$code»")
    }

    fun code(reason: CushionReason) = when (reason) {
        CushionReason.HEALTH -> "health"
        CushionReason.BREAKDOWN -> "breakdown"
        CushionReason.ESSENTIAL -> "essential"
        CushionReason.INCOME -> "income"
        CushionReason.WANT -> "want"
    }

    fun cushionReason(code: String) = when (code) {
        "health" -> CushionReason.HEALTH
        "breakdown" -> CushionReason.BREAKDOWN
        "essential" -> CushionReason.ESSENTIAL
        "income" -> CushionReason.INCOME
        "want" -> CushionReason.WANT
        else -> throw IllegalStateException("Неизвестная причина «$code»")
    }

    /** {Пн, Ср} → «1,3». */
    fun weekdays(days: Set<DayOfWeek>): String = days.map { it.isoDayNumber }.sorted().joinToString(",")

    /** «1,3» → {Пн, Ср}. */
    fun weekdays(text: String): Set<DayOfWeek> =
        text.split(',').filter { it.isNotBlank() }.map { DayOfWeek(it.trim().toInt()) }.toSet()
}
