package com.akenory.planovo.core.statement

// Маленький чтец xlsx (этап 16): zip → общий словарь строк и первый лист → строки ячеек текстом.
// Без формул: выписки банков — готовые значения. Даты Excel (числа со стилем даты) переводим в ДД.ММ.ГГГГ.

/** Файлы zip-архива по именам (только сжатые Deflate или без сжатия). */
object Zip {
    fun read(data: ByteArray): Map<String, ByteArray> {
        val eocd = (data.size - 22 downTo maxOf(0, data.size - 22 - 65_535)).firstOrNull { i ->
            i >= 0 && u32(data, i) == 0x06054b50L
        } ?: throw StatementFormatException("Не zip-архив")
        val count = u16(data, eocd + 10)
        var p = u32(data, eocd + 16).toInt()
        val out = LinkedHashMap<String, ByteArray>()
        repeat(count) {
            if (u32(data, p) != 0x02014b50L) throw StatementFormatException("Повреждённый zip-архив")
            val method = u16(data, p + 10)
            val compressed = u32(data, p + 20).toInt()
            val nameLen = u16(data, p + 28)
            val extraLen = u16(data, p + 30)
            val commentLen = u16(data, p + 32)
            val local = u32(data, p + 42).toInt()
            val name = data.copyOfRange(p + 46, p + 46 + nameLen).decodeToString()
            p += 46 + nameLen + extraLen + commentLen
            val start = local + 30 + u16(data, local + 26) + u16(data, local + 28)
            val raw = data.copyOfRange(start, minOf(data.size, start + compressed))
            out[name] = when (method) {
                0 -> raw
                8 -> Inflate.raw(raw)
                else -> return@repeat
            }
        }
        return out
    }

    private fun u16(d: ByteArray, i: Int): Int = (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8)
    private fun u32(d: ByteArray, i: Int): Long = (u16(d, i).toLong()) or (u16(d, i + 2).toLong() shl 16)
}

object Xlsx {
    /** Строки первого листа: ячейки текстом по колонкам (пустые — ""). */
    fun rows(data: ByteArray): List<List<String>> {
        val files = Zip.read(data)
        val shared = files["xl/sharedStrings.xml"]?.decodeToString()?.let(::sharedStrings).orEmpty()
        val sheetName = "xl/worksheets/sheet1.xml".takeIf { it in files }
            ?: files.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.sorted().firstOrNull()
            ?: throw StatementFormatException("В файле нет листа")
        val sheet = files.getValue(sheetName).decodeToString()
        val dateStyles = files["xl/styles.xml"]?.decodeToString()?.let(::dateStyles).orEmpty()
        val rows = ArrayList<List<String>>()
        ROW.findAll(sheet).forEach { row ->
            val cells = ArrayList<String>()
            CELL.findAll(row.groupValues[2]).forEach { c ->
                val attrs = c.groupValues[1]
                val body = c.groupValues[3]
                val col = REF.find(attrs)?.groupValues?.get(1)?.let(::columnIndex) ?: cells.size
                val type = TYPE.find(attrs)?.groupValues?.get(1)
                val v = VALUE.find(body)?.groupValues?.get(1)?.let(::unescape)
                val text = when (type) {
                    "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                    "inlineStr" -> TEXT.findAll(body).joinToString("") { unescape(it.groupValues[1]) }
                    else -> {
                        val style = STYLE.find(attrs)?.groupValues?.get(1)?.toIntOrNull()
                        val serial = v?.toDoubleOrNull()
                        if (style != null && style in dateStyles && serial != null) excelDate(serial) else v.orEmpty()
                    }
                }
                while (cells.size < col) cells += ""
                if (cells.size == col) cells += text else cells[col] = text
            }
            rows += cells
        }
        return rows
    }

    /** Номера стилей ячеек с форматом даты: встроенные 14–22, 45–47 и свои с «d», «m», «y». */
    private fun dateStyles(xml: String): Set<Int> {
        val custom = NUMFMT.findAll(xml).associate { it.groupValues[1].toInt() to unescape(it.groupValues[2]) }
        val xfs = CELLXFS.find(xml)?.groupValues?.get(1) ?: return emptySet()
        val out = HashSet<Int>()
        XF.findAll(xfs).forEachIndexed { i, m ->
            val id = NUMFMTID.find(m.value)?.groupValues?.get(1)?.toInt() ?: return@forEachIndexed
            val code = custom[id]?.lowercase()?.replace(Regex("\\[[^\\]]*\\]|\"[^\"]*\""), "")
            if (id in 14..22 || id in 45..47 || (code != null && 'd' in code && 'y' in code)) out += i
        }
        return out
    }

    /** Число Excel (дни с 30.12.1899) → «ДД.ММ.ГГГГ». */
    internal fun excelDate(serial: Double): String {
        val date = kotlinx.datetime.LocalDate(1899, 12, 30).let { kotlinx.datetime.LocalDate.fromEpochDays(it.toEpochDays() + serial.toInt()) }
        return "${date.dayOfMonth.toString().padStart(2, '0')}.${date.monthNumber.toString().padStart(2, '0')}.${date.year}"
    }

    private fun sharedStrings(xml: String): List<String> =
        SI.findAll(xml).map { si -> TEXT.findAll(si.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) } }.toList()

    /** «AB12» → 27 (с нуля). */
    private fun columnIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch !in 'A'..'Z') break
            n = n * 26 + (ch - 'A' + 1)
        }
        return n - 1
    }

    internal fun unescape(s: String): String {
        if ('&' !in s) return s
        return ENTITY.replace(s) { m ->
            when (val e = m.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
                else -> when {
                    e.startsWith("#x") -> e.drop(2).toIntOrNull(16)?.let { codePoint(it) } ?: m.value
                    e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { codePoint(it) } ?: m.value
                    else -> m.value
                }
            }
        }
    }

    private fun codePoint(cp: Int): String = if (cp < 0x10000) cp.toChar().toString() else {
        val v = cp - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }

    private val ROW = Regex("<row\\b([^>]*)>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
    private val CELL = Regex("<c\\b([^>]*?)(/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL)
    private val REF = Regex("\\br=\"([A-Z]+)\\d+\"")
    private val TYPE = Regex("\\bt=\"([^\"]+)\"")
    private val VALUE = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
    private val TEXT = Regex("<t(?:\\s[^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
    private val SI = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL)
    private val STYLE = Regex("\\bs=\"(\\d+)\"")
    private val NUMFMT = Regex("<numFmt\\b[^>]*numFmtId=\"(\\d+)\"[^>]*formatCode=\"([^\"]*)\"")
    private val CELLXFS = Regex("<cellXfs\\b[^>]*>(.*?)</cellXfs>", RegexOption.DOT_MATCHES_ALL)
    private val XF = Regex("<xf\\b[^>]*")
    private val NUMFMTID = Regex("numFmtId=\"(\\d+)\"")
    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-z]+);")
}
