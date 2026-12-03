package com.akenory.planovo.core.io

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Последний релиз на GitHub: версия «0.13.0», её [code] (как versionCode), ссылка на APK и «что нового». */
data class Release(val version: String, val code: Int, val apkUrl: String?, val notes: String)

/** Итог проверки обновления (этап 14.3). */
sealed interface UpdateCheck {
    /** Стоит последняя версия (или новее — сборка из ветки). */
    data object Fresh : UpdateCheck

    /** Есть версия новее. */
    data class Available(val release: Release) : UpdateCheck

    /** Не удалось узнать: нет связи или ответ без версии. */
    data object Failed : UpdateCheck
}

/**
 * Обновление Android без магазина и без нашего сервера (этап 14.3, `docs/plan.md`; решение 03.12): репозиторий
 * открытый, приложение спрашивает GitHub о последнем релизе — `vX.Y.Z` с файлом `Planovo-X.Y.Z.apk` (его создаёт
 * workflow «Сборка», когда в `main` новая версия) — и сравнивает его номер со своим versionCode. APK скачивается
 * в браузере и ставится поверх, данные сохраняются. В запросе — только адрес, никаких данных бюджета.
 */
object Updates {
    /** Последний релиз (не черновик и не предварительный) — JSON GitHub API, без входа. */
    const val LATEST_URL = "https://api.github.com/repos/AkenoryGit/planovo/releases/latest"

    /** Страница последнего релиза — если в ответе нет ссылки на APK. */
    const val RELEASE_PAGE = "https://github.com/AkenoryGit/planovo/releases/latest"

    /** Сами проверяем не чаще раза в сутки (у GitHub без входа — 60 запросов в час с адреса). */
    const val DAY_MILLIS = 24L * 60 * 60 * 1000

    private val json = Json { ignoreUnknownKeys = true }
    private val VERSION = Regex("""^v?(\d+)\.(\d+)\.(\d+)$""")

    /**
     * versionCode из версии «0.13.0» или тега «v0.13.0» — как в `app/build.gradle.kts`: major·10000 + minor·100 + patch.
     * Не версия — null.
     */
    fun versionCode(name: String): Int? {
        val (major, minor, patch) = VERSION.matchEntire(name.trim())?.destructured ?: return null
        val parts = listOf(major, minor, patch).map { it.toIntOrNull() ?: return null }
        if (parts[1] > 99 || parts[2] > 99) return null
        return parts[0] * 10000 + parts[1] * 100 + parts[2]
    }

    /** Релиз из ответа GitHub; нет тега-версии — null. */
    fun parse(response: String?): Release? {
        if (response.isNullOrBlank()) return null
        val root = runCatching { json.parseToJsonElement(response) }.getOrNull() as? JsonObject ?: return null
        val tag = (root["tag_name"] as? JsonPrimitive)?.contentOrNull ?: return null
        val code = versionCode(tag) ?: return null
        val version = tag.trim().removePrefix("v")
        val apk = (root["assets"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { (it["name"] as? JsonPrimitive)?.contentOrNull?.endsWith(".apk") == true }
            ?.let { (it["browser_download_url"] as? JsonPrimitive)?.contentOrNull }
        val notes = (root["body"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        return Release(version, code, apk, notes)
    }

    /** Сравнение своего versionCode [current] с ответом GitHub [response] (null — ответа нет). */
    fun check(current: Int, response: String?): UpdateCheck {
        val release = parse(response) ?: return UpdateCheck.Failed
        return if (release.code > current) UpdateCheck.Available(release) else UpdateCheck.Fresh
    }

    /** Пора ли проверить самим: с прошлой проверки [lastMillis] прошли сутки (или часы телефона перевели назад). */
    fun due(lastMillis: Long, nowMillis: Long): Boolean = nowMillis - lastMillis >= DAY_MILLIS || nowMillis < lastMillis

    /** Что нового — коротко для карточки: без заголовков Markdown, первые [lines] непустых строк. */
    fun shortNotes(notes: String, lines: Int = 4): String =
        notes.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.removePrefix("- ").removePrefix("* ").replace("**", "").replace("`", "") }
            .take(lines)
            .joinToString("\n")
}
