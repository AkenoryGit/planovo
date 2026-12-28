@file:OptIn(ExperimentalForeignApi::class)

package com.akenory.planovo.ui.ios

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.isRunning
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.wire.Wire
import com.akenory.planovo.data.BudgetRepository
import com.akenory.planovo.ui.edit.find
import com.akenory.planovo.widget.decodeRef
import com.akenory.planovo.widget.widgetSnapshot
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import platform.Foundation.NSFileManager

/**
 * Виджеты iPhone (шаг 12.6). Рисует их расширение на Swift (WidgetKit, `iosApp/PlanovoWidget`), а данные даёт
 * приложение: снимок `widget.json` в общей папке App Group — после каждой правки, «глаза» и при открытии.
 * Квадратик «прошло» в виджете (iOS 17) отмечает сразу на виджете и пишет просьбу в `marks.json`; приложение
 * вносит её в базу при следующем открытии ([applyMarks]) — с журналом и обменом с семьёй, как обычную правку.
 * Для «прошло как в плане» сумма та же — свободные деньги на виджете от этого не меняются.
 */
internal object IosWidgets {
    const val GROUP = "group.com.akenory.planovo"

    /** Перерисовать виджеты — даёт Swift (`WidgetCenter.reloadAllTimelines`: из Kotlin его не позвать). */
    var reload: () -> Unit = {}

    /** Общая папка приложения и виджета; null — App Group не подключена (сборка без прав). */
    private fun dir(): String? =
        NSFileManager.defaultManager.containerURLForSecurityApplicationGroupIdentifier(GROUP)?.path

    /** Снимок для виджетов: бюджет [budget] на [today] и завтра; данных нет — пустой. */
    fun write(budget: Budget?, today: LocalDate, hide: Boolean) {
        val dir = dir() ?: return
        val text = if (budget == null) """{"version":1,"days":[]}""" else widgetSnapshot(budget, today, hide)
        if (Bundle.writeText("$dir/widget.json", text)) onMain { reload() }
    }

    /** Отметки «прошло», сделанные в виджете, — в базу (каждая — обычной правкой); сколько внесли. */
    suspend fun applyMarks(repository: BudgetRepository, today: LocalDate): Int {
        val dir = dir() ?: return 0
        val path = "$dir/marks.json"
        val text = Bundle.readText(path) ?: return 0
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        val marks = runCatching { Wire.json.parseToJsonElement(text).jsonArray }.getOrNull() ?: return 0
        var applied = 0
        for (mark in marks) {
            val o = runCatching { mark.jsonObject }.getOrNull() ?: continue
            val ref = o["ref"]?.jsonPrimitive?.content?.let(::decodeRef) ?: continue
            val done = o["done"]?.jsonPrimitive?.boolean ?: continue
            val budget = repository.load() ?: return applied
            val op = Forecast(budget, today).find(ref) ?: continue
            val target = if (done) OpStatus.FACT else OpStatus.PLAN
            // Из бюджета уже покупали: потратили остаток или нет, квадратиком не ответить (этап 25).
            if (op.isRunning) continue
            if (op.status != target) {
                runCatching { repository.apply(budget.setStatus(op, target)) }.onSuccess { applied++ }
            }
        }
        return applied
    }
}
