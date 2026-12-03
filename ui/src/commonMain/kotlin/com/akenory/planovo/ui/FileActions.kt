package com.akenory.planovo.ui

import com.akenory.planovo.core.io.CopyReason
import kotlinx.datetime.LocalDateTime

/** Действия с файлами и системой — через системные окна (ТЗ 11: без доступа ко всей памяти). */
class FileActions(
    val pickFile: () -> Unit,
    val saveCopy: () -> Unit,
    val pickFolder: () -> Unit = {},
    val askNotifications: () -> Unit = {},
    val notificationsAllowed: Boolean = true,
    /** Сохранить CSV: имя файла и текст. */
    val exportCsv: (String, String) -> Unit = { _, _ -> },
    /** Выбрать файл выписки банка (PDF, Excel, CSV) — для разбора выписки (этап 16). */
    val pickStatement: () -> Unit = {},
    /** Приложение для iPhone: подписи про облака, уведомления, «недавние» и обновления — свои. */
    val iPhone: Boolean = false,
)

/** Страницы внутри «Ещё». */
/** Страница внутри «Ещё»; [WEEK] — недельный разбор (этап 15а), открывается с главной и из уведомления. */
enum class MorePage { GOALS, ADJUSTMENT, REPORTS, CATEGORIES, SETTINGS, FAMILY, HISTORY, WEEK, RESULTS, IMPORT }

/**
 * Копия данных, сделанная перед их заменой, — как её показывает «Ещё» (ТЗ 9): когда и почему.
 * Сами копии хранит платформа; [key] — по нему платформа найдёт файл (на Android — путь).
 */
data class CopyItem(val key: String, val createdAt: LocalDateTime, val reason: CopyReason?)
