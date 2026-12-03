package com.akenory.planovo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

/** Все строки бюджета разом — из них собирается [com.akenory.planovo.core.model.Budget]. */
data class BudgetRows(
    val account: AccountEntity,
    val sections: List<SectionEntity>,
    val categories: List<CategoryEntity>,
    val rules: List<RuleEntity>,
    val edits: List<OccurrenceEditEntity>,
    val purchases: List<PurchaseEntity>,
    val oneOffs: List<OneOffEntity>,
    val adjustments: List<AdjustmentEntity>,
    val earners: List<EarnerEntity>,
    val earnerMonthly: List<EarnerMonthlyEntity>,
    val earnerDaily: List<EarnerDailyEntity>,
    val calendar: List<CalendarDayEntity>,
    val debts: List<DebtEntity> = emptyList(),
    val cushionMoves: List<CushionMoveEntity> = emptyList(),
)

@Dao
abstract class BudgetDao {

    // ——— Чтение ———

    @Query("SELECT * FROM account WHERE id = 1")
    abstract suspend fun account(): AccountEntity?

    @Query("SELECT * FROM sections ORDER BY id")
    abstract suspend fun sections(): List<SectionEntity>

    @Query("SELECT * FROM categories ORDER BY id")
    abstract suspend fun categories(): List<CategoryEntity>

    @Query("SELECT * FROM rules ORDER BY id")
    abstract suspend fun rules(): List<RuleEntity>

    @Query("SELECT * FROM occurrence_edits ORDER BY ruleId, originalDate")
    abstract suspend fun edits(): List<OccurrenceEditEntity>

    @Query("SELECT * FROM purchases ORDER BY id")
    abstract suspend fun purchases(): List<PurchaseEntity>

    @Query("SELECT * FROM one_offs ORDER BY id")
    abstract suspend fun oneOffs(): List<OneOffEntity>

    @Query("SELECT * FROM adjustments ORDER BY id")
    abstract suspend fun adjustments(): List<AdjustmentEntity>

    @Query("SELECT * FROM earners ORDER BY id")
    abstract suspend fun earners(): List<EarnerEntity>

    @Query("SELECT * FROM earner_monthly ORDER BY earnerId, month")
    abstract suspend fun earnerMonthly(): List<EarnerMonthlyEntity>

    @Query("SELECT * FROM earner_daily ORDER BY earnerId, date")
    abstract suspend fun earnerDaily(): List<EarnerDailyEntity>

    @Query("SELECT * FROM calendar_days ORDER BY date")
    abstract suspend fun calendar(): List<CalendarDayEntity>

    @Query("SELECT * FROM debts ORDER BY id")
    abstract suspend fun debts(): List<DebtEntity>

    @Query("SELECT * FROM cushion_moves ORDER BY date, id")
    abstract suspend fun cushionMoves(): List<CushionMoveEntity>

    /** Весь бюджет одним согласованным снимком; null — данных ещё нет. */
    @Transaction
    open suspend fun load(): BudgetRows? {
        val account = account() ?: return null
        return BudgetRows(
            account = account,
            sections = sections(),
            categories = categories(),
            rules = rules(),
            edits = edits(),
            purchases = purchases(),
            oneOffs = oneOffs(),
            adjustments = adjustments(),
            earners = earners(),
            earnerMonthly = earnerMonthly(),
            earnerDaily = earnerDaily(),
            calendar = calendar(),
            debts = debts(),
            cushionMoves = cushionMoves(),
        )
    }

    // ——— Запись ———

    @Insert
    abstract suspend fun insertAccount(row: AccountEntity)

    @Insert
    abstract suspend fun insertSections(rows: List<SectionEntity>)

    @Insert
    abstract suspend fun insertCategories(rows: List<CategoryEntity>)

    @Insert
    abstract suspend fun insertRules(rows: List<RuleEntity>)

    @Insert
    abstract suspend fun insertEdits(rows: List<OccurrenceEditEntity>)

    @Insert
    abstract suspend fun insertPurchases(rows: List<PurchaseEntity>)

    @Insert
    abstract suspend fun insertOneOffs(rows: List<OneOffEntity>)

    @Insert
    abstract suspend fun insertAdjustments(rows: List<AdjustmentEntity>)

    @Insert
    abstract suspend fun insertEarners(rows: List<EarnerEntity>)

