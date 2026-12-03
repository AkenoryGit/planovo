package com.akenory.planovo.server

import io.ktor.http.HttpStatusCode

// Что ходит между телефоном и сервером (JSON) — в ядре, `core/wire/Wire.kt`: одно описание для сервера и приложений.
// Здесь — ошибки ответа.

/** Ошибка для ответа: HTTP-код, код ошибки и текст; [retryAfter] — через сколько секунд можно снова (429). */
class ApiException(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
    val retryAfter: Int? = null,
) : RuntimeException(message)

object Errors {
    fun badRequest(message: String) = ApiException(HttpStatusCode.BadRequest, "bad_request", message)
    fun unauthorized() = ApiException(HttpStatusCode.Unauthorized, "unauthorized", "Вход устарел — войдите заново")
    fun noFamily() = ApiException(HttpStatusCode.Forbidden, "no_family", "Вы пока не в семье: создайте семью или войдите по приглашению")
    fun noClient() = ApiException(HttpStatusCode.BadRequest, "no_client", "В запросе нет версии приложения")
    fun updateRequired(min: AppVersion) =
        ApiException(HttpStatusCode.UpgradeRequired, "update_required", "Обновите Planovo до версии $min или новее")
    fun conflict(message: String) = ApiException(HttpStatusCode.Conflict, "conflict", message)

    fun invalidEmail() = ApiException(HttpStatusCode.BadRequest, "invalid_email", "Проверьте адрес почты")
    fun tooMany(seconds: Int) = ApiException(
        HttpStatusCode.TooManyRequests, "too_many", "Слишком часто — попробуйте через ${waitText(seconds)}", retryAfter = seconds,
    )
    fun mailDisabled() = ApiException(HttpStatusCode.ServiceUnavailable, "mail_disabled", "Вход по почте пока не настроен")
    fun mailFailed() = ApiException(HttpStatusCode.ServiceUnavailable, "mail_failed", "Не удалось отправить письмо — попробуйте позже")
    fun wrongCode(left: Int) = ApiException(HttpStatusCode.BadRequest, "wrong_code", "Неверный код. Осталось попыток: $left")
    fun codeExpired() = ApiException(HttpStatusCode.BadRequest, "code_expired", "Код устарел — запросите новый")
    fun appleDisabled() = ApiException(HttpStatusCode.ServiceUnavailable, "apple_disabled", "Вход через Apple пока не настроен")
    fun alreadyInFamily() = ApiException(HttpStatusCode.Conflict, "already_in_family", "Вы уже в семье — сначала выйдите из неё")
    fun familyNotFound() = ApiException(HttpStatusCode.NotFound, "family_not_found", "Нет такой семьи")
    fun memberNotFound() = ApiException(HttpStatusCode.NotFound, "member_not_found", "Нет такого участника")
    fun notOwner() = ApiException(HttpStatusCode.Forbidden, "not_owner", "Это может только создатель семьи")
    fun inviteNotFound() = ApiException(HttpStatusCode.NotFound, "invite_not_found", "Код не подошёл: проверьте цифры или попросите новый")
    fun tooManyInvites() = ApiException(HttpStatusCode.TooManyRequests, "too_many_invites", "Действующих приглашений уже пять — используйте их или подождите сутки")

    /** «40 секунд», «5 минут». */
    private fun waitText(seconds: Int): String = if (seconds < 90) "$seconds ${plural(seconds, "секунду", "секунды", "секунд")}" else {
        val m = (seconds + 59) / 60
        "$m ${plural(m, "минуту", "минуты", "минут")}"
    }

    private fun plural(n: Int, one: String, few: String, many: String): String = when {
        n % 100 in 11..14 -> many
        n % 10 == 1 -> one
        n % 10 in 2..4 -> few
        else -> many
    }
}
