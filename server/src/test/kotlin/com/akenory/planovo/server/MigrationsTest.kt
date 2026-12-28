package com.akenory.planovo.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Схема базы: с нуля — все версии по порядку, повторный запуск — ничего не меняет. */
class MigrationsTest {
    @Test
    fun appliesOnceInOrder() {
        TestDb.empty().use { db ->
            assertEquals(Migrations.scripts.map { it.first }, db.migrate())
            assertEquals(emptyList(), db.migrate())
            val versions = db.tx { c -> c.query("SELECT version FROM schema_version ORDER BY version") { it.getInt(1) } }
            assertEquals((1..Migrations.latest).toList(), versions)
            val tables = db.tx { c ->
                c.query("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'") { it.getString(1) }.toSet()
            }
            assertTrue(tables.containsAll(setOf("users", "families", "members", "devices", "changes", "schema_version", "login_codes", "login_sends", "invites", "invite_failures", "crash_reports")), "$tables")
            val assistant = setOf("clients", "connections", "spent_refresh", "actions", "reviews", "rows").map { "assistant_$it" }
            assertTrue(tables.containsAll(assistant), "$tables")
        }
    }

    @Test
    fun versionsAreConsecutive() {
        // Новая версия — следующий номер и свой файл в ресурсах.
        assertEquals((1..Migrations.scripts.size).toList(), Migrations.scripts.map { it.first })
        for ((_, path) in Migrations.scripts) {
            assertTrue(Migrations::class.java.classLoader.getResource(path) != null, "нет файла $path")
        }
    }

    @Test
    fun oneFamilyPerPerson() {
        TestDb.fresh().use { db ->
            val accounts = Accounts()
            val failed = runCatching {
                db.tx { c ->
                    val u = accounts.createUser(c, "a@test")
                    accounts.createFamily(c, u)
                    accounts.createFamily(c, u)
                }
            }
            assertTrue(failed.isFailure, "человек — только в одной семье")
        }
    }
}
