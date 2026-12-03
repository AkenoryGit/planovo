package com.akenory.planovo.data.db

import com.akenory.planovo.core.edit.Change

/**
 * Правка ядра → строки базы. Дата создания у изменённых записей сохраняется из [existing],
 * дата изменения — [now]; у новых обе — [now].
 */
internal fun Change.toRows(now: Long, existing: BudgetRows): ChangeRows {
    val ruleCreated = existing.rules.associate { it.id to it.createdAt }
    val editCreated = existing.edits.associate { (it.ruleId to it.originalDate) to it.createdAt }
    val oneOffCreated = existing.oneOffs.associate { it.id to it.createdAt }
    val sectionCreated = existing.sections.associate { it.id to it.createdAt }
    val categoryCreated = existing.categories.associate { it.id to it.createdAt }
    val purchaseCreated = existing.purchases.associate { it.id to it.createdAt }
    val adjustmentCreated = existing.adjustments.associate { it.id to it.createdAt }
    val earnerCreated = existing.earners.associate { it.id to it.createdAt }
    val debtCreated = existing.debts.associate { it.id to it.createdAt }
    val newCushion = cushion
    val newPath = path
    val moveCreated = existing.cushionMoves.associate { it.id to it.createdAt }
    val putEarners = earners.values.filterNotNull()
    val existingSubcategories = existing.categories.filter { it.parentId != null }.map { it.id }.toSet()
    return ChangeRows(
        putRules = rules.values.filterNotNull().map { r ->
            r.toEntity(now).copy(createdAt = ruleCreated[r.id] ?: now)
        },
        removeRules = rules.filterValues { it == null }.keys.toList(),
        putEdits = edits.values.filterNotNull().map { e ->
            val key = e.ruleId to e.originalDate.toString()
            e.toEntity(now).copy(createdAt = editCreated[key] ?: now)
        },
        removeEdits = edits.filterValues { it == null }.keys.map { it.ruleId to it.originalDate.toString() },
        putOneOffs = oneOffs.values.filterNotNull().map { o ->
            o.toEntity(now).copy(createdAt = oneOffCreated[o.id] ?: now)
        },
        removeOneOffs = oneOffs.filterValues { it == null }.keys.toList(),
        putSections = sections.values.filterNotNull().map { it.toEntity(now).copy(createdAt = sectionCreated[it.id] ?: now) },
        removeSections = sections.filterValues { it == null }.keys.toList(),
        putCategories = categories.values.filterNotNull().map { it.toEntity(now).copy(createdAt = categoryCreated[it.id] ?: now) },
        removeCategories = categories.filterValues { it == null }.keys.toList(),
        removedSubcategories = categories.filterValues { it == null }.keys.filter { it in existingSubcategories }.toSet(),
        putPurchases = purchases.values.filterNotNull().map { it.toEntity(now).copy(createdAt = purchaseCreated[it.id] ?: now) },
        removePurchases = purchases.filterValues { it == null }.keys.toList(),
        putAdjustments = adjustments.values.filterNotNull().map { it.toEntity(now).copy(createdAt = adjustmentCreated[it.id] ?: now) },
        removeAdjustments = adjustments.filterValues { it == null }.keys.toList(),
        putEarners = putEarners.map {
            EarnerEntity(it.id, it.name, Codes.weekdays(it.workdays), it.productionCalendar, earnerCreated[it.id] ?: now, now)
        },
        putEarnerMonthly = putEarners.flatMap { e ->
            e.monthly.entries.sortedBy { it.key }.map { (month, amount) -> EarnerMonthlyEntity(e.id, month.toString(), amount.kopecks) }
        },
        putEarnerDaily = putEarners.flatMap { e ->
            e.dailyFacts.entries.sortedBy { it.key }.map { (day, amount) -> EarnerDailyEntity(e.id, day.toString(), amount.kopecks) }
        },
        removeEarners = earners.filterValues { it == null }.keys.toList(),
        putCalendar = calendar.values.filterNotNull().map { CalendarDayEntity(it.date.toString(), it.name, it.workday) },
        removeCalendar = calendar.filterValues { it == null }.keys.map { it.toString() },
        putDebts = debts.values.filterNotNull().map { it.toEntity(now).copy(createdAt = debtCreated[it.id] ?: now) },
        removeDebts = debts.filterValues { it == null }.keys.toList(),
        putCushionMoves = cushionMoves.values.filterNotNull().map { it.toEntity(now).copy(createdAt = moveCreated[it.id] ?: now) },
        removeCushionMoves = cushionMoves.filterValues { it == null }.keys.toList(),
        putAccount = if (account == null && settings == null && newCushion == null && newPath == null) null else existing.account.let { row ->
            row.copy(
                startDate = account?.startDate?.toString() ?: row.startDate,
                startBalance = account?.startBalance?.kopecks ?: row.startBalance,
                creditLimit = account?.creditLimit?.kopecks ?: row.creditLimit,
                horizonMonths = settings?.horizonMonths ?: row.horizonMonths,
                minimum = settings?.minimum?.kopecks ?: row.minimum,
                largeOperation = settings?.largeOperation?.kopecks ?: row.largeOperation,
                cushion = newCushion?.amount?.kopecks ?: row.cushion,
                cushionDate = if (newCushion != null) newCushion.date?.toString() else row.cushionDate,
                rank = newPath?.rank ?: row.rank,
                rankDate = if (newPath != null) newPath.rankDate?.toString() else row.rankDate,
                coolingDays = newPath?.coolingDays ?: row.coolingDays,
                cushionOne = if (newPath != null) newPath.cushionOne?.kopecks else row.cushionOne,
                cushionThree = if (newPath != null) newPath.cushionThree?.kopecks else row.cushionThree,
                updatedAt = now,
            )
        },
    )
}
