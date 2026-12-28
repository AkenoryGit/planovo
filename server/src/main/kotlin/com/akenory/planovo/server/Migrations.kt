package com.akenory.planovo.server

/**
 * Схема базы по версиям: `db/V<n>__*.sql` в ресурсах. При запуске сервер применяет те, что ещё не
 * применены, по порядку; каждая — целиком или никак (в PostgreSQL изменения схемы — тоже в транзакции).
 * Применённые записаны в `schema_version`. Готовую версию не меняем — только новая следующая.
 */
object Migrations {
    /** Номер → файл в ресурсах. Новую версию — дописать сюда. */
    val scripts: List<Pair<Int, String>> = listOf(
        1 to "db/V1__init.sql",
        2 to "db/V2__accounts.sql",
        3 to "db/V3__crashes.sql",
        4 to "db/V4__friends.sql",
        5 to "db/V5__assistant.sql",
    )

    /** Ключ блокировки: два запуска сервера одновременно не применяют схему дважды. */
    private const val LOCK = 7_710_001L

    /** Возвращает номера применённых сейчас версий. */
    fun run(db: Db): List<Int> = db.tx { c ->
        c.queryOne("SELECT pg_advisory_xact_lock(?)", LOCK) { }
        c.createStatement().use {
            it.execute("CREATE TABLE IF NOT EXISTS schema_version (version int PRIMARY KEY, applied_at timestamptz NOT NULL DEFAULT now())")
        }
        val done = c.query("SELECT version FROM schema_version") { it.getInt(1) }.toSet()
        val applied = ArrayList<Int>()
        for ((version, path) in scripts) {
            if (version in done) continue
            val sql = Migrations::class.java.classLoader.getResource(path)?.readText()
                ?: error("Нет файла схемы $path")
            c.createStatement().use { it.execute(sql) }
            c.update("INSERT INTO schema_version (version) VALUES (?)", version)
            applied += version
        }
        applied
    }

    /** Последняя версия схемы. */
    val latest: Int get() = scripts.maxOf { it.first }
}
