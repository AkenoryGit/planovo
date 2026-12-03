package com.akenory.planovo.ui

/** Типы файлов выписок банков (этап 16) — для системного выбора файла; те же — в фильтре «Поделиться» манифеста. */
object StatementFiles {
    val MIME_TYPES = arrayOf(
        "application/pdf",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-excel",
        "text/csv",
        "text/comma-separated-values",
        "text/plain",
        "application/octet-stream",
    )
}
