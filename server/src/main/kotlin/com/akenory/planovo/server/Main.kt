package com.akenory.planovo.server

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Запуск сервера: настройки из окружения, схема базы — до последней версии, чистка, потом приём запросов. */
fun main() {
    val log = LoggerFactory.getLogger("planovo")
    val config = Config.fromEnv()
    val db = Db(config.dbUrl, config.dbUser, config.dbPassword, config.dbPool)
    val applied = db.migrate()
    log.info("Planovo $SERVER_VERSION: схема базы ${Migrations.latest}" + if (applied.isEmpty()) "" else " (применены версии $applied)")
    val services = Services(config, db)
    if (!services.mailer.enabled) log.warn("Почта не настроена (нет PLANOVO_SMTP_HOST или ключа Postbox) — вход по почте отвечает «не настроено»")
    if (!services.apple.enabled) log.warn("PLANOVO_APPLE_AUDIENCE не задан — «Войти с Apple» отвечает «не настроено»")
    if (!services.pusher.enabled) log.warn("Ключ Firebase не задан — тихих пушей на Android нет, телефоны узнают о новом при открытии")
    if (!services.apns.enabled) log.warn("Ключ APNs не задан — тихих пушей на iPhone нет, iPhone узнаёт о новом при открытии")

    // Чистка: стереть аккаунты и пустые семьи старше 30 дней, старые коды, приглашения, отчёты о сбоях и записи
    // помощника — при запуске и раз в 6 часов.
    val cleaner = Executors.newSingleThreadScheduledExecutor { Thread(it, "planovo-purge").apply { isDaemon = true } }
    cleaner.scheduleWithFixedDelay({
        try {
            val (users, families) = db.tx { services.accounts.purge(it) }
            if (users + families > 0) log.info("Чистка: стёрто людей $users, семей $families")
            val crashes = db.tx { services.crashes.purge(it) }
            if (crashes > 0) log.info("Чистка: стёрто отчётов о сбоях старше ${CrashStore.KEEP_DAYS} дней: $crashes")
            db.tx { services.assistant.purge(it) }
        } catch (e: Exception) {
            log.error("Чистка не удалась", e)
        }
    }, 0, 6, TimeUnit.HOURS)

    Runtime.getRuntime().addShutdownHook(Thread { cleaner.shutdownNow(); services.close(); db.close() })
    embeddedServer(Netty, port = config.port, host = config.host) { planovo(services) }.start(wait = true)
}
