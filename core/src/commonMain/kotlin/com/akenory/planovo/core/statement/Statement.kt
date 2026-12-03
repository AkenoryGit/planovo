package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import kotlinx.datetime.LocalDate

// Общий разборщик выписок (этап 16, решение Дмитрия: без шаблонов под банки). Порт прототипа
// tools/statements/prototype.py: запись — строка с датой ДД.ММ.ГГГГ и суммой, строки без даты — продолжение
// описания; колонка суммы операции — та, при которой поступления и расходы сходятся с итогами самой выписки.

/** Строка выписки: [amount] со знаком (минус — расход), [text] — описание без дат, времени и сумм. */
data class StatementLine(
    val date: LocalDate,
    val amount: Money,
    val text: String,
) {
    val isExpense: Boolean get() = amount < Money.ZERO
}

/**
 * Разобранная выписка: [lines] — операции; [income] и [expense] — их суммы (расходы — без знака);
 * [checked] — итоги в самой выписке есть и сошлись (иначе — «итогов нет, проверьте глазами»).
 */
data class Statement(
    val name: String,
    val lines: List<StatementLine>,
    val income: Money,
    val expense: Money,
    val checked: Boolean,
)

/** Выписку не поняли: [reason] — по-русски, для человека. */
class StatementNotUnderstood(val reason: String) : Exception(reason)

object StatementParser {
    /** Разобрать файл: PDF, xlsx или CSV (UTF-8 или Windows-1251). */
    fun parse(name: String, bytes: ByteArray): Statement {
        val kind = when {
            bytes.startsWith("%PDF") -> "pdf"
            bytes.startsWith("PK") -> "xlsx"
            else -> "csv"
        }
        return try {
            when (kind) {
                "pdf" -> fromLines(name, PdfText.lines(bytes))
                "xlsx" -> fromRows(name, Xlsx.rows(bytes))
                else -> fromRows(name, Csv.rows(Csv.text(bytes)))
            }
        } catch (e: StatementFormatException) {
            throw StatementNotUnderstood(e.message ?: "Файл повреждён")
        }
    }

    private fun ByteArray.startsWith(prefix: String): Boolean {
        // У PDF перед «%PDF» бывает мусор — ищем в первом килобайте.
        if (prefix == "%PDF") {
            val head = copyOfRange(0, minOf(size, 1024)).decodeToString()
            return head.contains("%PDF")
        }
        return size >= prefix.length && prefix.indices.all { this[it] == prefix[it].code.toByte() }
    }

    // ——— Суммы и даты ———

