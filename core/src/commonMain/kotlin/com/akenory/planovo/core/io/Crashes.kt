package com.akenory.planovo.core.io

import com.akenory.planovo.core.wire.CrashReport
import kotlinx.datetime.Instant

/**
 * Отчёты о сбоях (этап 14.5, `docs/plan.md`; решение Дмитрия 03.12): что уходит на сервер — без сумм, названий
 * статей и заметок. Стек вызовов — как есть (это места в коде), а в сообщениях ошибок числа заменены на «#», текст
 * в кавычках и адреса почты убраны, незакрытая кавычка — строка дальше не берётся. Отпечаток — класс ошибки и
 * верхние строки стека своего кода без номеров строк: одинаковые сбои разных версий складываются в один.
 *
 * Одни и те же правила у приложений (собирают отчёт) и у сервера (чистит ещё раз — на случай старого приложения).
 */
object Crashes {
    /** Строк стека в отчёте — не больше (Compose даёт сотни; суть — в верхних). */
    const val MAX_LINES = 150

    /** Длина строки отчёта — не больше. */
    const val MAX_LINE = 300

    /** Строк своего кода в отпечатке. */
    const val FINGERPRINT_FRAMES = 5

    private const val OWN_CODE = "com.akenory.planovo"
    private const val HIDDEN = '\u0001'
    private val QUOTED = listOf(
        Regex("\"[^\"\\n]*\""),
        Regex("«[^»\\n]*»"),
        Regex("“[^”\\n]*”"),
        Regex("„[^“”\\n]*[“”]"),
        Regex("'[^'\\n]*'"),
    )
    private val QUOTES = charArrayOf('"', '«', '»', '“', '”', '„', '\'')
    private val EMAIL = Regex("""[^\s@()<>]+@[^\s@()<>]+""")
    private val DIGITS = Regex("""\d+""")
    private val PATH = Regex("""\((?:[^()]*/)([^/()]+)\)""")
    private val NATIVE = Regex("""kfun:([^\s(]+)""")
    private val LAMBDA_NUMBER = Regex("""\$\d+""")
    private val MORE = Regex("""… ещё строк: (\d+)""")

    /**
     * Сообщение ошибки без данных: «Нет статьи «Еда» на 1200 ₽» → «Нет статьи «…» на # ₽». Незакрытая кавычка
     * (обрезанный текст) — дальше не берём: за ней могут быть данные.
     */
    fun cleanMessage(text: String): String {
        var s = EMAIL.replace(text, "…@…")
        for (quoted in QUOTED) s = quoted.replace(s, HIDDEN.toString())
        val open = s.indexOfAny(QUOTES)
        if (open >= 0) s = s.substring(0, open) + "…"
        s = DIGITS.replace(s, "#")
        return s.replace(HIDDEN.toString(), "«…»")
    }

    /** Строка стека — место в коде (`at …` у Android и у Kotlin на iPhone). */
    fun isFrame(line: String): Boolean = line.trimStart().startsWith("at ")

    /**
     * Текст `Throwable.stackTraceToString()` для отчёта: места в коде — как есть (без папок в путях к файлам),
     * остальные строки (ошибка, «Caused by: …») — через [cleanMessage]; не больше [MAX_LINES] строк по [MAX_LINE].
     */
    fun cleanStack(stack: String): String {
        val lines = stack.lineSequence().filter { it.isNotBlank() }.toMutableList()
        // Уже обрезанный стек (сервер чистит отчёт ещё раз) — помним, сколько строк убрали раньше.
        val before = MORE.matchEntire(lines.lastOrNull()?.trim().orEmpty())?.let {
            lines.removeAt(lines.lastIndex)
            it.groupValues[1].toIntOrNull()
        } ?: 0
        val kept = lines.take(MAX_LINES).map { line ->
            val clean = if (isFrame(line)) PATH.replace(line.trimEnd()) { "(${it.groupValues[1]})" } else cleanMessage(line.trimEnd())
            if (clean.length > MAX_LINE) clean.take(MAX_LINE - 1) + "…" else clean
        }
        val more = lines.size - kept.size + before
        return (if (more > 0) kept + "\t… ещё строк: $more" else kept).joinToString("\n")
    }

