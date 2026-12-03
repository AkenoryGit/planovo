package com.akenory.planovo.server

/**
 * Настройки сервера — из переменных окружения (на сервере их задаёт systemd, шаг 10.3).
 *
 * - `PLANOVO_HOST`, `PLANOVO_PORT` — где слушать (по умолчанию 127.0.0.1:8080: снаружи — только через HTTPS-прокси);
 * - `PLANOVO_DB_URL`, `PLANOVO_DB_USER`, `PLANOVO_DB_PASSWORD` — база PostgreSQL;
 * - `PLANOVO_DB_POOL` — сколько соединений с базой держать;
 * - `PLANOVO_MIN_ANDROID`, `PLANOVO_MIN_IOS` — минимальная версия приложения: старее — «Обновите Planovo»;
 * - `PLANOVO_PUBLIC_URL` — адрес сайта для ссылок-приглашений (https://planovo-app.ru);
 * - `PLANOVO_TRUST_PROXY` — `true`, если перед сервером HTTPS-прокси: адрес телефона — из `X-Real-IP`;
 * - `PLANOVO_SMTP_HOST`, `PLANOVO_SMTP_PORT` (465), `PLANOVO_SMTP_TLS` (`ssl`, `starttls`, `none`; по умолчанию — по порту),
 *   `PLANOVO_SMTP_USER`, `PLANOVO_SMTP_PASSWORD` — ящик, с которого уходят письма с кодами (Mail.ru);
 * - `PLANOVO_POSTBOX_KEY_ID`, `PLANOVO_POSTBOX_SECRET` — вместо ящика: Yandex Cloud Postbox;
 *   нет ни того, ни другого — письма не отправляются, вход по почте отвечает «не настроено»;
 * - `PLANOVO_MAIL_FROM` — отправитель; по умолчанию «Planovo <адрес ящика>»;
 * - `PLANOVO_APPLE_AUDIENCE` — идентификаторы приложения iPhone через запятую (для «Войти с Apple»);
 * - `PLANOVO_FCM_CREDENTIALS` — файл JSON-ключа сервисного аккаунта Firebase (тихие пуши на Android, шаг 11.2);
 *   без него пушей нет, телефоны узнают о новом при открытии и по WebSocket;
 * - `PLANOVO_APNS_KEY` (файл .p8), `PLANOVO_APNS_KEY_ID`, `PLANOVO_APNS_TEAM_ID` — ключ APNs из Apple Developer
 *   (тихие пуши на iPhone, шаг 12.4), `PLANOVO_APNS_TOPIC` — идентификатор приложения (com.akenory.planovo);
 * - `PLANOVO_ADMIN_KEY_SHA256` — SHA-256 служебного ключа (64 знака hex) для `GET /admin/crashes` (отчёты о сбоях,
 *   этап 14.5); сам ключ — файлом в закрытом архиве. Нет — адреса нет.
 */
data class Config(
    val host: String = "127.0.0.1",
    val port: Int = 8080,
    val dbUrl: String,
    val dbUser: String,
    val dbPassword: String,
    val dbPool: Int = 8,
    val minAndroid: AppVersion = AppVersion.ZERO,
    val minIos: AppVersion = AppVersion.ZERO,
    val publicUrl: String = "https://planovo-app.ru",
    val trustProxy: Boolean = false,
    val mailFrom: String = "Planovo <no-reply@planovo-app.ru>",
    val smtpHost: String? = null,
    val smtpPort: Int = 465,
    val smtpSecurity: SmtpSecurity = SmtpSecurity.SSL,
    val smtpUser: String = "",
    val smtpPassword: String = "",
    val postboxKeyId: String? = null,
    val postboxSecret: String? = null,
    val appleAudiences: Set<String> = emptySet(),
    val fcmCredentials: String? = null,
    val apnsKey: String? = null,
    val apnsKeyId: String? = null,
    val apnsTeamId: String? = null,
    val apnsTopic: String = "com.akenory.planovo",
    val adminKeySha256: String? = null,
) {
    fun minVersion(platform: Platform): AppVersion = when (platform) {
        Platform.ANDROID -> minAndroid
        Platform.IOS -> minIos
    }

    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Config {
            fun get(name: String) = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            fun need(name: String) = get(name) ?: error("Не задана переменная окружения $name")
            fun version(name: String) = get(name)?.let { AppVersion.parse(it) ?: error("$name: неверная версия «$it»") } ?: AppVersion.ZERO
            val smtpPort = get("PLANOVO_SMTP_PORT")?.let { it.toIntOrNull() ?: error("PLANOVO_SMTP_PORT: неверный порт «$it»") } ?: 465
            val smtpUser = get("PLANOVO_SMTP_USER") ?: ""
            return Config(
                host = get("PLANOVO_HOST") ?: "127.0.0.1",
                port = get("PLANOVO_PORT")?.toIntOrNull() ?: 8080,
                dbUrl = need("PLANOVO_DB_URL"),
                dbUser = need("PLANOVO_DB_USER"),
                dbPassword = get("PLANOVO_DB_PASSWORD") ?: "",
                dbPool = get("PLANOVO_DB_POOL")?.toIntOrNull() ?: 8,
                minAndroid = version("PLANOVO_MIN_ANDROID"),
                minIos = version("PLANOVO_MIN_IOS"),
                publicUrl = (get("PLANOVO_PUBLIC_URL") ?: "https://planovo-app.ru").trimEnd('/'),
                trustProxy = get("PLANOVO_TRUST_PROXY") == "true",
                mailFrom = get("PLANOVO_MAIL_FROM") ?: if (smtpUser.contains('@')) "Planovo <$smtpUser>" else "Planovo <no-reply@planovo-app.ru>",
                smtpHost = get("PLANOVO_SMTP_HOST"),
                smtpPort = smtpPort,
                smtpSecurity = SmtpSecurity.parse(get("PLANOVO_SMTP_TLS"), smtpPort),
                smtpUser = smtpUser,
                smtpPassword = get("PLANOVO_SMTP_PASSWORD") ?: "",
                postboxKeyId = get("PLANOVO_POSTBOX_KEY_ID"),
                postboxSecret = get("PLANOVO_POSTBOX_SECRET"),
                appleAudiences = get("PLANOVO_APPLE_AUDIENCE")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
                fcmCredentials = get("PLANOVO_FCM_CREDENTIALS"),
                apnsKey = get("PLANOVO_APNS_KEY"),
                apnsKeyId = get("PLANOVO_APNS_KEY_ID"),
                apnsTeamId = get("PLANOVO_APNS_TEAM_ID"),
                apnsTopic = get("PLANOVO_APNS_TOPIC") ?: "com.akenory.planovo",
                adminKeySha256 = get("PLANOVO_ADMIN_KEY_SHA256")?.lowercase()?.also {
                    require(SHA256_HEX.matches(it)) { "PLANOVO_ADMIN_KEY_SHA256: нужен SHA-256 — 64 знака hex" }
                },
            )
        }
    }
}

private val SHA256_HEX = Regex("^[0-9a-f]{64}$")

/** Версия сервера — в ответе /health. */
const val SERVER_VERSION = "0.6.0"
