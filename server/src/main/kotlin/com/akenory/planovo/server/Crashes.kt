package com.akenory.planovo.server

import com.akenory.planovo.core.io.Crashes
import com.akenory.planovo.core.wire.CrashGroup
import com.akenory.planovo.core.wire.CrashGroups
import com.akenory.planovo.core.wire.CrashReport
import com.akenory.planovo.core.wire.CrashSeen
import com.akenory.planovo.core.wire.Done
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.security.MessageDigest
import java.sql.Connection
import java.time.OffsetDateTime

/**
 * Отчёты о сбоях (этап 14.5, `docs/plan.md`): телефон присылает отчёт, когда человек согласился («Отправить»), —
 * без входа (сбой бывает и до входа). Сервер чистит его ещё раз ([Crashes.clean]), хранит 90 дней и отдаёт
 * сбоями (по отпечатку) workflow «Сбои» в закрытом архиве — по служебному ключу.
 *
 * Пределы: с одного адреса — 20 отчётов в час, всего — 500 в сутки.
 */
class CrashStore {
    fun add(c: Connection, report: CrashReport, ip: String?) {
        if (ip != null) {
            val (count, freeIn) = c.queryOne(
                "SELECT count(*), COALESCE(EXTRACT(EPOCH FROM min(received_at) + interval '1 hour' - now())::int, 0) " +
                    "FROM crash_reports WHERE ip = ? AND received_at > now() - interval '1 hour'",
                ip,
            ) { it.getInt(1) to it.getInt(2) }!!
            if (count >= PER_IP_HOUR) throw Errors.tooMany(freeIn.coerceAtLeast(1))
        }
        val day = c.queryOne("SELECT count(*) FROM crash_reports WHERE received_at > now() - interval '1 day'") { it.getInt(1) }!!
        if (day >= PER_DAY) throw Errors.tooMany(3600)
        val r = Crashes.clean(report)
        c.update(
            """
            INSERT INTO crash_reports (fingerprint, platform, version, build, device, os, happened_at, error, stack, ip)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            r.fingerprint, r.platform, r.version, r.build, r.device, r.os, r.at, r.error, r.stack, ip,
        )
    }

    /** Сбои за 90 дней — по отпечатку, сначала самые свежие. */
    fun groups(c: Connection): List<CrashGroup> {
        class Seen(val platform: String, val version: String, val count: Int, val first: OffsetDateTime, val last: OffsetDateTime)
        val seen = c.query(
            """
            SELECT fingerprint, platform, version, count(*), min(received_at), max(received_at)
            FROM crash_reports GROUP BY fingerprint, platform, version
            """.trimIndent(),
        ) {
            it.getString(1) to Seen(
                it.getString(2), it.getString(3), it.getInt(4),
                it.getObject(5, OffsetDateTime::class.java), it.getObject(6, OffsetDateTime::class.java),
            )
        }.groupBy({ it.first }, { it.second })
        val latest = c.query(
            "SELECT DISTINCT ON (fingerprint) fingerprint, error, stack FROM crash_reports ORDER BY fingerprint, received_at DESC, id DESC",
        ) { it.getString(1) to (it.getString(2) to it.getString(3)) }.toMap()
        val devices = c.query(
            "SELECT fingerprint, device || ' · ' || os, count(*) FROM crash_reports GROUP BY 1, 2 ORDER BY 3 DESC, 2",
        ) { it.getString(1) to "${it.getString(2)} (${it.getInt(3)})" }.groupBy({ it.first }, { it.second })
        return seen.map { (fingerprint, list) ->
            val (error, stack) = latest.getValue(fingerprint)
            CrashGroup(
                fingerprint = fingerprint,
                error = error,
                count = list.sumOf { it.count },
                first = list.minOf { it.first }.toInstant().toString(),
                last = list.maxOf { it.last }.toInstant().toString(),
                seen = list.sortedByDescending { it.last }.map { CrashSeen(it.platform, it.version, it.count, it.last.toInstant().toString()) },
                devices = devices[fingerprint].orEmpty().take(10),
                stack = stack,
            )
        }.sortedByDescending { it.last }
    }

    /** Чистка: отчёты старше 90 дней, адреса — через сутки. */
    fun purge(c: Connection): Int {
        c.update("UPDATE crash_reports SET ip = NULL WHERE ip IS NOT NULL AND received_at < now() - interval '1 day'")
        return c.update("DELETE FROM crash_reports WHERE received_at < now() - interval '$KEEP_DAYS days'")
    }

    companion object {
        const val PER_IP_HOUR = 20
        const val PER_DAY = 500
        const val KEEP_DAYS = 90
        const val MAX_BYTES = 64L * 1024
    }
}

/** `POST /crash` — отчёт с телефона; `GET /admin/crashes` — сбои для архива (ключ — `Authorization: Bearer …`). */
fun Route.crashes(s: Services) {
    post("/crash") {
        // Версию приложения не проверяем: о сбое должна рассказать и старая.
        val report = call.receive<CrashReport>()
        s.db.io { s.crashes.add(it, report, call.ip(s)) }
        call.respond(Done())
    }

    get("/admin/crashes") {
        call.admin(s)
        call.respond(CrashGroups(s.db.io(readOnly = true) { s.crashes.groups(it) }))
    }
}

/**
 * Служебный ключ: в настройках сервера — только его SHA-256 (`PLANOVO_ADMIN_KEY_SHA256`), сам ключ — файлом в
 * закрытом архиве. Нет настройки — адреса нет (404), неверный ключ — 401.
 */
private fun ApplicationCall.admin(s: Services) {
    val expected = s.config.adminKeySha256 ?: throw ApiException(HttpStatusCode.NotFound, "not_found", "Нет такого адреса")
    val key = request.headers[HttpHeaders.Authorization]?.trim()?.split(' ', limit = 2)
        ?.takeIf { it.size == 2 && it[0].equals("Bearer", ignoreCase = true) }?.get(1)?.trim().orEmpty()
    val actual = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
    val wanted = expected.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    if (key.isEmpty() || !MessageDigest.isEqual(actual, wanted)) {
        throw ApiException(HttpStatusCode.Unauthorized, "unauthorized", "Неверный служебный ключ")
    }
}
