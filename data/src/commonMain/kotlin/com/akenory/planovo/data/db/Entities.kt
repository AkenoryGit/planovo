package com.akenory.planovo.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// Таблицы базы (схема 1). Повторяют сущности ядра (ТЗ 4.1):
// суммы — целые копейки, даты — текст «ГГГГ-ММ-ДД» (сортируется как дата),
// перечисления — те же коды, что в файле Planovo («income», «plan», «monthly»…).
// У записей, которые правит человек, есть дата создания и изменения (миллисекунды).
// Связи без каскада проверяются в конце каждой команды: нельзя удалить категорию, пока на неё
// ссылаются операции (ничего не теряется), но можно разом заменить все данные.

/** Общий счёт и настройки расчёта — одна строка с id = 1. Подушка «Целей» — тоже здесь (схема 5). */
@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey val id: Int = 1,
    val startDate: String,
    val startBalance: Long,
    val creditLimit: Long,
    val horizonMonths: Int,
    val minimum: Long,
    val largeOperation: Long,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val cushion: Long = 0,
    @ColumnInfo(defaultValue = "NULL") val cushionDate: String? = null,
    /** «Путь» (схема 6): достигнутый ранг 0–10, когда, дни «подумать» перед покупкой. */
    @ColumnInfo(defaultValue = "0") val rank: Int = 0,
    @ColumnInfo(defaultValue = "NULL") val rankDate: String? = null,
    @ColumnInfo(defaultValue = "7") val coolingDays: Int = 7,
    /** Свои суммы подушки (этап 20), копейки; NULL — по расчёту от трат. */
    @ColumnInfo(defaultValue = "NULL") val cushionOne: Long? = null,
    @ColumnInfo(defaultValue = "NULL") val cushionThree: Long? = null,
)

@Entity(tableName = "sections")
data class SectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** income / expense */
    val kind: String,
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "categories",
    foreignKeys = [
        ForeignKey(entity = SectionEntity::class, parentColumns = ["id"], childColumns = ["sectionId"]),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["parentId"]),
    ],
    indices = [Index("sectionId"), Index("parentId")],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sectionId: Long,
    val name: String,
    /** Есть — это подкатегория. */
    val parentId: Long?,
    val icon: String?,
    val color: Long?,
    val sortOrder: Int,
    val archived: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Регулярная операция: хранится только правило, вхождения считает ядро. */
@Entity(
    tableName = "rules",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"]),
    ],
    indices = [Index("categoryId")],
)
data class RuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long,
    val amount: Long,
    /** monthly / lastDay / weekly / daily / everyNDays / yearly */
    val scheduleType: String,
    /** Число месяца (monthly, yearly). */
    val scheduleDay: Int?,
    /** Дни недели через запятую, 1 — Пн … 7 — Вс (weekly). */
    val scheduleWeekdays: String?,
    /** Интервал в днях (everyNDays). */
    val scheduleEvery: Int?,
    /** Месяц (yearly). */
    val scheduleMonth: Int?,
    val start: String,
    /** Конец датой; null — без конца или по числу раз. */
    val endDate: String?,
    /** Конец после N раз. */
    val endCount: Int?,
    val lastAmount: Long?,
    /** none / previous / next */
    val weekendShift: String,
    val title: String,
    val note: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Запас на непредвиденное (схема 7): прошедшие дни без отметки не считаются. */
    @androidx.room.ColumnInfo(defaultValue = "0") val reserve: Boolean = false,
)

