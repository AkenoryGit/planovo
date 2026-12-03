package com.akenory.planovo.server

import com.akenory.planovo.core.wire.*
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post

/**
 * Вход и семья (шаг 10.2; адреса — в server/README.md):
 * `/auth/code`, `/auth/verify`, `/auth/apple`, `/auth/logout`; `/account`; `/devices`;
 * `/families`, `/families/{id}`, `/families/{id}/invites`, `/families/{id}/members/{user}`, `/invites/{code}/accept`.
 */
fun Route.accounts(s: Services) {
    post("/auth/code") {
        call.client(s)
        if (!s.mailer.enabled) throw Errors.mailDisabled()
        val email = Emails.normalize(call.receive<CodeRequest>().email) ?: throw Errors.invalidEmail()
        val ip = call.ip(s)
        val code = s.db.io { s.logins.prepare(it, email, ip) }
        val (subject, text) = loginMail(code)
        try {
            s.mailer.send(email, subject, text)
        } catch (e: MailException) {
            call.application.environment.log.warn("Письмо с кодом не ушло: ${e.message}")
            s.db.io { s.logins.cancel(it, email) }
            throw Errors.mailFailed()
        }
        call.respond(CodeSent(Logins.RESEND_SECONDS))
    }

    post("/auth/verify") {
        val client = call.client(s)
        val request = call.receive<VerifyRequest>()
        val email = Emails.normalize(request.email) ?: throw Errors.invalidEmail()
        if (request.node <= 0) throw Errors.badRequest("Неверный номер телефона")
        // Неверную попытку надо записать, поэтому ошибку бросаем уже после транзакции.
        val result = s.db.io { c ->
            when (val check = s.logins.check(c, email, request.code)) {
                CodeCheck.Ok -> s.accounts.signIn(c, Identity.Email(email), request.node, client.platform, request.name)
                else -> check
            }
        }
        when (result) {
            is LoginResponse -> call.respond(result)
            is CodeCheck.Wrong -> throw Errors.wrongCode(result.attemptsLeft)
            else -> throw Errors.codeExpired()
        }
    }

    post("/auth/apple") {
        val client = call.client(s)
        if (!s.apple.enabled) throw Errors.appleDisabled()
        val request = call.receive<AppleRequest>()
        if (request.node <= 0) throw Errors.badRequest("Неверный номер телефона")
        val identity = s.apple.verify(request.identityToken)
        call.respond(s.db.io { s.accounts.signIn(it, Identity.Apple(identity), request.node, client.platform, request.name) })
    }

    post("/auth/logout") {
        val device = call.device(s)
        s.db.io { s.accounts.logout(it, device.deviceId) }
        call.respond(Done())
    }

    get("/account") {
        val device = call.device(s)
        call.respond(s.db.io { s.accounts.account(it, device.userId) })
    }

    patch("/account") {
        val device = call.device(s)
        val name = call.receive<RenameRequest>().name
        call.respond(s.db.io { s.accounts.rename(it, device.userId, name) })
    }

    delete("/account") {
        val device = call.device(s)
        s.db.io { s.accounts.delete(it, device.userId, s.families) }
        call.respond(Done())
    }

    post("/devices") {
        val device = call.device(s)
        val token = call.receive<PushTokenRequest>().pushToken
        s.db.io { s.accounts.setPushToken(it, device.deviceId, token) }
        call.respond(Done())
    }

    post("/families") {
        val device = call.device(s)
        call.respond(s.db.io { s.families.create(it, device.userId) })
    }

    get("/families/{id}") {
        val device = call.device(s)
        val family = call.familyParam()
        call.respond(s.db.io { s.families.requireMember(it, family, device.userId); s.families.info(it, family) })
    }

    delete("/families/{id}") {
        val device = call.device(s)
        val family = call.familyParam()
        s.db.io { s.families.delete(it, family, device.userId) }
        call.respond(Done())
    }

    post("/families/{id}/invites") {
        val device = call.device(s)
        val family = call.familyParam()
        call.respond(s.db.io { s.families.invite(it, family, device.userId, s.config.publicUrl) })
    }

    delete("/families/{id}/members/{user}") {
        val device = call.device(s)
        val family = call.familyParam()
        val target = call.parameters["user"]?.toLongOrNull() ?: throw Errors.memberNotFound()
        s.db.io { s.families.remove(it, family, device.userId, target) }
        call.respond(Done())
    }

    post("/invites/{code}/accept") {
        val device = call.device(s)
        val code = call.parameters["code"].orEmpty()
        when (val result = s.db.io { s.families.accept(it, code, device.userId) }) {
            is AcceptResult.Joined -> call.respond(result.family)
            AcceptResult.NotFound -> throw Errors.inviteNotFound()
            AcceptResult.AlreadyInFamily -> throw Errors.alreadyInFamily()
            AcceptResult.TooMany -> throw Errors.tooMany(3600)
        }
    }
}

private fun ApplicationCall.familyParam(): Long = parameters["id"]?.toLongOrNull() ?: throw Errors.familyNotFound()

/** Адрес телефона — для предела писем с одного IP. За HTTPS-прокси — из `X-Real-IP`, который ставит прокси. */
/** Адрес телефона: за HTTPS-прокси — из `X-Real-IP`. */
fun ApplicationCall.ip(s: Services): String? =
    if (s.config.trustProxy) request.headers["X-Real-IP"]?.trim()?.takeIf { it.isNotEmpty() } else request.local.remoteAddress
