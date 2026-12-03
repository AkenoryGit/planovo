package com.akenory.planovo.server

/** Платформа телефона — из заголовка [CLIENT_HEADER]. */
enum class Platform(val wire: String) {
    ANDROID("android"),
    IOS("ios"),
    ;

    companion object {
        fun of(text: String): Platform? = entries.firstOrNull { it.wire == text }
    }
}

/** Версия приложения «0.10.0». */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })

    override fun toString() = "$major.$minor.$patch"

    companion object {
        val ZERO = AppVersion(0, 0, 0)
        private val PATTERN = Regex("""^(\d{1,4})\.(\d{1,4})\.(\d{1,4})(?:[-+].*)?$""")

        /** «0.10.0», «0.10.0-debug» → версия; другое — null. */
        fun parse(text: String): AppVersion? = PATTERN.matchEntire(text.trim())?.destructured?.let { (a, b, c) ->
            AppVersion(a.toInt(), b.toInt(), c.toInt())
        }
    }
}

/** Кто спрашивает: «android/0.10.0» из заголовка [CLIENT_HEADER]. */
data class ClientInfo(val platform: Platform, val version: AppVersion) {
    companion object {
        fun parse(header: String?): ClientInfo? {
            val parts = header?.trim()?.split('/') ?: return null
            if (parts.size != 2) return null
            val platform = Platform.of(parts[0].lowercase()) ?: return null
            val version = AppVersion.parse(parts[1]) ?: return null
            return ClientInfo(platform, version)
        }
    }
}

/** Заголовок с платформой и версией приложения: «X-Planovo-Client: android/0.10.0». */
const val CLIENT_HEADER = "X-Planovo-Client"
