package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Ranks
import com.akenory.planovo.core.daysInMonth
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.CushionMove
import com.akenory.planovo.core.model.CushionReason
import com.akenory.planovo.core.model.PathState
import com.akenory.planovo.core.model.Purchase
import com.akenory.planovo.core.model.PurchaseStatus
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

// Путь и подушка (этап 15б): записать новый ранг, взять из подушки, положить, темп возврата, «подумать 7 дней».

/** Новый ранг [rank] с [today] — после экрана-праздника «Новый ранг!». */
fun Budget.reachRank(rank: Int, today: LocalDate): Change {
    require(rank in 0..Ranks.MAX) { "Ранг — от 0 до ${Ranks.MAX}" }
    if (rank <= path.rank) return Change()
    return Change(path = path.copy(rank = rank, rankDate = today))
}

/** Срок «подумать» перед «хочу купить» из подушки (Ещё → Настройки → Подушка). */
fun Budget.setCoolingDays(days: Int): Change =
    if (days == path.coolingDays) Change() else Change(path = path.copy(coolingDays = days))

/**
 * Свои суммы подушки (этап 20): первая ступень [one] и «на 3–6 месяцев» [three]; null — по расчёту от трат.
 * Ниже расчётных они не действуют — расчёт главнее (чтобы с друзьями было честно).
 */
fun Budget.setOwnCushion(one: Money?, three: Money?): Change {
    require(one?.isNegative != true && three?.isNegative != true) { "Сумма подушки не бывает меньше нуля" }
    val next = path.copy(cushionOne = one, cushionThree = three)
    return if (next == path) Change() else Change(path = next)
}

/** Взять [amount] из подушки на карты [date] по причине [reason]. */
fun Budget.takeFromCushion(amount: Money, date: LocalDate, reason: CushionReason, note: String = ""): Change {
    require(amount > Money.ZERO) { "Сумма — больше нуля" }
    val id = nextMoveId()
    return Change(cushionMoves = mapOf(id to CushionMove(id, date, amount, reason, note.trim())))
}

/** Положить [amount] с карт в подушку [date] (возврат или пополнение). */
fun Budget.putToCushion(amount: Money, date: LocalDate, note: String = ""): Change {
    require(amount > Money.ZERO) { "Сумма — больше нуля" }
    val id = nextMoveId()
    return Change(cushionMoves = mapOf(id to CushionMove(id, date, -amount, null, note.trim())))
}

/** Темп возврата: по [perMonth] каждое [day]-е число, [count] раз, последний — [until]. */
data class ReturnPace(val perMonth: Money, val day: Int, val count: Int, val first: LocalDate, val until: LocalDate) {
    /** «по 10 000 ₽ 10-го — вернётся к 10 апреля». */
    fun text(money: (Money) -> String): String = "по ${money(perMonth)} $day-го — вернётся к ${Words.dayMonth(until)}"
}

/** Даты возврата: [count] раз по [day]-м числам, начиная с ближайшего после [today]. */
private fun returnDates(today: LocalDate, day: Int, count: Int): List<LocalDate> {
    var ym = today.yearMonth
    val out = ArrayList<LocalDate>()
    while (out.size < count) {
        val d = LocalDate(ym.year, ym.month, minOf(day, daysInMonth(ym.year, ym.month)))
        if (d > today) out += d
        ym = ym.plusMonths(1)
    }
    return out
}

/**
 * Предложить темп возврата [need] (доска «Подушка: взяли и возвращаем»): число — день самого крупного дохода
 * ближайшего месяца (нет — 10-е); срок — самый короткий из 3–12 месяцев, при котором самый низкий остаток
 * не опускается ниже минимума; не вышло — 12 месяцев. Сумма — кратно 1 000 ₽.
 */
fun Forecast.suggestReturn(need: Money): ReturnPace? {
    if (need <= Money.ZERO) return null
    val income = operations.filter { it.kind == com.akenory.planovo.core.model.SectionKind.INCOME && it.date > today && it.date <= today.plusDays(31) }
        .maxByOrNull { it.amount }
    val day = income?.date?.dayOfMonth ?: 10
    val minimum = budget.settings.minimum
    var chosen: ReturnPace? = null
    for (months in listOf(3, 4, 5, 6, 8, 10, 12)) {
        val per = Money(((need.kopecks + months - 1) / months + 99_999) / 100_000 * 100_000)
        val count = ((need.kopecks + per.kopecks - 1) / per.kopecks).toInt()
        val dates = returnDates(today, day, count)
        val pace = ReturnPace(per, day, count, dates.first(), dates.last())
        val trial = budget.apply(budget.returnPlan(need, pace))
        val low = Forecast(trial, today, horizonEnd).days.filter { it.date > today }.minOfOrNull { it.balance }
        if (low == null || low >= minimum) return pace
        chosen = pace
    }
    return chosen
}

/**
 * Темп «по [perMonth] в месяц, пока не наберётся [need]» (этап 23): число — как у [suggestReturn] (день самого
 * крупного дохода ближайшего месяца, нет — 10-е); не больше 24 раз.
 */
fun Forecast.paceFor(perMonth: Money, need: Money): ReturnPace? {
    if (perMonth <= Money.ZERO || need <= Money.ZERO) return null
    val income = operations.filter { it.kind == com.akenory.planovo.core.model.SectionKind.INCOME && it.date > today && it.date <= today.plusDays(31) }
        .maxByOrNull { it.amount }
    val day = income?.date?.dayOfMonth ?: 10
    val count = ((need.kopecks + perMonth.kopecks - 1) / perMonth.kopecks).toInt().coerceIn(1, 24)
    val dates = returnDates(today, day, count)
    return ReturnPace(perMonth, day, count, dates.first(), dates.last())
}

/** Поставить возврат в план: разовые «В подушку» по темпу [pace], последняя — остаток [need]. */
fun Budget.returnPlan(need: Money, pace: ReturnPace): Change {
    var left = need.kopecks
    var change = Change()
    for (d in returnDates(pace.first.plusDays(-1), pace.day, pace.count)) {
        if (left <= 0) break
        val amount = minOf(left, pace.perMonth.kopecks)
        left -= amount
        val id = nextMoveId()
        change += Change(cushionMoves = mapOf(id to CushionMove(id, d, Money(-amount), null, "Возврат в подушку")))
    }
    return change
}

/**
 * «Хочу купить» из подушки — сначала подумать (доска «Взять из подушки»): покупка «Хочу» в «Покупках» на дату
 * через срок «подумать» (или позже, если [canFrom] — когда можно без подушки — ещё дальше не нужно: берём раньшую).
 */
fun Budget.thinkFirst(title: String, amount: Money, categoryId: Long, today: LocalDate): Change {
    val until = today.plusDays(path.coolingDays)
    val p = Purchase(
        id = nextPurchaseId(),
        title = title.trim().ifEmpty { "Покупка из подушки" },
        amount = amount,
        categoryId = categoryId,
        priority = 3,
        status = PurchaseStatus.WANT,
        desiredDate = until,
        note = "Подумать до ${Words.dayMonth(until)} — хотели взять из подушки",
    )
    return addPurchase(p)
}
