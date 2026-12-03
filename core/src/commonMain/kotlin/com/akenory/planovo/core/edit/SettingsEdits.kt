package com.akenory.planovo.core.edit

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget

// Настройки расчёта (ТЗ 4.1, 5.5): горизонт, минимум, лимиты кредиток, порог крупной операции.

/** Горизонты прогноза на выбор (ТЗ 2): 12, 24 или 36 месяцев. */
val HORIZONS: List<Int> = listOf(12, 24, 36)

/**
 * Поменять настройки расчёта и лимиты кредиток — одной правкой с отменой.
 * Неверные значения — [IllegalArgumentException] с понятным текстом.
 */
fun Budget.updateSettings(horizonMonths: Int, minimum: Money, creditLimit: Money, largeOperation: Money): Change {
    require(horizonMonths in HORIZONS) { "Горизонт — 12, 24 или 36 месяцев" }
    require(!creditLimit.isNegative) { "Лимиты кредиток не бывают меньше нуля" }
    require(largeOperation > Money.ZERO) { "Порог крупной операции — больше нуля" }
    val newSettings = settings.copy(horizonMonths = horizonMonths, minimum = minimum, largeOperation = largeOperation)
    val newAccount = account.copy(creditLimit = creditLimit)
    return Change(
        settings = newSettings.takeIf { it != settings },
        account = newAccount.takeIf { it != account },
    )
}

