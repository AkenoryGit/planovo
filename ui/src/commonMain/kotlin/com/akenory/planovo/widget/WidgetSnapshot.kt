package com.akenory.planovo.widget

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Zone
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.plusDays
import com.akenory.planovo.core.text.Spoken
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Снимок для виджетов iPhone (шаг 12.6). Виджет рисует WidgetKit (Swift) и бюджет сам не считает: приложение
 * кладёт ему готовые строки в общую папку (App Group) — на сегодня и на завтра (в полночь виджет переключится
 * сам), после каждой правки и при открытии. Суммы — как на Android-виджете ([WidgetModel.money], [WidgetModel.full]:
 * коротко, «•••••» при «глазе»), для VoiceOver — словами; зона — цвет (ok, minimum, limit).
 */
fun widgetSnapshot(budget: Budget, today: LocalDate, hide: Boolean): String = buildJsonObject {
    put("version", 1)
    put("days", JsonArray(listOf(today, today.plusDays(1)).mapNotNull { day ->
        runCatching { WidgetModel.of(Forecast(budget, day), hide).json() }.getOrNull()
    }))
}.toString()

private fun WidgetModel.json(): JsonObject = buildJsonObject {
    put("date", today.toString())
    put("hide", hide)
    put("balance", full(balance))
    put("balanceSpoken", spoken(balance))
    put("balanceZone", zone(balanceZone))
    put("monthEndLabel", "конец ${MONTHS_SHORT[today.monthNumber - 1]}")
    put("monthEnd", money(monthEnd).noRub())
    put("monthEndSpoken", spoken(monthEnd))
    put("monthEndZone", zone(monthEndZone))
    put("bottom", money(bottom).noRub())
    put("bottomSpoken", spoken(bottom))
    put("bottomDate", bottomDate?.let { shortDate(it, today) } ?: "")
    put("bottomDay", bottomDate?.toString() ?: "")
    put("bottomZone", zone(bottomZone))
    put("bottomWord", bottomWord)
    put("daily", dailyLine() ?: "")
    put("dailySpoken", dailySpoken() ?: "")
    put("dailyWarn", daily?.let { it.overToday || it.overPlan } ?: false)
    put("upcoming", buildJsonArray {
        upcoming.forEach { line ->
            add(buildJsonObject {
                put("day", line.date.toString())
                put("date", marginDate(line.date))
                put("title", line.title)
                put("amount", money(line.amount, showPlus = line.income))
                put("spoken", spoken(line.amount))
                put("income", line.income)
            })
        }
    })
    put("today", buildJsonArray {
        todayOps.forEach { op ->
            add(buildJsonObject {
                put("ref", op.ref)
                put("title", op.title)
                put("amount", money(op.amount, showPlus = op.income))
                put("spoken", spoken(op.amount))
                put("income", op.income)
                put("done", op.done)
                put("running", op.running)
            })
        }
    })
    // График — каждый третий день полугода (61 точка): виджету больше не нужно.
    put("chart", JsonArray(chart.filterIndexed { i, _ -> i % 3 == 0 }.map { v -> v?.let { JsonPrimitive(it) } ?: JsonNull }))
    put("limit", limitLine.kopecks)
}

private fun WidgetModel.spoken(m: Money?): String = when {
    m == null -> "нет данных"
    hide -> "скрыто"
    else -> Spoken.money(m)
}

private fun zone(z: Zone): String = when (z) {
    Zone.OK -> "ok"
    Zone.BELOW_MINIMUM -> "minimum"
    Zone.BELOW_LIMIT -> "limit"
}

/** «сегодня», «завтра», «16 окт». */
private fun shortDate(d: LocalDate, today: LocalDate): String = when (val days = today.daysUntil(d)) {
    0 -> "сегодня"
    1 -> "завтра"
    else -> "${d.dayOfMonth} ${MONTHS_SHORT_GEN[d.monthNumber - 1]}" + if (d.year != today.year && days > 300) " ${d.year}" else ""
}

/** Дата на полях: «16.10». */
private fun marginDate(d: LocalDate): String = "${d.dayOfMonth}.${d.monthNumber.toString().padStart(2, '0')}"

/** Сумма без «₽» — в строках виджета им тесно. */
private fun String.noRub(): String = removeSuffix("${Money.NBSP}₽").removeSuffix(" ₽")

/** Месяц коротко в родительном падеже: «конец окт», «дно · 16 мая». */
private val MONTHS_SHORT = listOf("янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")
private val MONTHS_SHORT_GEN = MONTHS_SHORT
