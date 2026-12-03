package com.akenory.planovo.data.backup

import com.akenory.planovo.core.io.CopyReason
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Копия во внутренней памяти приложения; зачем сделана — [CopyReason] (в ядре: её показывают общие экраны). */
data class SafetyCopy(val file: File, val createdAt: LocalDateTime, val reason: CopyReason?)

/**
 * Копии текущих данных перед их заменой (ТЗ 9: «текущие данные перед этим сохраняются в отдельную копию»).
 * Лежат во внутренней памяти приложения; хранятся последние [keep], старые удаляются.
 */
class SafetyCopies(private val dir: File, private val keep: Int = 10) {

    fun write(text: String, reason: CopyReason, at: LocalDateTime = LocalDateTime.now()): File {
        dir.mkdirs()
        val stamp = at.format(STAMP)
        var file = File(dir, "$stamp-${reason.code}$EXT")
        var n = 2
        while (file.exists()) file = File(dir, "$stamp-${reason.code}-${n++}$EXT")
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(text)
        check(tmp.renameTo(file)) { "Не удалось сохранить копию ${file.name}" }
        prune()
        return file
    }

    /** Копии, новые сверху. */
    fun list(): List<SafetyCopy> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(EXT) } ?: emptyArray())
            .sortedByDescending { it.name }
            .mapNotNull(::parse)

    private fun prune() {
        list().drop(keep).forEach { it.file.delete() }
    }

    private fun parse(file: File): SafetyCopy? {
        val m = NAME.matchEntire(file.name) ?: return null
        val at = runCatching { LocalDateTime.parse(m.groupValues[1], STAMP) }.getOrNull() ?: return null
        return SafetyCopy(file, at, CopyReason.of(m.groupValues[2]))
    }

    companion object {
        const val EXT = ".planovo.json"
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
        private val NAME = Regex("""(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2})-([a-z]+)(?:-\d+)?\.planovo\.json""")
    }
}
