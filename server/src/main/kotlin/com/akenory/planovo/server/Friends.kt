package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import java.security.SecureRandom
import java.sql.Connection
import java.time.OffsetDateTime

/** Итог «принять приглашение в друзья». */
sealed interface FriendAcceptResult {
    data class Done(val info: FriendsInfo) : FriendAcceptResult

    data object NotFound : FriendAcceptResult

    data object TooMany : FriendAcceptResult

    data object Self : FriendAcceptResult
}

/**
 * Друзья (этап 21): дружат семьи. Друзья видят только карточку (ранг и шаги) и вызовы — «держится» или «сорвался».
 * Карточку присылает приложение; нет карточки — семья друзьям не видна (выключено в настройках), но друзья остаются.
 */
class Friends(private val families: Families, private val random: SecureRandom = SecureRandom()) {
    private fun familyOf(c: Connection, user: Long): Long = families.familyOf(c, user) ?: throw Errors.noFamily()

    /** Обновить свою карточку. */
    fun putCard(c: Connection, user: Long, card: FriendCardRequest) {
        val family = familyOf(c, user)
        val name = card.name.trim().take(MAX_NAME)
        if (name.isEmpty()) throw Errors.badRequest("Как вас назвать друзьям?")
        if (card.rank !in 0..10 || card.stepsDone < 0 || card.stepsTotal < 0 || card.monthSteps < 0 || !MONTH.matches(card.month)) {
            throw Errors.badRequest("Неверная карточка")
        }
        c.update(
            """
            INSERT INTO friend_cards (family_id, name, rank, steps_done, steps_total, month, month_steps)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (family_id) DO UPDATE SET name = excluded.name, rank = excluded.rank, steps_done = excluded.steps_done,
                steps_total = excluded.steps_total, month = excluded.month, month_steps = excluded.month_steps, updated_at = now()
            """.trimIndent(),
            family, name, card.rank, card.stepsDone, card.stepsTotal, card.month, card.monthSteps,
        )
    }

    /** Перестать показываться друзьям: карточка убирается, дружба остаётся. */
    fun hide(c: Connection, user: Long) {
        c.update("DELETE FROM friend_cards WHERE family_id = ?", familyOf(c, user))
    }

    private fun friendIds(c: Connection, family: Long): List<Long> = c.query(
        "SELECT b FROM friendships WHERE a = ? UNION SELECT a FROM friendships WHERE b = ?",
        family, family,
    ) { it.getLong(1) }

    /** Свои карточка, друзья (только с карточкой) и вызовы текущего месяца — свои и друзей. */
    fun info(c: Connection, user: Long, month: String? = null): FriendsInfo {
        val family = familyOf(c, user)
        val friends = friendIds(c, family)
        val ids = (friends + family).toLongArray()
        val cards = c.query(
            "SELECT family_id, name, rank, steps_done, steps_total, month, month_steps FROM friend_cards WHERE family_id = ANY(?)",
            c.createArrayOf("bigint", ids.toTypedArray()),
        ) {
            FriendCard(
                family = it.getLong(1), name = it.getString(2), rank = it.getInt(3), stepsDone = it.getInt(4),
                stepsTotal = it.getInt(5), month = it.getString(6), monthSteps = it.getInt(7), me = it.getLong(1) == family,
            )
        }
        val sharing = cards.any { it.me }
        val names = cards.associate { it.family to it.name }
        val challenges = c.query(
            """
            SELECT id, family_id, title, month FROM challenges
            WHERE family_id = ANY(?) AND (CAST(? AS text) IS NULL OR month = CAST(? AS text)) ORDER BY created_at DESC LIMIT 20
            """.trimIndent(),
            c.createArrayOf("bigint", ids.toTypedArray()), month, month,
        ) { Triple(it.getLong(1), it.getLong(2), it.getString(3) to it.getString(4)) }.map { (id, owner, tm) ->
            val members = c.query(
                "SELECT family_id, failed FROM challenge_members WHERE challenge_id = ? ORDER BY updated_at",
                id,
            ) { it.getLong(1) to it.getBoolean(2) }
                .filter { (f, _) -> f == family || f in friends } // чужие друзьям друзей не видны
                .map { (f, failed) -> ChallengeMember(f, names[f] ?: "Друзья", failed) }
            ChallengeInfo(id, tm.first, tm.second, members, mine = owner == family)
        }
        return FriendsInfo(sharing, cards.sortedWith(compareByDescending<FriendCard> { it.rank }.thenByDescending { it.stepsDone }), challenges)
    }

