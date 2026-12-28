package com.akenory.planovo.server

import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection

/** Адрес почты: без пробелов по краям, маленькими буквами; неверный — null. */
object Emails {
    private val PATTERN = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")

    fun normalize(text: String): String? = text.trim().lowercase().takeIf { it.length <= 254 && PATTERN.matches(it) }
}

/** Итог проверки кода входа. */
sealed interface CodeCheck {
    data object Ok : CodeCheck

    data class Wrong(val attemptsLeft: Int) : CodeCheck

    data object Expired : CodeCheck
}

/**
 * Коды входа на почту (шаг 10.2): 6 цифр, действуют 10 минут, 5 попыток; в базе — только SHA-256.
 * Пределы отправки берегут почту (Postbox — 2 000 бесплатных писем в месяц) и защищают от перебора:
 * на адрес — не чаще раза в минуту и не больше 5 в час, с одного IP — 20 в час, всего — 200 в сутки.
 */
class Logins(private val random: SecureRandom = SecureRandom()) {
    /**
     * Проверить пределы и сохранить новый код для [email]. Возвращает код для письма.
     * Превышен предел — [ApiException] 429 с «через сколько секунд можно».
     */
    fun prepare(c: Connection, email: String, ip: String?): String {
        // Одновременные запросы на один адрес — по очереди, иначе оба пройдут проверку «раз в минуту».
        c.queryOne("SELECT pg_advisory_xact_lock(hashtext(?))", "login:$email") { }
        val (count, since, freeIn) = c.queryOne(
            """
            SELECT count(*), COALESCE(EXTRACT(EPOCH FROM now() - max(sent_at))::int, 1000000),
                   COALESCE(EXTRACT(EPOCH FROM min(sent_at) + interval '1 hour' - now())::int, 0)
            FROM login_sends WHERE email = ? AND sent_at > now() - interval '1 hour'
            """.trimIndent(),
            email,
        ) { Triple(it.getInt(1), it.getInt(2), it.getInt(3)) }!!
        if (since < RESEND_SECONDS) throw Errors.tooMany(RESEND_SECONDS - since)
        if (count >= PER_EMAIL_HOUR) throw Errors.tooMany(freeIn.coerceAtLeast(1))
        if (ip != null) {
            val (ipCount, ipFreeIn) = c.queryOne(
                "SELECT count(*), COALESCE(EXTRACT(EPOCH FROM min(sent_at) + interval '1 hour' - now())::int, 0) FROM login_sends WHERE ip = ? AND sent_at > now() - interval '1 hour'",
                ip,
            ) { it.getInt(1) to it.getInt(2) }!!
            if (ipCount >= PER_IP_HOUR) throw Errors.tooMany(ipFreeIn.coerceAtLeast(1))
        }
        val day = c.queryOne("SELECT count(*) FROM login_sends WHERE sent_at > now() - interval '1 day'") { it.getInt(1) }!!
        if (day >= PER_DAY) throw Errors.tooMany(3600)
        val code = random.nextInt(1_000_000).toString().padStart(6, '0')
        c.update(
            """
            INSERT INTO login_codes (email, code_hash, expires_at) VALUES (?, ?, now() + interval '10 minutes')
            ON CONFLICT (email) DO UPDATE SET code_hash = EXCLUDED.code_hash, expires_at = EXCLUDED.expires_at, attempts = 0, sent_at = now()
            """.trimIndent(),
            email, hash(email, code),
        )
        c.update("INSERT INTO login_sends (email, ip) VALUES (?, ?)", email, ip)
        return code
    }

    /** Письмо не ушло — код и отметка об отправке не нужны (иначе человек упрётся в «раз в минуту»). */
    fun cancel(c: Connection, email: String) {
        c.update("DELETE FROM login_codes WHERE email = ?", email)
        c.update(
            "DELETE FROM login_sends WHERE ctid = (SELECT ctid FROM login_sends WHERE email = ? ORDER BY sent_at DESC LIMIT 1)",
            email,
        )
    }

    /** Есть ли у [email] отправленный код, который ещё подойдёт. */
    fun isWaiting(c: Connection, email: String): Boolean =
        c.queryOne("SELECT 1 FROM login_codes WHERE email = ? AND expires_at > now() AND attempts < $MAX_ATTEMPTS", email) { true } == true

    /** Проверить код. Неверный — попытка засчитана (её надо зафиксировать — не бросать ошибку внутри транзакции). */
    fun check(c: Connection, email: String, code: String): CodeCheck {
        val row = c.queryOne(
            "SELECT code_hash, expires_at > now(), attempts FROM login_codes WHERE email = ? FOR UPDATE",
            email,
        ) { Triple(it.getBytes(1), it.getBoolean(2), it.getInt(3)) } ?: return CodeCheck.Expired
        val (stored, alive, attempts) = row
        if (!alive || attempts >= MAX_ATTEMPTS) {
            c.update("DELETE FROM login_codes WHERE email = ?", email)
            return CodeCheck.Expired
        }
        val clean = code.trim()
        if (clean.length != 6 || !MessageDigest.isEqual(stored, hash(email, clean))) {
            val used = attempts + 1
            if (used >= MAX_ATTEMPTS) {
                c.update("DELETE FROM login_codes WHERE email = ?", email)
                return CodeCheck.Expired
            }
            c.update("UPDATE login_codes SET attempts = ? WHERE email = ?", used, email)
            return CodeCheck.Wrong(MAX_ATTEMPTS - used)
        }
        c.update("DELETE FROM login_codes WHERE email = ?", email)
        return CodeCheck.Ok
    }

    private fun hash(email: String, code: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("$email:$code".toByteArray(Charsets.UTF_8))

    companion object {
        const val MAX_ATTEMPTS = 5
        const val RESEND_SECONDS = 60
        const val PER_EMAIL_HOUR = 5
        const val PER_IP_HOUR = 20
        const val PER_DAY = 200
    }
}
