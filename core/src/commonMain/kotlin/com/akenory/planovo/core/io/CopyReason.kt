package com.akenory.planovo.core.io

/**
 * Почему сделана копия данных перед их заменой (ТЗ 9). В ядре, потому что её показывают экраны
 * (общий модуль ui) на Android и iPhone; сами копии хранит платформа (на Android — модуль data).
 */
enum class CopyReason(val code: String, val title: String) {
    LOAD_FILE("load", "перед загрузкой из файла"),
    RESTORE_COPY("restore", "перед восстановлением копии"),
    START_OVER("start", "перед «Начать с нуля»"),
    CREATE_FAMILY("family", "перед созданием семьи"),
    JOIN_FAMILY("join", "перед загрузкой данных семьи"),
    ;

    companion object {
        fun of(code: String): CopyReason? = entries.firstOrNull { it.code == code }
    }
}