    @Insert
    abstract suspend fun insertEarnerMonthly(rows: List<EarnerMonthlyEntity>)

    @Insert
    abstract suspend fun insertEarnerDaily(rows: List<EarnerDailyEntity>)

    @Insert
    abstract suspend fun insertCalendar(rows: List<CalendarDayEntity>)

    @Insert
    abstract suspend fun insertDebts(rows: List<DebtEntity>)

    @Insert
    abstract suspend fun insertCushionMoves(rows: List<CushionMoveEntity>)

    @Query("DELETE FROM account")
    abstract suspend fun deleteAccount()

    @Query("DELETE FROM sections")
    abstract suspend fun deleteSections()

    @Query("DELETE FROM categories")
    abstract suspend fun deleteCategories()

    @Query("DELETE FROM rules")
    abstract suspend fun deleteRules()

    @Query("DELETE FROM occurrence_edits")
    abstract suspend fun deleteEdits()

    @Query("DELETE FROM purchases")
    abstract suspend fun deletePurchases()

    @Query("DELETE FROM one_offs")
    abstract suspend fun deleteOneOffs()

    @Query("DELETE FROM adjustments")
    abstract suspend fun deleteAdjustments()

    @Query("DELETE FROM earners")
    abstract suspend fun deleteEarners()

    @Query("DELETE FROM earner_monthly")
    abstract suspend fun deleteEarnerMonthly()

    @Query("DELETE FROM earner_daily")
    abstract suspend fun deleteEarnerDaily()

    @Query("DELETE FROM calendar_days")
    abstract suspend fun deleteCalendar()

    @Query("DELETE FROM debts")
    abstract suspend fun deleteDebts()

    @Query("DELETE FROM cushion_moves")
    abstract suspend fun deleteCushionMoves()

    /**
     * Заменить все данные (импорт, восстановление копии) — одной транзакцией:
     * при любой ошибке в базе остаётся то, что было.
     * Порядок вставки — от родителей к детям (связи проверяются сразу).
     */
    @Transaction
    open suspend fun replaceAll(rows: BudgetRows) {
        deleteAll()
        insertSections(rows.sections)
        // Сначала категории, потом подкатегории.
        insertCategories(rows.categories.sortedBy { if (it.parentId == null) 0 else 1 })
        insertRules(rows.rules)
        insertEdits(rows.edits)
        insertPurchases(rows.purchases)
        insertOneOffs(rows.oneOffs)
        insertAdjustments(rows.adjustments)
        insertEarners(rows.earners)
        insertEarnerMonthly(rows.earnerMonthly)
        insertEarnerDaily(rows.earnerDaily)
        insertCalendar(rows.calendar)
        insertDebts(rows.debts)
        insertCushionMoves(rows.cushionMoves)
        insertAccount(rows.account)
    }

    /** Удаляет всё — от детей к родителям. */
    protected open suspend fun deleteAll() {
        deleteDebts()
        deleteCushionMoves()
        deleteOneOffs()
        deletePurchases()
        deleteEdits()
        deleteRules()
        deleteCategories()
        deleteSections()
        deleteAdjustments()
        deleteEarnerMonthly()
        deleteEarnerDaily()
        deleteEarners()
        deleteCalendar()
        deleteAccount()
    }

    // ——— Правки (ТЗ 6: каждая правка — одной транзакцией, с отменой) ———

    @Upsert
    abstract suspend fun upsertRules(rows: List<RuleEntity>)

    @Upsert
    abstract suspend fun upsertEdits(rows: List<OccurrenceEditEntity>)

    @Upsert
    abstract suspend fun upsertOneOffs(rows: List<OneOffEntity>)

    @Upsert
    abstract suspend fun upsertSections(rows: List<SectionEntity>)

    @Upsert
    abstract suspend fun upsertCategories(rows: List<CategoryEntity>)

    @Upsert
    abstract suspend fun upsertPurchases(rows: List<PurchaseEntity>)

    @Upsert
    abstract suspend fun upsertAdjustments(rows: List<AdjustmentEntity>)

    @Upsert
    abstract suspend fun upsertAccount(row: AccountEntity)

    @Upsert
    abstract suspend fun upsertEarners(rows: List<EarnerEntity>)

