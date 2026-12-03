package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import java.security.SecureRandom
import java.sql.Connection
import java.time.OffsetDateTime

/** Итог «принять приглашение»: неудачную попытку надо зафиксировать — не бросать ошибку внутри транзакции. */
sealed interface AcceptResult {
    data class Joined(val family: FamilyInfo) : AcceptResult

    data object NotFound : AcceptResult

    data object TooMany : AcceptResult

    data object AlreadyInFamily : AcceptResult
}

/**
 * Семьи (шаг 10.2): создать, состав, приглашения (6 цифр, 24 часа, один раз), принять, убрать
 * участника или выйти, удалить семью. Создатель — владелец: убирает участников и удаляет семью;
 * в остальном права у всех одинаковые. Владелец ушёл — владельцем становится тот, кто в семье дольше.
 */
class Families(private val random: SecureRandom = SecureRandom()) {
    /** Новая семья — из данных создателя (их телефон отправит на этапе 11). */
    fun create(c: Connection, user: Long): FamilyInfo {
        if (familyOf(c, user) != null) throw Errors.alreadyInFamily()
        val family = c.queryOne("INSERT INTO families (owner_id) VALUES (?) RETURNING id", user) { it.getLong(1) }!!
        c.update("INSERT INTO members (user_id, family_id) VALUES (?, ?)", user, family)
        return info(c, family)
    }

    fun familyOf(c: Connection, user: Long): Long? =
        c.queryOne("SELECT family_id FROM members WHERE user_id = ?", user) { it.getLong(1) }

    /** Состав семьи: участники по порядку вступления, владелец отмечен. */
    fun info(c: Connection, family: Long): FamilyInfo {
        val (owner, head) = c.queryOne("SELECT owner_id, head FROM families WHERE id = ?", family) {
            it.longOrNull("owner_id") to it.getLong("head")
        } ?: throw Errors.familyNotFound()
        val members = c.query(
            """
            SELECT u.id, u.name FROM members m JOIN users u ON u.id = m.user_id
            WHERE m.family_id = ? ORDER BY m.joined_at, u.id
            """.trimIndent(),
            family,
        ) { Member(it.getLong(1), it.getString(2), owner = it.getLong(1) == owner) }
        return FamilyInfo(family, head, members)
    }

    /** Семья [family], если [user] в ней; иначе — «нет такой семьи» (чужие семьи не показываем). */
    fun requireMember(c: Connection, family: Long, user: Long) {
        if (familyOf(c, user) != family) throw Errors.familyNotFound()
    }

    /** Новое приглашение: код из 6 цифр, действует 24 часа. Действующих — не больше [MAX_ACTIVE_INVITES] на семью. */
    fun invite(c: Connection, family: Long, user: Long, publicUrl: String): InviteInfo {
        requireMember(c, family, user)
        c.queryOne("SELECT 1 FROM families WHERE id = ? FOR UPDATE", family) { }
        val active = c.queryOne(
            "SELECT count(*) FROM invites WHERE family_id = ? AND used_at IS NULL AND expires_at > now()",
            family,
        ) { it.getInt(1) }!!
        if (active >= MAX_ACTIVE_INVITES) throw Errors.tooManyInvites()
        repeat(20) {
            val code = random.nextInt(1_000_000).toString().padStart(6, '0')
            // Код занят только действующим приглашением; старые с тем же кодом — убираем.
            c.update("DELETE FROM invites WHERE code = ? AND (used_at IS NOT NULL OR expires_at <= now())", code)
            val expires = c.queryOne(
                """
                INSERT INTO invites (code, family_id, created_by, expires_at) VALUES (?, ?, ?, now() + interval '24 hours')
                ON CONFLICT (code) DO NOTHING RETURNING expires_at
                """.trimIndent(),
                code, family, user,
            ) { it.getObject(1, OffsetDateTime::class.java) }
            if (expires != null) return InviteInfo(code, "$publicUrl/join/$code", expires.toInstant().toString())
        }
        error("Не удалось подобрать свободный код приглашения")
    }

    /** Принять приглашение [code]: [user] входит в семью. Перебор кодов ограничен: 10 ошибок в час на человека, 300 — всего. */
    fun accept(c: Connection, code: String, user: Long): AcceptResult {
        val failures = c.queryOne(
            "SELECT count(*) FILTER (WHERE user_id = ?), count(*) FROM invite_failures WHERE failed_at > now() - interval '1 hour'",
            user,
        ) { it.getInt(1) to it.getInt(2) }!!
        if (failures.first >= MAX_FAILURES_USER || failures.second >= MAX_FAILURES_ALL) return AcceptResult.TooMany
        val clean = code.trim()
        val family = if (clean.length == 6 && clean.all { it.isDigit() }) {
            c.queryOne(
                "SELECT family_id FROM invites WHERE code = ? AND used_at IS NULL AND expires_at > now() FOR UPDATE",
                clean,
            ) { it.getLong(1) }
        } else {
            null
        }
        if (family == null) {
            c.update("INSERT INTO invite_failures (user_id) VALUES (?)", user)
            return AcceptResult.NotFound
        }
        when (familyOf(c, user)) {
            family -> return AcceptResult.Joined(info(c, family)) // уже здесь — приглашение остаётся для другого
            null -> {}
            else -> return AcceptResult.AlreadyInFamily
        }
        c.update("INSERT INTO members (user_id, family_id) VALUES (?, ?)", user, family)
        c.update("UPDATE invites SET used_by = ?, used_at = now() WHERE code = ?", user, clean)
        c.update("UPDATE families SET empty_since = NULL WHERE id = ?", family)
        return AcceptResult.Joined(info(c, family))
    }

    /** Убрать участника [target]: владелец — любого, остальные — только себя (выйти из семьи). */
    fun remove(c: Connection, family: Long, actor: Long, target: Long) {
        requireMember(c, family, actor)
        if (actor != target) {
            if (ownerOf(c, family) != actor) throw Errors.notOwner()
            if (familyOf(c, target) != family) throw Errors.memberNotFound()
        }
        leave(c, family, target)
    }

    /** Выйти из семьи. Ушёл владелец — владелец тот, кто в семье дольше; ушёл последний — семья удалится через 30 дней. */
    fun leave(c: Connection, family: Long, user: Long) {
        c.queryOne("SELECT 1 FROM families WHERE id = ? FOR UPDATE", family) { }
        c.update("DELETE FROM members WHERE user_id = ? AND family_id = ?", user, family)
        val next = c.queryOne(
            "SELECT user_id FROM members WHERE family_id = ? ORDER BY joined_at, user_id LIMIT 1",
            family,
        ) { it.getLong(1) }
        if (next == null) {
            c.update("UPDATE families SET empty_since = now() WHERE id = ?", family)
        } else {
            c.update("UPDATE families SET owner_id = ? WHERE id = ? AND (owner_id = ? OR owner_id IS NULL)", next, family, user)
        }
    }

    /** Удалить семью со всем журналом (только владелец). Копии данных остаются в телефонах. */
    fun delete(c: Connection, family: Long, actor: Long) {
        requireMember(c, family, actor)
        if (ownerOf(c, family) != actor) throw Errors.notOwner()
        c.update("DELETE FROM families WHERE id = ?", family)
    }

    private fun ownerOf(c: Connection, family: Long): Long? =
        c.queryOne("SELECT owner_id FROM families WHERE id = ?", family) { it.longOrNull("owner_id") }

    companion object {
        const val MAX_ACTIVE_INVITES = 5
        const val MAX_FAILURES_USER = 10
        const val MAX_FAILURES_ALL = 300
    }
}