    private const val DATE = "\\d\\d\\.\\d\\d\\.\\d{4}"
    private val DATE_RE = Regex(DATE)
    private val DATE_START = Regex("^\\s*($DATE)")
    private val TIME = Regex("\\b\\d\\d:\\d\\d(:\\d\\d)?\\b")
    private val DASH_DATE = Regex("\\d\\d-\\d\\d-\\d{4}")
    private val ISO_DATE = Regex("^(\\d{4})-(\\d\\d)-(\\d\\d)")
    private val MONEY = Regex(
        "(?<![\\d.,])([+\\-−]?)\\s?(\\d{1,3}(?:[ \u00a0\u202f]\\d{3})+|\\d+)([.,]\\d{1,2})(?:\\s?(₽|RUB|RUR|руб\\.?))?(?![\\d.,])",
    )
    private val INCOME_WORDS = Regex("^\\s*(Пополнени[ея]|Поступлени[ея]|Зачислени[ея])\\s*:?\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val EXPENSE_WORDS = Regex("^\\s*(Расходы|Списани[ея]|Расходные операции)\\s*:?\\s*(.*)$", RegexOption.IGNORE_CASE)

    /** Сумма-кусочек: копейки без знака и знак («+», «-» или пусто). */
    private class Token(val kopecks: Long, val sign: String)

    private fun clean(s: String): String = s.replace(DATE_RE, " ").replace(TIME, " ").replace(DASH_DATE, " ")

    private fun tokens(s: String): List<Token> = MONEY.findAll(clean(s)).map { m ->
        val whole = m.groupValues[2].filter { it.isDigit() }
        val frac = m.groupValues[3].drop(1).padEnd(2, '0')
        Token(whole.toLong() * 100 + frac.toLong(), m.groupValues[1])
    }.toList()

    private fun date(s: String): LocalDate? {
        DATE_START.find(s)?.let { m ->
            val (d, mo, y) = m.groupValues[1].split('.').map { it.toInt() }
            return runCatching { LocalDate(y, mo, d) }.getOrNull()
        }
        ISO_DATE.find(s.trim())?.let { m ->
            return runCatching { LocalDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        return null
    }

    /** Описание без дат, времени и сумм. */
    internal fun describe(s: String): String = MONEY.replace(clean(s), " ").replace(Regex("\\s+"), " ").trim()

    /** Итоги выписки: поступления и расходы (первые суммы после слов). */
    private fun totals(lines: List<String>): Pair<Long?, Long?> {
        var income: Long? = null
        var expense: Long? = null
        for (line in lines) {
            if (income == null) INCOME_WORDS.find(line)?.let { m -> tokens(m.groupValues[2]).firstOrNull()?.let { income = it.kopecks } }
            if (expense == null) EXPENSE_WORDS.find(line)?.let { m -> tokens(m.groupValues[2]).firstOrNull()?.let { expense = it.kopecks } }
        }
        return income to expense
    }

    private class Record(val date: LocalDate, val tokens: List<Token>, val text: String)

    /** Знак суммы: «−» — расход; если в документе есть «+», сумма без знака — тоже расход. */
    private fun signed(t: Token, plusUsed: Boolean): Long =
        if (t.sign == "-" || t.sign == "−" || (t.sign.isEmpty() && plusUsed)) -t.kopecks else t.kopecks

    /** Выбрать колонку суммы по итогам и собрать выписку. */
    private fun choose(name: String, records: List<Record>, plusUsed: Boolean, totals: Pair<Long?, Long?>): Statement {
        if (records.isEmpty()) throw StatementNotUnderstood("В файле не нашлось строк с датой и суммой")
        val (inc, exp) = totals
        val hasTotals = inc != null || exp != null
        for (k in 0 until 3) {
            if (records.any { it.tokens.size <= k }) break
            val values = records.map { signed(it.tokens[k], plusUsed) }
            val i = values.filter { it > 0 }.sum()
            val e = -values.filter { it < 0 }.sum()
            if ((inc == null || i == inc) && (exp == null || e == exp)) {
                return Statement(
                    name,
                    records.mapIndexed { idx, r -> StatementLine(r.date, Money(values[idx]), describe(r.text)) },
                    Money(i),
                    Money(e),
                    checked = hasTotals,
                )
            }
        }
        throw StatementNotUnderstood("Итоги выписки не сошлись с её строками — такую выписку не поняли, ничего не вносим")
    }

    // ——— Текст (PDF) ———

    fun fromLines(name: String, lines: List<String>): Statement {
        val records = ArrayList<MutableList<String>>()
        for (line in lines) {
            if (DATE_START.containsMatchIn(line) && tokens(line).isNotEmpty()) {
                records += mutableListOf(line)
            } else if (records.isNotEmpty() && !Regex("^\\s*$DATE\\s*$").matches(line)) {
                // Продолжение описания; итоги и шапки страниц описание не продолжают.
                if (INCOME_WORDS.containsMatchIn(line) || EXPENSE_WORDS.containsMatchIn(line)) continue
                records.last() += line
            }
        }
        val parsed = records.mapNotNull { r ->
            val d = date(r[0]) ?: return@mapNotNull null
            Record(d, tokens(r[0]), r.joinToString(" "))
        }
        val plusUsed = parsed.any { r -> r.tokens.any { it.sign == "+" } }
        return choose(name, parsed, plusUsed, totals(lines))
    }

    // ——— Таблица (xlsx, CSV) ———

    private val NUMBER_CELL = Regex("^[+\\-−]?[\\d \u00a0\u202f]+([.,]\\d+)?$")

    private fun cellMoney(s: String): Token? {
        val t = s.trim().removeSuffix("₽").removeSuffix("RUB").trim()
        if (t.isEmpty() || !NUMBER_CELL.matches(t)) return null
        val sign = if (t[0] == '-' || t[0] == '−') "-" else "+"
        val digits = t.trimStart('+', '-', '−').filter { it.isDigit() || it == '.' || it == ',' }.replace(',', '.')
        val parts = digits.split('.')
        val whole = parts[0].ifEmpty { "0" }.toLongOrNull() ?: return null
        val frac = parts.getOrNull(1)?.take(2)?.padEnd(2, '0')?.toLongOrNull() ?: 0L
        return Token(whole * 100 + frac, sign)
    }

    fun fromRows(name: String, rows: List<List<String>>): Statement {
        val nonEmpty = rows.filter { r -> r.any { it.isNotBlank() } }
        val lines = nonEmpty.map { r -> r.filter { it.isNotBlank() }.joinToString(" ") }
        val totals = totals(lines)
        val ncol = nonEmpty.maxOfOrNull { it.size } ?: 0
        val dateCol = (0 until ncol).maxByOrNull { c -> nonEmpty.count { r -> r.getOrNull(c)?.let(::date) != null } }
            ?.takeIf { c -> nonEmpty.count { r -> r.getOrNull(c)?.let(::date) != null } > 0 }
            ?: throw StatementNotUnderstood("В таблице нет колонки с датами")
        val data = nonEmpty.filter { r -> r.getOrNull(dateCol)?.let(::date) != null }
        fun cell(r: List<String>, c: Int) = r.getOrNull(c).orEmpty()
        val numCols = (0 until ncol).filter { c ->
            c != dateCol && data.count { cellMoney(cell(it, c)) != null } > data.size * 0.8
        }
        val desc = (0 until ncol).filter { it != dateCol && it !in numCols }
            .maxByOrNull { c -> data.sumOf { cell(it, c).length } } ?: dateCol
        val records = data.map { r ->
            Record(date(cell(r, dateCol))!!, numCols.mapNotNull { cellMoney(cell(r, it)) }, cell(r, desc))
        }
        val single = runCatching { choose(name, records, plusUsed = false, totals) }
        if (single.isSuccess) return single.getOrThrow()
        // Приход и расход — двумя колонками (в строке заполнена одна): пробуем пары.
        val partial = (0 until ncol).filter { c ->
            c != dateCol && data.all { cell(it, c).isBlank() || cellMoney(cell(it, c)) != null } && data.any { cellMoney(cell(it, c)) != null }
        }
        for (inCol in partial) for (outCol in partial) {
            if (inCol == outCol) continue
            val paired = data.map { r ->
                val i = cellMoney(cell(r, inCol))?.kopecks ?: 0L
                val o = cellMoney(cell(r, outCol))?.kopecks ?: 0L
                val v = i - o
                Record(date(cell(r, dateCol))!!, listOf(Token(kotlin.math.abs(v), if (v < 0) "-" else "+")), cell(r, desc))
            }
            val tried = runCatching { choose(name, paired, plusUsed = false, totals) }
            if (tried.isSuccess && (totals.first != null || totals.second != null)) return tried.getOrThrow()
        }
        return single.getOrThrow()
    }
}

/** CSV: «;», «,» или табуляция, кавычки; кодировка — UTF-8, иначе Windows-1251. */
object Csv {
    fun text(bytes: ByteArray): String {
        val b = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) bytes.copyOfRange(3, bytes.size) else bytes
        val utf = b.decodeToString()
        if ('\uFFFD' !in utf) return utf
        return CharArray(b.size) { i ->
            val c = b[i].toInt() and 0xFF
            if (c < 0x80) c.toChar() else CP1251[c - 0x80]
        }.concatToString()
    }

    fun rows(text: String): List<List<String>> {
        val lines = text.split("\r\n", "\n", "\r")
        val sep = listOf(';', '\t', ',').maxByOrNull { s -> lines.take(20).sumOf { l -> l.count { it == s } } } ?: ';'
        val out = ArrayList<List<String>>()
        var i = 0
        val all = text
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        while (i < all.length) {
            val c = all[i]
            when {
                quoted && c == '"' && all.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == sep -> { row += cell.toString(); cell.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && all.getOrNull(i + 1) == '\n') i++
                    row += cell.toString(); cell.clear(); out += row; row = ArrayList()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); out += row }
        return out
    }

    private val CP1251: CharArray = (
        "ЂЃ‚ѓ„…†‡€‰Љ‹ЊЌЋЏђ‘’“”•–—\u0098™љ›њќћџ\u00a0ЎўЈ¤Ґ¦§Ё©Є«¬\u00ad®Ї°±Ііґµ¶·ё№є»јЅѕї" +
            "АБВГДЕЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдежзийклмнопрстуфхцчшщъыьэюя"
        ).toCharArray()
}
