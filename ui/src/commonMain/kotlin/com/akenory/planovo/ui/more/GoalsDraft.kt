package com.akenory.planovo.ui.more

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Goals
import com.akenory.planovo.core.edit.kindFromName
import com.akenory.planovo.core.edit.rateFromName
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Debt
import com.akenory.planovo.core.model.DebtKind
import com.akenory.planovo.core.text.AmountInput
import com.akenory.planovo.core.text.Spoken
import com.akenory.planovo.core.text.Words
import com.akenory.planovo.core.yearMonth
import kotlinx.datetime.LocalDate

/**
 * Черновик долга (экран «Цели»): остаток по банку на дату, ставка (можно пусто — без процентов) и вид.
 * Статья [categoryId] — та, в которой платежи по долгу; [existing] — долг уже вписан (тогда это сверка).
 */
data class DebtDraft(
    val categoryId: Long,
    val balance: String,
    val date: LocalDate,
    val rate: String,
    val kind: DebtKind,
    val existing: Boolean,
) {
    val balanceMoney: Money? get() = Money.parse(balance)?.takeIf { !it.isNegative }

    val balanceError: String?
        get() = when {
            balance.isBlank() -> null
            Money.parse(balance) == null -> "Не похоже на сумму"
            Money.parse(balance)!!.isNegative -> "Остаток — от нуля"
            else -> null
        }

    /** Ставка в сотых долях процента; null — пусто (без процентов) или не похоже на ставку (см. [rateError]). */
    val rateValue: Int? get() = parseRate(rate)

    val rateError: String? get() = if (rate.isNotBlank() && parseRate(rate) == null) "Ставка — число от 0 до 100" else null

    val isValid: Boolean get() = balanceMoney != null && rateError == null

    companion object {
        /** Долг статьи: вписанный — его остаток и ставка; новый — ставка и вид из названия статьи, дата — сегодня. */
        fun of(budget: Budget, categoryId: Long, today: LocalDate): DebtDraft {
            val debt = budget.debts.firstOrNull { it.categoryId == categoryId }
            val name = budget.category(categoryId).name
            return if (debt != null) {
                DebtDraft(categoryId, AmountInput.display(AmountInput.of(debt.balance)), today, rateText(debt.rate), debt.kind, existing = true)
            } else {
                DebtDraft(categoryId, "", today, rateText(rateFromName(name)), kindFromName(name), existing = false)
            }
        }

        /** «27,9» из 2790; null — пусто. */
        fun rateText(rate: Int?): String {
            if (rate == null) return ""
            val whole = rate / 100
            val fraction = (rate % 100).toString().padStart(2, '0').trimEnd('0')
            return if (fraction.isEmpty()) "$whole" else "$whole,$fraction"
        }

        /** «27,9», «27.9 %», «21» → сотые доли процента; пусто или не похоже — null. */
        fun parseRate(text: String): Int? {
            val s = text.trim().removeSuffix("%").trim().replace('.', ',')
            if (s.isEmpty()) return null
            val parts = s.split(',')
            if (parts.size > 2) return null
            val whole = parts[0].ifEmpty { "0" }
            val fraction = parts.getOrElse(1) { "" }
            if (!whole.all { it in '0'..'9' } || !fraction.all { it in '0'..'9' } || whole.length > 3 || fraction.length > 2) return null
            val value = whole.toInt() * 100 + fraction.padEnd(2, '0').toInt()
            return value.takeIf { it <= Debt.MAX_RATE }
        }
    }
}

/** Черновик подушки: сколько в ней сейчас (как ввели). */
data class CushionDraft(val amount: String) {
    val money: Money? get() = if (amount.isBlank()) Money.ZERO else Money.parse(amount)?.takeIf { !it.isNegative }
    val error: String? get() = if (money == null) "Сумма от нуля" else null

    companion object {
        fun of(goals: Goals): CushionDraft =
            CushionDraft(if (goals.cushion.amount == Money.ZERO) "" else AmountInput.display(AmountInput.of(goals.cushion.amount)))
    }
}

/** Названия ступеней лестницы семьи (сводка проекта «Финансы», раздел 7) и что на них нужно. */
val LEVEL_TITLES = listOf(
    "Без минуса" to "Подушка 100 тыс, новых долгов нет: ни рассрочек, ни займов у родных",
    "Без дорогих долгов" to "Закрыты все потребкредиты и карты, остались только ипотеки",
    "Безопасность" to "Подушка 550 тыс (3 месяца обязательных трат), затем 1,1 млн",
    "Жизнь без отказов в базовом" to "Копилки на море и развитие, 10 % дохода — в капитал",
    "Комфорт" to "Плюс 100 тыс в месяц на вещи",
    "Идеал" to "Плюс 100 тыс в месяц на машину",
    "Жильё оплачено" to "Ипотеки закрыты или их платит капитал",
    "Работа в удовольствие" to "Капитал даёт половину расходов",
    "Финансовая независимость" to "Капитал покрывает все расходы",
    "Идеал без работы" to "Капитал даёт около 440 тыс в месяц",
)

/**
 * Короткая строка цели — для «Сегодня» и оглавления «Ещё»: «Уровень 2 — апрель 2028 · осталось 1,43 млн»,
 * «Уровень 3 — подушка 340 тыс из 550 тыс». [money] — как показать сумму (при «глазе» — точки);
 * null — показывать нечего (ничего не вписано или все три измеримые ступени взяты).
 */
fun goalLine(goals: Goals, money: (Money) -> String = { it.formatBrief() }): String? {
    if (!goals.started) return null
    return when (goals.current) {
        1, 3 -> "Уровень ${goals.current} — подушка ${money(goals.cushion.amount)} из ${money(goals.cushionTarget)}"
        2 -> {
            val left = "осталось ${money(goals.loansLeft)}"
            val date = goals.levelTwo
            when {
                date != null && goals.levelTwoComplete -> "Уровень 2 — ${Words.monthLower(date.yearMonth)} · $left"
                goals.loanSuggestions.isNotEmpty() -> "Уровень 2 — $left · впишите остатки"
                else -> "Уровень 2 — $left · план не закрывает кредиты"
            }
        }
        else -> null
    }
}

/** Та же строка для TalkBack и VoiceOver: суммы словами. */
fun goalLineSpoken(goals: Goals): String? = goalLine(goals) { Spoken.money(it) }

/** Сколько пройдено к текущей цели (0…1): к уровню 2 — погашено потребкредитов, к 1 и 3 — собрано подушки. */
fun goalProgress(goals: Goals): Float? = when (goals.current) {
    2 -> goals.loansProgress
    1, 3 -> if (goals.cushionTarget <= Money.ZERO) 1f else (goals.cushion.amount.kopecks.toDouble() / goals.cushionTarget.kopecks).toFloat().coerceIn(0f, 1f)
    else -> null
}
