package com.akenory.planovo.ui

import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Goals
import com.akenory.planovo.core.calc.goals
import com.akenory.planovo.core.calc.Home
import com.akenory.planovo.core.calc.PathView
import com.akenory.planovo.core.calc.path
import com.akenory.planovo.core.calc.MonthSummary
import com.akenory.planovo.core.io.CopyReason
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.BudgetStats
import com.akenory.planovo.core.model.stats
import com.akenory.planovo.core.sync.JournalEntry
import com.akenory.planovo.ui.feed.Feed
import kotlinx.datetime.LocalDate

/** Что показывает приложение. */
sealed interface AppState {
    data object Loading : AppState

    /** Данных нет — первый запуск. */
    data object Empty : AppState

    /** Данные есть: прогноз и всё, что из него показывают экраны (считается вне главного потока). */
    class Ready(
        val forecast: Forecast,
        val home: Home,
        val months: List<MonthSummary>,
        val feed: Feed,
        /** «Цели»: долги по плану, подушка, лестница — тоже вне главного потока. */
        val goals: Goals = forecast.budget.goals(forecast.today),
        /** «Путь» (этап 15б): ранг, шаги, задачи, победы. */
        val path: PathView = forecast.budget.path(forecast.today, goals),
    ) : AppState {
        val today: LocalDate get() = forecast.today
    }
}

/** «История изменений» (шаг 11.3): правки страницами, новые первыми; [more] — есть ещё старше. */
data class HistoryPage(val entries: List<JournalEntry> = emptyList(), val more: Boolean = false, val loading: Boolean = true)

/** Кто и когда последним правил запись операции (карточка, в семье): [author] — человек, [createdBy] — кто внёс. */
data class WhoEdited(val author: Long, val createdBy: Long, val millis: Long)

/** Данные, которые ждут подтверждения перед заменой текущих (ТЗ 9: «показывает, что в файле»). */
data class PendingLoad(
    /** Имя файла или описание копии. */
    val title: String,
    val createdAt: String?,
    val source: String?,
    val budget: Budget,
    val reason: CopyReason,
    /** Что сейчас в приложении; null — данных нет. */
    val current: BudgetStats?,
) {
    val stats: BudgetStats get() = budget.stats
}