    @Query("DELETE FROM earner_monthly WHERE earnerId IN (:ids)")
    abstract suspend fun deleteEarnerMonthlyOf(ids: List<Long>)

    @Query("DELETE FROM earner_daily WHERE earnerId IN (:ids)")
    abstract suspend fun deleteEarnerDailyOf(ids: List<Long>)

    @Query("DELETE FROM earners WHERE id IN (:ids)")
    abstract suspend fun deleteEarnersById(ids: List<Long>)

    @Upsert
    abstract suspend fun upsertCalendar(rows: List<CalendarDayEntity>)

    @Query("DELETE FROM calendar_days WHERE date IN (:dates)")
    abstract suspend fun deleteCalendarDays(dates: List<String>)

    @Upsert
    abstract suspend fun upsertDebts(rows: List<DebtEntity>)

    @Query("DELETE FROM debts WHERE id IN (:ids)")
    abstract suspend fun deleteDebtsById(ids: List<Long>)

    @Upsert
    abstract suspend fun upsertCushionMoves(rows: List<CushionMoveEntity>)

    @Query("DELETE FROM cushion_moves WHERE id IN (:ids)")
    abstract suspend fun deleteCushionMovesById(ids: List<Long>)

    /** Когда последний раз что-то вносили или отмечали (миллисекунды); null — ни разу. */
    @Query(
        "SELECT MAX(t) FROM (" +
            "SELECT MAX(updatedAt) AS t FROM one_offs UNION ALL " +
            "SELECT MAX(updatedAt) FROM occurrence_edits UNION ALL " +
            "SELECT MAX(updatedAt) FROM adjustments UNION ALL " +
            "SELECT MAX(updatedAt) FROM purchases UNION ALL " +
            "SELECT MAX(updatedAt) FROM rules)",
    )
    abstract suspend fun lastEditedAt(): Long?

    @Query("DELETE FROM adjustments WHERE id IN (:ids)")
    abstract suspend fun deleteAdjustmentsById(ids: List<Long>)

    @Query("DELETE FROM sections WHERE id IN (:ids)")
    abstract suspend fun deleteSectionsById(ids: List<Long>)

    @Query("DELETE FROM categories WHERE id IN (:ids)")
    abstract suspend fun deleteCategoriesById(ids: List<Long>)

    @Query("DELETE FROM purchases WHERE id IN (:ids)")
    abstract suspend fun deletePurchasesById(ids: List<Long>)

    @Query("DELETE FROM rules WHERE id IN (:ids)")
    abstract suspend fun deleteRulesById(ids: List<Long>)

    @Query("DELETE FROM occurrence_edits WHERE ruleId = :ruleId AND originalDate = :originalDate")
    abstract suspend fun deleteEdit(ruleId: Long, originalDate: String)

    @Query("DELETE FROM one_offs WHERE id IN (:ids)")
    abstract suspend fun deleteOneOffsById(ids: List<Long>)