    /** Класс ошибки — из первой строки стека: «java.lang.IllegalStateException: …» → «java.lang.IllegalStateException». */
    fun errorClass(stack: String): String {
        val first = stack.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val name = first.substringBefore(": ").substringBefore(':').trim()
        return name.take(200).ifEmpty { "Ошибка" }
    }

    /**
     * Место в коде без номера строки, адреса и номеров лямбд: «at a.B.c(B.kt:12)» → «a.B.c»; на iPhone —
     * «at 3 iosApp 0x… kfun:a.B#c(kotlin.Int){} + 52» → «a.B#c».
     */
    fun frameKey(line: String): String {
        val text = line.trim().removePrefix("at ").trim()
        val native = NATIVE.find(text)?.groupValues?.get(1)
        val key = native ?: text.substringBefore('(').substringAfterLast("//").trim()
        return LAMBDA_NUMBER.replace(key) { "$" }
    }

    /**
     * Отпечаток сбоя (16 знаков): класс ошибки и первые [FINGERPRINT_FRAMES] места своего кода в стеке (нет своих —
     * первые места вообще). Номера строк в него не входят — после правки рядом сбой остаётся тем же.
     */
    fun fingerprint(stack: String): String {
        val frames = stack.lineSequence().filter(::isFrame).map(::frameKey).filter { it.isNotEmpty() }.toList()
        val own = frames.filter { OWN_CODE in it }
        val key = (listOf(errorClass(stack)) + (own.ifEmpty { frames }).take(FINGERPRINT_FRAMES)).joinToString("\n")
        return fnv64(key)
    }

    /** Отчёт о сбое [error] на этом телефоне. */
    fun report(
        error: Throwable,
        platform: String,
        version: String,
        build: Int,
        device: String,
        os: String,
        at: Instant,
    ): CrashReport {
        val stack = cleanStack(error.stackTraceToString())
        return CrashReport(
            platform = platform,
            version = version,
            build = build,
            device = cleanDevice(device),
            os = cleanDevice(os),
            at = at.toString(),
            error = errorClass(stack),
            stack = stack,
            fingerprint = fingerprint(stack),
        )
    }

    /**
     * Отчёт ещё раз через те же правила (сервер — на случай старого или чужого приложения): стек, класс и отпечаток
     * считаются заново, платформа — `android`, `ios` или `other`, версия — «X.Y.Z» или «?».
     */
    fun clean(report: CrashReport): CrashReport {
        val stack = cleanStack(report.stack)
        return CrashReport(
            platform = report.platform.takeIf { it == "android" || it == "ios" } ?: "other",
            version = report.version.trim().takeIf { Updates.versionCode(it) != null } ?: "?",
            build = report.build.coerceIn(0, 99_999_999),
            device = cleanDevice(report.device),
            os = cleanDevice(report.os),
            at = report.at.take(40),
            error = errorClass(stack),
            stack = stack,
            fingerprint = fingerprint(stack),
        )
    }

    /** Модель телефона и система: без кавычек и переводов строки, коротко. */
    private fun cleanDevice(text: String): String =
        text.filter { it >= ' ' && it !in QUOTES }.trim().take(80).ifEmpty { "?" }

    /** FNV-1a, 64 бита — короткий и одинаковый на всех платформах (в общем коде нет SHA). */
    private fun fnv64(text: String): String {
        var hash = 0xcbf29ce484222325UL
        for (b in text.encodeToByteArray()) {
            hash = hash xor (b.toUByte().toULong())
            hash *= 0x100000001b3UL
        }
        return hash.toString(16).padStart(16, '0')
    }
}