/** Исключение вхождения: ключ — правило и номинальная дата по расписанию. */
@Entity(
    tableName = "occurrence_edits",
    primaryKeys = ["ruleId", "originalDate"],
    foreignKeys = [
        ForeignKey(entity = RuleEntity::class, parentColumns = ["id"], childColumns = ["ruleId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class OccurrenceEditEntity(
    val ruleId: Long,
    val originalDate: String,
    val newDate: String?,
    val newAmount: Long?,
    /** plan / fact / skipped */
    val status: String,
    val note: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "purchases",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"]),
    ],
    indices = [Index("categoryId")],
)
data class PurchaseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val amount: Long,
    val categoryId: Long,
    /** 1 — обязательно … 4 — мечта. */
    val priority: Int,
    /** want / planned / bought / cancelled */
    val status: String,
    val desiredDate: String?,
    val note: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Разовая операция. */
@Entity(
    tableName = "one_offs",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"]),
        ForeignKey(entity = PurchaseEntity::class, parentColumns = ["id"], childColumns = ["purchaseId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("date"), Index("categoryId"), Index("purchaseId")],
)
data class OneOffEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String,
    val amount: Long,
    val categoryId: Long,
    /** plan / fact */
    val status: String,
    /** Как планировали; null — трата «по факту». */
    val plannedAmount: Long?,
    val note: String,
    val purchaseId: Long?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Корректировка счёта: в расчёт идёт разница actual − calculated. */
@Entity(tableName = "adjustments", indices = [Index("date")])
data class AdjustmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String,
    val actual: Long,
    val calculated: Long,
    val note: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Заработок человека (только для наглядности). */
@Entity(tableName = "earners")
data class EarnerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Рабочие дни недели через запятую, 1 — Пн … 7 — Вс. */
    val workdays: String,
    /** Рабочие дни — по производственному календарю. */
    val productionCalendar: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Заработок за месяц «ГГГГ-ММ». */
@Entity(
    tableName = "earner_monthly",
    primaryKeys = ["earnerId", "month"],
    foreignKeys = [
        ForeignKey(entity = EarnerEntity::class, parentColumns = ["id"], childColumns = ["earnerId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class EarnerMonthlyEntity(
    val earnerId: Long,
    val month: String,
    val amount: Long,
)

/** Факт заработка за день. */
@Entity(
    tableName = "earner_daily",
    primaryKeys = ["earnerId", "date"],
    foreignKeys = [
        ForeignKey(entity = EarnerEntity::class, parentColumns = ["id"], childColumns = ["earnerId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class EarnerDailyEntity(
    val earnerId: Long,
    val date: String,
    val amount: Long,
)

/** День производственного календаря: праздник, перенесённый выходной или рабочая суббота. */
@Entity(tableName = "calendar_days")
data class CalendarDayEntity(
    @PrimaryKey val date: String,
    val name: String,
    val workday: Boolean,
)

/**
 * Долг экрана «Цели» (схема 5): остаток по банку на дату сверки и первая сверка; платежи — операции статьи.
 * Один долг на статью — следит ядро (починка после обмена), не база: при слиянии два долга статьи
 * на миг бывают оба, починка убирает лишний следующей правкой.
 */
@Entity(
    tableName = "debts",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"]),
    ],
    indices = [Index("categoryId")],
)
data class DebtEntity(
    @PrimaryKey val id: Long,
    val categoryId: Long,
    val balance: Long,
    val date: String,
    /** Сотые доли процента годовых; null — без процентов. */
    val rate: Int?,
    /** loan / mortgage / family / card */
    val kind: String,
    val startBalance: Long,
    val startDate: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Договор кредита (схема 6, по желанию): сумма, дата выдачи, срок в месяцах, платёж. */
    @ColumnInfo(defaultValue = "NULL") val amount: Long? = null,
    @ColumnInfo(defaultValue = "NULL") val issued: String? = null,
    @ColumnInfo(defaultValue = "NULL") val months: Int? = null,
    @ColumnInfo(defaultValue = "NULL") val payment: Long? = null,
)

/** Движение подушки (схема 6): + взяли, − положили; [reason] — health / breakdown / essential / income / want. */
@Entity(tableName = "cushion_moves")
data class CushionMoveEntity(
    @PrimaryKey val id: Long,
    val date: String,
    val amount: Long,
    val reason: String?,
    val note: String,
    val createdAt: Long,
    val updatedAt: Long,
)