    /**
     * Записать правку. Порядок — из-за связей, которые проверяются сразу после каждой команды:
     * разделы → статьи (сначала верхние, потом подкатегории) → правила → исключения →
     * удаление правил (их исключения уходят вместе с ними) → покупки → разовые → долги →
     * удаление разовых, покупок и долгов → удаление статей (сначала подкатегории) → удаление разделов.
     * Так новая статья появляется раньше операций в ней, а удаляется — после того, как операции перенесены.
     * Вызывать внутри транзакции.
     */
    open suspend fun writeChange(rows: ChangeRows) {
        if (rows.putSections.isNotEmpty()) upsertSections(rows.putSections)
        val (roots, subs) = rows.putCategories.partition { it.parentId == null }
        if (roots.isNotEmpty()) upsertCategories(roots)
        if (subs.isNotEmpty()) upsertCategories(subs)
        if (rows.putRules.isNotEmpty()) upsertRules(rows.putRules)
        rows.removeEdits.forEach { (ruleId, date) -> deleteEdit(ruleId, date) }
        if (rows.putEdits.isNotEmpty()) upsertEdits(rows.putEdits)
        if (rows.removeRules.isNotEmpty()) deleteRulesById(rows.removeRules)
        if (rows.putPurchases.isNotEmpty()) upsertPurchases(rows.putPurchases)
        if (rows.putOneOffs.isNotEmpty()) upsertOneOffs(rows.putOneOffs)
        if (rows.removeOneOffs.isNotEmpty()) deleteOneOffsById(rows.removeOneOffs)
        if (rows.removePurchases.isNotEmpty()) deletePurchasesById(rows.removePurchases)
        if (rows.removeDebts.isNotEmpty()) deleteDebtsById(rows.removeDebts)
        if (rows.putDebts.isNotEmpty()) upsertDebts(rows.putDebts)
        if (rows.removeCategories.isNotEmpty()) {
            val (subIds, rootIds) = rows.removeCategories.partition { it in rows.removedSubcategories }
            if (subIds.isNotEmpty()) deleteCategoriesById(subIds)
            if (rootIds.isNotEmpty()) deleteCategoriesById(rootIds)
        }
        if (rows.removeSections.isNotEmpty()) deleteSectionsById(rows.removeSections)
        rows.putAccount?.let { upsertAccount(it) }
        // Человек с заработком — целиком: строка человека, затем его месяцы и факты заново.
        if (rows.putEarners.isNotEmpty()) {
            upsertEarners(rows.putEarners)
            val ids = rows.putEarners.map { it.id }
            deleteEarnerMonthlyOf(ids)
            deleteEarnerDailyOf(ids)
            if (rows.putEarnerMonthly.isNotEmpty()) insertEarnerMonthly(rows.putEarnerMonthly)
            if (rows.putEarnerDaily.isNotEmpty()) insertEarnerDaily(rows.putEarnerDaily)
        }
        if (rows.removeEarners.isNotEmpty()) deleteEarnersById(rows.removeEarners)
        if (rows.removeCalendar.isNotEmpty()) deleteCalendarDays(rows.removeCalendar)
        if (rows.putCalendar.isNotEmpty()) upsertCalendar(rows.putCalendar)
        // Корректировки ни с чем не связаны — порядок не важен.
        if (rows.removeAdjustments.isNotEmpty()) deleteAdjustmentsById(rows.removeAdjustments)
        if (rows.putAdjustments.isNotEmpty()) upsertAdjustments(rows.putAdjustments)
        if (rows.removeCushionMoves.isNotEmpty()) deleteCushionMovesById(rows.removeCushionMoves)
        if (rows.putCushionMoves.isNotEmpty()) upsertCushionMoves(rows.putCushionMoves)
    }
}

/** Правка в строках базы: что поставить и что убрать. */
data class ChangeRows(
    val putRules: List<RuleEntity> = emptyList(),
    val removeRules: List<Long> = emptyList(),
    val putEdits: List<OccurrenceEditEntity> = emptyList(),
    val removeEdits: List<Pair<Long, String>> = emptyList(),
    val putOneOffs: List<OneOffEntity> = emptyList(),
    val removeOneOffs: List<Long> = emptyList(),
    val putSections: List<SectionEntity> = emptyList(),
    val removeSections: List<Long> = emptyList(),
    val putCategories: List<CategoryEntity> = emptyList(),
    val removeCategories: List<Long> = emptyList(),
    /** Какие из удаляемых статей — подкатегории (их удаляем раньше родителей). */
    val removedSubcategories: Set<Long> = emptySet(),
    val putPurchases: List<PurchaseEntity> = emptyList(),
    val removePurchases: List<Long> = emptyList(),
    val putAdjustments: List<AdjustmentEntity> = emptyList(),
    val removeAdjustments: List<Long> = emptyList(),
    /** Счёт и настройки расчёта — целиком новая строка; null — не меняются. */
    val putAccount: AccountEntity? = null,
    val putEarners: List<EarnerEntity> = emptyList(),
    /** Все месяцы и факты записываемых людей (прежние удаляются). */
    val putEarnerMonthly: List<EarnerMonthlyEntity> = emptyList(),
    val putEarnerDaily: List<EarnerDailyEntity> = emptyList(),
    val removeEarners: List<Long> = emptyList(),
    val putCalendar: List<CalendarDayEntity> = emptyList(),
    val removeCalendar: List<String> = emptyList(),
    val putDebts: List<DebtEntity> = emptyList(),
    val removeDebts: List<Long> = emptyList(),
    val putCushionMoves: List<CushionMoveEntity> = emptyList(),
    val removeCushionMoves: List<Long> = emptyList(),
)
