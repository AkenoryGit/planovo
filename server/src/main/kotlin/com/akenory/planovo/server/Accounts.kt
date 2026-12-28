package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.util.Base64

/** Вошедший телефон: кто (человек), какой телефон, в какой семье (null — пока ни в какой). */
data class DeviceSession(
    val deviceId: Long,
    val userId: Long,
    val node: Long,
    val platform: Platform,
    val familyId: Long?,
)

/**
 * Токен входа телефона: 32 случайных байта. В базе — только SHA-256 токена: по копии базы не войти.
 * Телефон хранит токен в Android Keystore / iOS Keychain (этапы 11–12).
 */
object Tokens {
    private val random = SecureRandom()
    private const val PREFIX = "pv1_"

    fun new(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun hash(token: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))

    fun looksValid(token: String): Boolean = token.startsWith(PREFIX) && token.length in 40..60
}

/** Как человек входит: кодом на почту или через Apple. */
sealed interface Identity {
    data class Email(val email: String) : Identity

    data class Apple(val apple: AppleIdentity) : Identity
}

/**
 * Люди и их телефоны (шаг 10.2): вход, имя, выход, удаление аккаунта с отсрочкой 30 дней, чистка просроченного.
 */
class Accounts {
    fun createUser(c: Connection, email: String? = null, name: String = ""): Long =
        c.queryOne("INSERT INTO users (email, name) VALUES (?, ?) RETURNING id", email, name) { it.getLong(1) }!!

    /** Новая семья; создатель — её владелец и первый участник (для тестов; в приложении — [Families.create]). */
    fun createFamily(c: Connection, owner: Long): Long {
        val family = c.queryOne("INSERT INTO families (owner_id) VALUES (?) RETURNING id", owner) { it.getLong(1) }!!
        join(c, family, owner)
        return family
    }

    fun join(c: Connection, family: Long, user: Long) {
        c.update("INSERT INTO members (user_id, family_id) VALUES (?, ?)", user, family)
    }

    /** Телефон вошёл: новый токен (его видит только телефон). */
    fun addDevice(c: Connection, user: Long, node: Long, platform: Platform): String {
        val token = Tokens.new()
        c.update(
            "INSERT INTO devices (user_id, node, platform, token_hash) VALUES (?, ?, ?, ?)",
            user, node, platform.wire, Tokens.hash(token),
        )
        return token
    }

    /** Кто вошёл по этому токену. Время «последний раз на связи» — не чаще раза в час, чтобы не писать на каждый запрос. */
    fun session(c: Connection, token: String): DeviceSession? {
        if (!Tokens.looksValid(token)) return null
        val found = c.queryOne(
            """
            SELECT d.id, d.user_id, d.node, d.platform, m.family_id, d.last_seen_at < now() - interval '1 hour' AS stale
            FROM devices d LEFT JOIN members m ON m.user_id = d.user_id
            WHERE d.token_hash = ?
            """.trimIndent(),
            Tokens.hash(token),
        ) { rs ->
            DeviceSession(
                deviceId = rs.getLong("id"),
                userId = rs.getLong("user_id"),
                node = rs.getLong("node"),
                platform = Platform.of(rs.getString("platform")) ?: Platform.ANDROID,
                familyId = rs.longOrNull("family_id"),
            ) to rs.getBoolean("stale")
        } ?: return null
        if (found.second) c.update("UPDATE devices SET last_seen_at = now() WHERE id = ?", found.first.deviceId)
        return found.first
    }

    /**
     * Вход: найти человека (или создать), восстановить удалённый в последние 30 дней аккаунт,
     * выдать телефону токен. Через Apple с подтверждённой почтой, которая уже есть у человека, — это он же:
     * Apple привязывается к его аккаунту.
     */
    fun signIn(c: Connection, identity: Identity, node: Long, platform: Platform, name: String?): LoginResponse {
        val cleanName = name?.let(::cleanName)?.takeIf { it.isNotEmpty() }
        val existing: Long? = when (identity) {
            is Identity.Email -> c.queryOne("SELECT id FROM users WHERE email = ?", identity.email) { it.getLong(1) }
            is Identity.Apple -> {
                val a = identity.apple
                c.queryOne("SELECT id FROM users WHERE apple_sub = ?", a.sub) { it.getLong(1) }
                    ?: a.email.takeIf { a.emailVerified }?.let { email ->
                        c.queryOne("SELECT id FROM users WHERE email = ? AND apple_sub IS NULL", email) { it.getLong(1) }
                            ?.also { id -> c.update("UPDATE users SET apple_sub = ? WHERE id = ?", a.sub, id) }
                    }
            }
        }
        val user: Long
        var restored = false
        if (existing != null) {
            user = existing
            restored = restore(c, user)
            if (cleanName != null) c.update("UPDATE users SET name = ? WHERE id = ? AND name = ''", cleanName, user)
        } else {
            user = when (identity) {
                is Identity.Email -> createUser(c, identity.email, cleanName ?: "")
                is Identity.Apple -> {
                    val a = identity.apple
                    // Почту от Apple берём, только если она подтверждена и ещё ни у кого не записана.
                    val email = a.email.takeIf { a.emailVerified }?.takeIf { e ->
                        c.queryOne("SELECT 1 FROM users WHERE email = ?", e) { true } == null
                    }
                    c.queryOne(
                        "INSERT INTO users (email, apple_sub, name) VALUES (?, ?, ?) RETURNING id",
                        email, a.sub, cleanName ?: "",
                    ) { it.getLong(1) }!!
                }
            }
        }
        val token = addDevice(c, user, node, platform)
        return LoginResponse(token, account(c, user), restored)
    }