    /** Приглашение в друзья: 6 цифр, 7 дней. Действующих — не больше [Families.MAX_ACTIVE_INVITES] на семью. */
    fun invite(c: Connection, user: Long, publicUrl: String): InviteInfo {
        val family = familyOf(c, user)
        c.queryOne("SELECT 1 FROM families WHERE id = ? FOR UPDATE", family) { }
        val active = c.queryOne(
            "SELECT count(*) FROM friend_invites WHERE family_id = ? AND used_at IS NULL AND expires_at > now()",
            family,
        ) { it.getInt(1) }!!
        if (active >= Families.MAX_ACTIVE_INVITES) throw Errors.tooManyInvites()
        repeat(20) {
            val code = random.nextInt(1_000_000).toString().padStart(6, '0')
            c.update("DELETE FROM friend_invites WHERE code = ? AND (used_at IS NOT NULL OR expires_at <= now())", code)
            val expires = c.queryOne(
                """
                INSERT INTO friend_invites (code, family_id, created_by, expires_at) VALUES (?, ?, ?, now() + interval '7 days')
                ON CONFLICT (code) DO NOTHING RETURNING expires_at
                """.trimIndent(),
                code, family, user,
            ) { it.getObject(1, OffsetDateTime::class.java) }
            if (expires != null) return InviteInfo(code, "$publicUrl/friend/$code", expires.toInstant().toString())
        }
        error("Не удалось подобрать свободный код приглашения")
    }

    /** Принять приглашение [code]: семьи становятся друзьями. Перебор кодов — общий предел с семьями. */
    fun accept(c: Connection, code: String, user: Long): FriendAcceptResult {
        val family = familyOf(c, user)
        val failures = c.queryOne(
            "SELECT count(*) FILTER (WHERE user_id = ?), count(*) FROM invite_failures WHERE failed_at > now() - interval '1 hour'",
            user,
        ) { it.getInt(1) to it.getInt(2) }!!
        if (failures.first >= Families.MAX_FAILURES_USER || failures.second >= Families.MAX_FAILURES_ALL) return FriendAcceptResult.TooMany
        val clean = code.trim()
        val other = if (clean.length == 6 && clean.all { it.isDigit() }) {
            c.queryOne(
                "SELECT family_id FROM friend_invites WHERE code = ? AND used_at IS NULL AND expires_at > now() FOR UPDATE",
                clean,
            ) { it.getLong(1) }
        } else {
            null
        }
        if (other == null) {
            c.update("INSERT INTO invite_failures (user_id) VALUES (?)", user)
            return FriendAcceptResult.NotFound
        }
        if (other == family) return FriendAcceptResult.Self
        c.update(
            "INSERT INTO friendships (a, b) VALUES (?, ?) ON CONFLICT DO NOTHING",
            minOf(family, other), maxOf(family, other),
        )
        c.update("UPDATE friend_invites SET used_at = now() WHERE code = ?", clean)
        return FriendAcceptResult.Done(info(c, user))
    }

    /** Убрать из друзей семью [other]. */
    fun remove(c: Connection, user: Long, other: Long) {
        val family = familyOf(c, user)
        c.update("DELETE FROM friendships WHERE a = ? AND b = ?", minOf(family, other), maxOf(family, other))
    }

    /** Новый вызов на месяц: создатель сразу участвует. */
    fun challenge(c: Connection, user: Long, request: ChallengeRequest): ChallengeInfo {
        val family = familyOf(c, user)
        val title = request.title.trim().take(MAX_TITLE)
        if (title.isEmpty()) throw Errors.badRequest("Как назвать вызов?")
        if (!MONTH.matches(request.month)) throw Errors.badRequest("Неверный месяц")
        val count = c.queryOne("SELECT count(*) FROM challenges WHERE family_id = ? AND month = ?", family, request.month) { it.getInt(1) }!!
        if (count >= MAX_CHALLENGES) throw Errors.badRequest("Вызовов на месяц — не больше $MAX_CHALLENGES")
        val id = c.queryOne(
            "INSERT INTO challenges (family_id, title, month) VALUES (?, ?, ?) RETURNING id",
            family, title, request.month,
        ) { it.getLong(1) }!!
        c.update("INSERT INTO challenge_members (challenge_id, family_id) VALUES (?, ?)", id, family)
        return info(c, user, request.month).challenges.first { it.id == id }
    }

    /** Вызов [id], если его видит семья [family] (свой или друга); иначе — «нет такого». */
    private fun visible(c: Connection, family: Long, id: Long): Long {
        val owner = c.queryOne("SELECT family_id FROM challenges WHERE id = ?", id) { it.getLong(1) } ?: throw challengeNotFound()
        if (owner != family && owner !in friendIds(c, family)) throw challengeNotFound()
        return owner
    }

    /** Принять вызов. */
    fun join(c: Connection, user: Long, id: Long) {
        val family = familyOf(c, user)
        visible(c, family, id)
        c.update("INSERT INTO challenge_members (challenge_id, family_id) VALUES (?, ?) ON CONFLICT DO NOTHING", id, family)
    }

    /** «Держится» или «сорвался» в вызове. */
    fun state(c: Connection, user: Long, id: Long, failed: Boolean) {
        val family = familyOf(c, user)
        visible(c, family, id)
        val n = c.update("UPDATE challenge_members SET failed = ?, updated_at = now() WHERE challenge_id = ? AND family_id = ?", failed, id, family)
        if (n == 0) throw challengeNotFound()
    }

    private fun challengeNotFound() = ApiException(io.ktor.http.HttpStatusCode.NotFound, "challenge_not_found", "Нет такого вызова")

    companion object {
        const val MAX_NAME = 40
        const val MAX_TITLE = 60
        const val MAX_CHALLENGES = 5
        private val MONTH = Regex("\\d{4}-\\d{2}")
    }
}