    /** Удалённый, но ещё не стёртый аккаунт снова в строю — и в своей семье, если она есть. */
    private fun restore(c: Connection, user: Long): Boolean {
        val (deleted, family) = c.queryOne(
            "SELECT deleted_at IS NOT NULL, family_before_delete FROM users WHERE id = ? FOR UPDATE",
            user,
        ) { it.getBoolean(1) to it.longOrNull("family_before_delete") }!!
        if (!deleted) return false
        c.update("UPDATE users SET deleted_at = NULL, family_before_delete = NULL WHERE id = ?", user)
        val inFamily = c.queryOne("SELECT 1 FROM members WHERE user_id = ?", user) { true } != null
        val exists = family != null && c.queryOne("SELECT 1 FROM families WHERE id = ? FOR UPDATE", family) { true } != null
        if (!inFamily && exists) {
            c.update("INSERT INTO members (user_id, family_id) VALUES (?, ?)", user, family)
            c.update("UPDATE families SET empty_since = NULL, owner_id = COALESCE(owner_id, ?) WHERE id = ?", user, family)
        }
        return true
    }

    fun account(c: Connection, user: Long): AccountInfo =
        c.queryOne(
            """
            SELECT u.id, u.email, u.name, u.apple_sub IS NOT NULL AS apple, m.family_id
            FROM users u LEFT JOIN members m ON m.user_id = u.id WHERE u.id = ?
            """.trimIndent(),
            user,
        ) { AccountInfo(it.getLong("id"), it.getString("email"), it.getString("name"), it.getBoolean("apple"), it.longOrNull("family_id")) }
            ?: throw Errors.unauthorized()

    fun rename(c: Connection, user: Long, name: String): AccountInfo {
        val clean = cleanName(name)
        if (clean.isEmpty()) throw Errors.badRequest("Имя не может быть пустым")
        c.update("UPDATE users SET name = ? WHERE id = ?", clean, user)
        return account(c, user)
    }

    /** Выйти на этом телефоне: его токен больше не действует. */
    fun logout(c: Connection, device: Long) {
        c.update("DELETE FROM devices WHERE id = ?", device)
    }

    fun setPushToken(c: Connection, device: Long, pushToken: String?) {
        val clean = pushToken?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null && clean.length > 4096) throw Errors.badRequest("Слишком длинный токен для пушей")
        c.update("UPDATE devices SET push_token = ? WHERE id = ?", clean, device)
    }

    /**
     * Удалить аккаунт (требование Apple): все телефоны выходят, человек уходит из семьи (данные семьи
     * остаются у остальных). Совсем стирается через 30 дней — до этого вход тем же способом его возвращает.
     */
    fun delete(c: Connection, user: Long, families: Families) {
        val family = families.familyOf(c, user)
        if (family != null) families.leave(c, family, user)
        c.update("UPDATE users SET deleted_at = now(), family_before_delete = ? WHERE id = ?", family, user)
        c.update("DELETE FROM devices WHERE user_id = ?", user)
        AssistantAuth.closeAll(c, user)
    }

    /**
     * Чистка (при запуске и раз в 6 часов): стереть аккаунты, удалённые больше 30 дней назад, и семьи без
     * участников дольше 30 дней (со всем журналом), старые коды, отметки отправок и приглашения.
     * Возвращает, сколько стёрто людей и семей.
     */
    fun purge(c: Connection): Pair<Int, Int> {
        val users = c.update("DELETE FROM users WHERE deleted_at < now() - interval '30 days'")
        val families = c.update(
            """
            DELETE FROM families f WHERE f.empty_since < now() - interval '30 days'
            AND NOT EXISTS (SELECT 1 FROM members m WHERE m.family_id = f.id)
            """.trimIndent(),
        )
        c.update("DELETE FROM login_codes WHERE expires_at < now() - interval '1 day'")
        c.update("DELETE FROM login_sends WHERE sent_at < now() - interval '1 day'")
        c.update("DELETE FROM invites WHERE expires_at < now() - interval '7 days'")
        c.update("DELETE FROM invite_failures WHERE failed_at < now() - interval '1 day'")
        return users to families
    }

    private fun cleanName(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(40)
}
