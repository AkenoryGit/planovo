package com.akenory.planovo.core.statement

// Текст из PDF (этап 16) — свой маленький чтец, общий с iPhone: объекты и потоки (FlateDecode, потоки объектов),
// страницы по дереву, шрифты (ToUnicode, WinAnsi, Differences, ширины), операторы текста. Кусочки текста
// раскладываются по строкам по координатам: строка — одна высота, слева направо, пробел — по зазору.
// Этого хватает для выписок банков (таблицы текста). Картинки, формы и шифрование не поддерживаются.

object PdfText {
    /** Строки текста всех страниц сверху вниз. */
    fun lines(data: ByteArray): List<String> = Document(data).pages().flatMap { page -> page.lines() }

    // ——— Объекты ———

    private class Obj(val body: String, val stream: ByteArray?)

    private class Document(val data: ByteArray) {
        val text: String = latin1(data)
        val objects = HashMap<Int, Obj>()

        init {
            if (text.indexOf("/Encrypt") >= 0 && Regex("/Encrypt\\s+\\d+\\s+\\d+\\s+R").containsMatchIn(text)) {
                throw StatementFormatException("Выписка защищена паролем — сохраните её без защиты (например, «Печать → PDF»)")
            }
            OBJ.findAll(text).forEach { m ->
                val num = m.groupValues[1].toInt()
                val start = m.range.last + 1
                val end = text.indexOf("endobj", start).takeIf { it >= 0 } ?: text.length
                val s = text.indexOf("stream", start)
                if (s in start until end && !text.startsWith("endstream", s - 3)) {
                    val dict = text.substring(start, s)
                    var dataStart = s + 6
                    if (text.getOrNull(dataStart) == '\r') dataStart++
                    if (text.getOrNull(dataStart) == '\n') dataStart++
                    val length = LENGTH.find(dict)?.let { lm ->
                        if (lm.groupValues[2].isNotEmpty()) null else lm.groupValues[1].toInt()
                    }
                    val dataEnd = if (length != null && dataStart + length <= data.size &&
                        text.indexOf("endstream", dataStart + length).let { it in 0..dataStart + length + 4 }
                    ) dataStart + length else text.indexOf("endstream", dataStart).takeIf { it >= 0 }?.let { trimEol(it) } ?: end
                    objects[num] = Obj(dict, data.copyOfRange(dataStart, dataEnd))
                } else {
                    objects[num] = Obj(text.substring(start, end), null)
                }
            }
            // Потоки объектов (PDF 1.5+): внутри — тела объектов без потоков.
            objects.values.filter { "/ObjStm" in it.body && it.stream != null }.forEach { os ->
                val decoded = runCatching { latin1(decode(os.body, os.stream!!)) }.getOrNull() ?: return@forEach
                val n = INT_KEY("N").find(os.body)?.groupValues?.get(1)?.toInt() ?: return@forEach
                val first = INT_KEY("First").find(os.body)?.groupValues?.get(1)?.toInt() ?: return@forEach
                val header = decoded.substring(0, minOf(first, decoded.length)).trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
                for (i in 0 until minOf(n, header.size / 2)) {
                    val num = header[2 * i]
                    val off = first + header[2 * i + 1]
                    val next = if (i + 1 < header.size / 2) first + header[2 * i + 3] else decoded.length
                    if (num !in objects && off < decoded.length) objects[num] = Obj(decoded.substring(off, minOf(next, decoded.length)), null)
                }
            }
        }

        private fun trimEol(i: Int): Int {
            var e = i
            if (e > 0 && text[e - 1] == '\n') e--
            if (e > 0 && text[e - 1] == '\r') e--
            return e
        }

        fun obj(ref: String?): Obj? = ref?.let { REF.find(it)?.groupValues?.get(1)?.toIntOrNull()?.let(objects::get) }

        /** Значение ключа словаря: ссылка разворачивается в тело объекта. */
        fun resolve(dict: String, key: String): String? {
            val v = value(dict, key) ?: return null
            return if (REF_ONLY.matches(v.trim())) obj(v)?.body else v
        }

        fun pages(): List<Page> {
            val root = Regex("/Root\\s+(\\d+\\s+\\d+\\s+R)").findAll(text).lastOrNull()?.let { obj(it.groupValues[1]) }
                ?: objects.values.firstOrNull { TYPE_CATALOG.containsMatchIn(it.body) }
            val pagesRoot = root?.let { r -> value(r.body, "Pages")?.let(::obj) }
            val out = ArrayList<Page>()
            if (pagesRoot != null) collect(pagesRoot, null, out, 0)
            if (out.isEmpty()) {
                objects.toList().sortedBy { it.first }.filter { TYPE_PAGE.containsMatchIn(it.second.body) }
                    .forEach { out += Page(this, it.second.body, null) }
            }
            return out
        }

        private fun collect(node: Obj, inheritedResources: String?, out: MutableList<Page>, depth: Int) {
            if (depth > 30) return
            val resources = resolve(node.body, "Resources") ?: inheritedResources
            if (TYPE_PAGES.containsMatchIn(node.body)) {
                val kids = value(node.body, "Kids") ?: return
                REF.findAll(kids).forEach { m -> objects[m.groupValues[1].toInt()]?.let { collect(it, resources, out, depth + 1) } }
            } else if (TYPE_PAGE.containsMatchIn(node.body)) {
                out += Page(this, node.body, resources)
            }
        }

        val fonts = HashMap<String, Font>()

        fun font(ref: String): Font = fonts.getOrPut(ref) {
            val body = (if (REF_ONLY.matches(ref.trim())) obj(ref)?.body else ref).orEmpty()
            Font.of(this, body)
        }
    }

    // ——— Страница ———

    private class Run(val x: Double, val y: Double, val endX: Double, val size: Double, val text: String)

    private class Page(val doc: Document, val body: String, inheritedResources: String?) {
        val resources: String = doc.resolve(body, "Resources") ?: inheritedResources.orEmpty()

        fun lines(): List<String> {
            val contents = value(body, "Contents") ?: return emptyList()
            val streams = REF.findAll(contents).mapNotNull { doc.objects[it.groupValues[1].toInt()] }.toList()
            val bytes = streams.flatMap { o -> o.stream?.let { s -> runCatching { decode(o.body, s).toList() }.getOrNull() }.orEmpty() + listOf(10.toByte()) }
            val runs = Interpreter(doc, resources).run(bytes.toByteArray())
            return layout(runs)
        }
    }

    /** Кусочки — в строки: одна высота (с допуском), слева направо; зазор шире трети кегля — пробел. */
    private fun layout(runs: List<Run>): List<String> {
        if (runs.isEmpty()) return emptyList()
        val sorted = runs.filter { it.text.isNotBlank() }.sortedByDescending { it.y }
        val lines = ArrayList<MutableList<Run>>()
        for (r in sorted) {
            val line = lines.lastOrNull()
            val tolerance = maxOf(1.5, r.size * 0.35)
            if (line != null && kotlin.math.abs(line.first().y - r.y) <= tolerance) line += r else lines += mutableListOf(r)
        }
        return lines.map { line ->
            val sb = StringBuilder()
            var endX = Double.NEGATIVE_INFINITY
            for (r in line.sortedBy { it.x }) {
                if (sb.isNotEmpty() && r.x - endX > r.size * 0.2 && !sb.endsWith(" ") && !r.text.startsWith(" ")) sb.append(' ')
                sb.append(r.text)
                endX = maxOf(endX, r.endX)
            }
            sb.toString().replace(Regex("\\s+"), " ").trim()
        }.filter { it.isNotEmpty() }
    }

    // ——— Шрифт ———

    private class Font(
        val twoByte: Boolean,
        val toUnicode: Map<Int, String>,
        val simple: Array<String?>,
        val widths: Map<Int, Double>,
        val defaultWidth: Double,
    ) {
        fun decode(bytes: ByteArray): List<Pair<String, Double>> {
            val out = ArrayList<Pair<String, Double>>()
            if (twoByte) {
                var i = 0
                while (i + 1 < bytes.size) {
                    val code = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                    out += (toUnicode[code] ?: "") to (widths[code] ?: defaultWidth)
                    i += 2
                }
            } else {
                for (b in bytes) {
                    val code = b.toInt() and 0xFF
                    out += (toUnicode[code] ?: simple[code] ?: "") to (widths[code] ?: defaultWidth)
                }
            }
            return out
        }

        companion object {
            fun of(doc: Document, body: String): Font {
                val subtype = NAME_KEY("Subtype").find(body)?.groupValues?.get(1)
                val twoByte = subtype == "Type0"
                val toUnicode = doc.obj(value(body, "ToUnicode"))?.let { o -> o.stream?.let { cmap(latin1(decode(o.body, it))) } }.orEmpty()
                val widths = HashMap<Int, Double>()
                var defaultWidth = 500.0
                if (twoByte) {
                    val descendant = value(body, "DescendantFonts")?.let { d ->
                        val inner = d.trim().removePrefix("[").removeSuffix("]").trim()
                        if (REF_ONLY.matches(inner)) doc.obj(inner)?.body else inner.removePrefix("<<").let { "<<$it" }
                    }.orEmpty()
                    defaultWidth = INT_KEY("DW").find(descendant)?.groupValues?.get(1)?.toDouble() ?: 1000.0
                    (doc.resolve(descendant, "W"))?.let { parseW(it, widths) }
                } else {
                    val first = INT_KEY("FirstChar").find(body)?.groupValues?.get(1)?.toInt() ?: 0
                    doc.resolve(body, "Widths")?.let { w ->
                        NUMBER.findAll(w).forEachIndexed { i, m -> widths[first + i] = m.value.toDouble() }
                    }
                }
                val simple = arrayOfNulls<String>(256)
                if (!twoByte) {
                    for (c in 32..126) simple[c] = c.toChar().toString()
                    val enc = value(body, "Encoding")?.trim()
                    val encBody = if (enc != null && REF_ONLY.matches(enc)) doc.obj(enc)?.body else enc
                    if (encBody != null) {
                        WIN_ANSI_HIGH.forEach { (code, ch) -> simple[code] = ch.toString() }
                        value(encBody, "Differences")?.let { diff ->
                            var code = 0
                            DIFF_TOKEN.findAll(diff).forEach { t ->
                                val v = t.value
                                if (v.startsWith("/")) {
                                    glyph(v.substring(1))?.let { simple[code and 0xFF] = it }
                                    code++
                                } else code = v.toInt()
                            }
                        }
                    }
                }
                return Font(twoByte, toUnicode, simple, widths, defaultWidth)
            }

            private fun parseW(w: String, out: MutableMap<Int, Double>) {
                val tokens = Regex("\\[|]|-?\\d+(?:\\.\\d+)?").findAll(w).map { it.value }.toList()
                var i = 0
                while (i < tokens.size) {
                    val a = tokens[i].toDoubleOrNull()
                    if (a == null) { i++; continue }
                    if (tokens.getOrNull(i + 1) == "[") {
                        var j = i + 2
                        var code = a.toInt()
                        while (j < tokens.size && tokens[j] != "]") { out[code++] = tokens[j].toDouble(); j++ }
                        i = j + 1
                    } else {
                        val b = tokens.getOrNull(i + 1)?.toDoubleOrNull()
                        val width = tokens.getOrNull(i + 2)?.toDoubleOrNull()
                        if (b != null && width != null) for (c in a.toInt()..b.toInt()) out[c] = width
                        i += 3
                    }
                }
            }

            /** CMap ToUnicode: bfchar и bfrange. */
            fun cmap(text: String): Map<Int, String> {
                val out = HashMap<Int, String>()
                BFCHAR.findAll(text).forEach { block ->
                    HEX_PAIR.findAll(block.groupValues[1]).forEach { m -> out[m.groupValues[1].toInt(16)] = utf16(m.groupValues[2]) }
                }
                BFRANGE.findAll(text).forEach { block ->
                    RANGE.findAll(block.groupValues[1]).forEach { m ->
                        val lo = m.groupValues[1].toInt(16)
                        val hi = m.groupValues[2].toInt(16)
                        val dst = m.groupValues[3]
                        if (dst.startsWith("[")) {
                            Regex("<([0-9A-Fa-f]*)>").findAll(dst).forEachIndexed { i, d -> if (lo + i <= hi) out[lo + i] = utf16(d.groupValues[1]) }
                        } else {
                            val base = dst.trim('<', '>')
                            val start = base.takeLast(4).toIntOrNull(16) ?: 0
                            val prefix = utf16(base.dropLast(4))
                            for (c in lo..minOf(hi, lo + 65_535)) out[c] = prefix + (start + (c - lo)).toChar()
                        }
                    }
                }
                return out
            }

            private fun utf16(hex: String): String {
                val sb = StringBuilder()
                var i = 0
                while (i + 4 <= hex.length) {
                    sb.append(hex.substring(i, i + 4).toInt(16).toChar())
                    i += 4
                }
                if (hex.length == 2) sb.append(hex.toInt(16).toChar())
                return sb.toString()
            }
        }
    }

    // ——— Операторы текста ———

    private class Interpreter(val doc: Document, val resources: String) {
        private val fontsDict: String = doc.resolve(resources, "Font").orEmpty()
        private val runs = ArrayList<Run>()
        private var ctm = M.ID
        private val stack = ArrayList<M>()
        private var tm = M.ID
        private var tlm = M.ID
        private var font: Font? = null
        private var size = 10.0
        private var leading = 0.0
        private var charSpacing = 0.0
        private var wordSpacing = 0.0
        private var scale = 1.0

        fun run(content: ByteArray): List<Run> {
            val ops = ArrayList<Any>()
            Lexer(content).forEach { token ->
                if (token is Op) {
                    runCatching { exec(token.name, ops) }
                    ops.clear()
                } else ops += token
            }
            return runs
        }

        private fun num(o: Any?): Double = (o as? Double) ?: 0.0

        private fun exec(op: String, a: List<Any>) {
            when (op) {
                "q" -> stack += ctm
                "Q" -> if (stack.isNotEmpty()) ctm = stack.removeAt(stack.size - 1)
                "cm" -> ctm = M(num(a[0]), num(a[1]), num(a[2]), num(a[3]), num(a[4]), num(a[5])).times(ctm)
                "BT" -> { tm = M.ID; tlm = M.ID }
                "Tf" -> {
                    val name = a.getOrNull(0) as? Name
                    size = num(a.getOrNull(1))
                    font = name?.let { value(fontsDict, it.name) }?.let { doc.font(it) }
                }
                "TL" -> leading = num(a[0])
                "Tc" -> charSpacing = num(a[0])
                "Tw" -> wordSpacing = num(a[0])
                "Tz" -> scale = num(a[0]) / 100.0
                "Td" -> { tlm = M.translate(num(a[0]), num(a[1])).times(tlm); tm = tlm }
                "TD" -> { leading = -num(a[1]); tlm = M.translate(num(a[0]), num(a[1])).times(tlm); tm = tlm }
                "Tm" -> { tlm = M(num(a[0]), num(a[1]), num(a[2]), num(a[3]), num(a[4]), num(a[5])); tm = tlm }
                "T*" -> nextLine()
                "Tj" -> (a.lastOrNull() as? ByteArray)?.let { show(it) }
                "'" -> { nextLine(); (a.lastOrNull() as? ByteArray)?.let { show(it) } }
                "\"" -> {
                    wordSpacing = num(a.getOrNull(0)); charSpacing = num(a.getOrNull(1))
                    nextLine(); (a.lastOrNull() as? ByteArray)?.let { show(it) }
                }
                "TJ" -> (a.lastOrNull() as? List<*>)?.forEach { item ->
                    when (item) {
                        is ByteArray -> show(item)
                        is Double -> {
                            val shift = -item / 1000.0 * size * scale
                            if (item < -180) addSpace()
                            tm = M.translate(shift, 0.0).times(tm)
                        }
                    }
                }
            }
        }

        private fun nextLine() {
            tlm = M.translate(0.0, -leading).times(tlm)
            tm = tlm
        }

        private var pendingSpace = false

        private fun addSpace() { pendingSpace = true }

        private fun show(bytes: ByteArray) {
            val f = font ?: return
            val glyphs = f.decode(bytes)
            val start = tm.times(ctm)
            val sb = StringBuilder()
            if (pendingSpace) { sb.append(' '); pendingSpace = false }
            var advance = 0.0
            for ((ch, w) in glyphs) {
                sb.append(ch)
                advance += (w / 1000.0 * size + charSpacing + if (ch == " ") wordSpacing else 0.0) * scale
            }
            tm = M.translate(advance, 0.0).times(tm)
            val end = tm.times(ctm)
            val fontSize = kotlin.math.abs(size * start.d).takeIf { it > 0.0 } ?: kotlin.math.abs(size * start.a)
            runs += Run(start.e, start.f, end.e, fontSize.coerceAtLeast(1.0), sb.toString())
        }
    }

    /** Матрица 3×3 PDF [a b 0; c d 0; e f 1]. */
    private data class M(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
        fun times(o: M) = M(
            a * o.a + b * o.c, a * o.b + b * o.d,
            c * o.a + d * o.c, c * o.b + d * o.d,
            e * o.a + f * o.c + o.e, e * o.b + f * o.d + o.f,
        )

        companion object {
            val ID = M(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
            fun translate(x: Double, y: Double) = M(1.0, 0.0, 0.0, 1.0, x, y)
        }
    }

    // ——— Лексер содержимого ———

    private class Name(val name: String)
    private class Op(val name: String)

    private class Lexer(val d: ByteArray) {
        var i = 0

        fun forEach(block: (Any) -> Unit) {
            while (true) {
                val t = next() ?: return
                block(t)
            }
        }

        private fun ch(): Int = if (i < d.size) d[i].toInt() and 0xFF else -1

        private fun skipSpace() {
            while (i < d.size) {
                val c = ch()
                if (c == '%'.code) { while (i < d.size && ch() != 10 && ch() != 13) i++; continue }
                if (c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32) i++ else break
            }
        }

        fun next(): Any? {
            skipSpace()
            if (i >= d.size) return null
            val c = ch()
            return when {
                c == '('.code -> literal()
                c == '<'.code && d.getOrNull(i + 1)?.toInt() == '<'.code -> { i += 2; Op("<<") }
                c == '>'.code && d.getOrNull(i + 1)?.toInt() == '>'.code -> { i += 2; Op(">>") }
                c == '<'.code -> hex()
                c == '['.code -> { i++; array() }
                c == ']'.code -> { i++; Op("]") }
                c == '/'.code -> { i++; Name(word()) }
                c == '+'.code || c == '-'.code || c == '.'.code || c in '0'.code..'9'.code -> word().toDoubleOrNull() ?: 0.0
                else -> {
                    val w = word().ifEmpty { i++; "?" }
                    if (w == "BI") { skipInlineImage(); Op("EI") } else Op(w)
                }
            }
        }

        private fun array(): List<Any> {
            val out = ArrayList<Any>()
            while (true) {
                val t = next() ?: return out
                if (t is Op && t.name == "]") return out
                out += t
            }
        }

        private fun word(): String {
            val start = i
            while (i < d.size) {
                val c = ch()
                if (c in DELIMS) break
                i++
            }
            return d.copyOfRange(start, i).decodeToString()
        }

        private fun literal(): ByteArray {
            i++
            val out = ArrayList<Byte>()
            var depth = 1
            while (i < d.size) {
                val c = ch()
                i++
                when (c) {
                    '\\'.code -> {
                        val e = ch(); i++
                        when (e) {
                            'n'.code -> out += 10; 'r'.code -> out += 13; 't'.code -> out += 9
                            'b'.code -> out += 8; 'f'.code -> out += 12
                            13 -> if (ch() == 10) i++
                            10 -> Unit
                            in '0'.code..'7'.code -> {
                                var v = e - '0'.code
                                repeat(2) { if (ch() in '0'.code..'7'.code) { v = v * 8 + (ch() - '0'.code); i++ } }
                                out += v.toByte()
                            }
                            else -> out += e.toByte()
                        }
                    }
                    '('.code -> { depth++; out += c.toByte() }
                    ')'.code -> { depth--; if (depth == 0) return out.toByteArray(); out += c.toByte() }
                    else -> out += c.toByte()
                }
            }
            return out.toByteArray()
        }

        private fun hex(): ByteArray {
            i++
            val sb = StringBuilder()
            while (i < d.size && ch() != '>'.code) {
                val c = ch().toChar()
                if (c.isLetterOrDigit()) sb.append(c)
                i++
            }
            i++
            if (sb.length % 2 == 1) sb.append('0')
            return ByteArray(sb.length / 2) { k -> sb.substring(2 * k, 2 * k + 2).toInt(16).toByte() }
        }

        private fun skipInlineImage() {
            while (i + 2 < d.size) {
                if (ch() == 'E'.code && d[i + 1].toInt() == 'I'.code && (i == 0 || (d[i - 1].toInt() and 0xFF) in WHITE) &&
                    (i + 2 >= d.size || (d[i + 2].toInt() and 0xFF) in WHITE)
                ) { i += 2; return }
                i++
            }
            i = d.size
        }

        companion object {
            val WHITE = setOf(0, 9, 10, 12, 13, 32)
            val DELIMS = WHITE + setOf('('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '{'.code, '}'.code, '/'.code, '%'.code)
        }
    }

    // ——— Общее ———

    private fun latin1(b: ByteArray): String = CharArray(b.size) { (b[it].toInt() and 0xFF).toChar() }.concatToString()

    /** Распаковать поток по /Filter: FlateDecode (с предсказателем PNG) и ASCIIHex; остальное — как есть. */
    private fun decode(dict: String, raw: ByteArray): ByteArray {
        var data = raw
        val filters = Regex("/(FlateDecode|Fl|ASCIIHexDecode|AHx|ASCII85Decode|A85)\\b").findAll(value(dict, "Filter").orEmpty()).map { it.groupValues[1] }.toList()
        for (f in filters) {
            data = when (f) {
                "FlateDecode", "Fl" -> Inflate.zlib(data)
                "ASCIIHexDecode", "AHx" -> {
                    val s = latin1(data).substringBefore('>').filter { it.isLetterOrDigit() }.let { if (it.length % 2 == 1) it + "0" else it }
                    ByteArray(s.length / 2) { k -> s.substring(2 * k, 2 * k + 2).toInt(16).toByte() }
                }
                else -> ascii85(data)
            }
        }
        val predictor = INT_KEY("Predictor").find(dict)?.groupValues?.get(1)?.toInt() ?: 1
        if (predictor >= 10) {
            val columns = INT_KEY("Columns").find(dict)?.groupValues?.get(1)?.toInt() ?: 1
            data = png(data, columns)
        }
        return data
    }

    private fun png(data: ByteArray, columns: Int): ByteArray {
        val row = columns + 1
        val out = ByteArray(data.size / row * columns)
        var prev = ByteArray(columns)
        for (r in 0 until data.size / row) {
            val type = data[r * row].toInt()
            val cur = ByteArray(columns) { data[r * row + 1 + it] }
            for (k in 0 until columns) {
                val left = if (k > 0) cur[k - 1].toInt() and 0xFF else 0
                val up = prev[k].toInt() and 0xFF
                val v = cur[k].toInt() and 0xFF
                cur[k] = when (type) {
                    1 -> v + left
                    2 -> v + up
                    3 -> v + (left + up) / 2
                    4 -> {
                        val ul = if (k > 0) prev[k - 1].toInt() and 0xFF else 0
                        val p = left + up - ul
                        val pa = kotlin.math.abs(p - left); val pb = kotlin.math.abs(p - up); val pc = kotlin.math.abs(p - ul)
                        v + if (pa <= pb && pa <= pc) left else if (pb <= pc) up else ul
                    }
                    else -> v
                }.toByte()
            }
            cur.copyInto(out, r * columns)
            prev = cur
        }
        return out
    }

    private fun ascii85(data: ByteArray): ByteArray {
        val s = latin1(data).substringBefore("~>").filter { !it.isWhitespace() }
        val out = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            if (s[i] == 'z') { repeat(4) { out += 0 }; i++; continue }
            val group = s.substring(i, minOf(i + 5, s.length))
            val padded = group.padEnd(5, 'u')
            var v = 0L
            for (ch in padded) v = v * 85 + (ch.code - 33)
            val bytes = listOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
            out += bytes.take(group.length - 1)
            i += 5
        }
        return out.toByteArray()
    }

    /**
     * Значение ключа в словаре PDF (текст): ссылка «12 0 R», имя, число, строка, массив или вложенный словарь —
     * как есть, с учётом вложенности скобок.
     */
    fun value(dict: String, key: String): String? {
        var from = 0
        while (true) {
            val k = dict.indexOf("/$key", from)
            if (k < 0) return null
            val after = k + key.length + 1
            val next = dict.getOrNull(after)
            if (next != null && (next.isLetterOrDigit() || next == '_' || next == '.' || next == '+' || next == '-')) { from = after; continue }
            var i = after
            while (i < dict.length && dict[i].isWhitespace()) i++
            if (i >= dict.length) return null
            return when {
                dict.startsWith("<<", i) -> balanced(dict, i, "<<", ">>")
                dict[i] == '[' -> balanced(dict, i, "[", "]")
                dict[i] == '(' -> balanced(dict, i, "(", ")")
                dict[i] == '<' -> dict.substring(i, dict.indexOf('>', i).let { if (it < 0) dict.length else it + 1 })
                dict[i] == '/' -> "/" + dict.substring(i + 1).takeWhile { !it.isWhitespace() && it !in "/[]<>()" }
                else -> REF_AT.find(dict, i)?.takeIf { it.range.first == i }?.value ?: dict.substring(i).takeWhile { !it.isWhitespace() && it !in "/[]<>()" }
            }
        }
    }

    private fun balanced(s: String, start: Int, open: String, close: String): String {
        var depth = 0
        var i = start
        while (i < s.length) {
            when {
                s.startsWith(open, i) -> { depth++; i += open.length }
                s.startsWith(close, i) -> { depth--; i += close.length; if (depth == 0) return s.substring(start, i) }
                else -> i++
            }
        }
        return s.substring(start)
    }

    private val OBJ = Regex("(\\d+)\\s+(\\d+)\\s+obj\\b")
    private val REF = Regex("(\\d+)\\s+\\d+\\s+R\\b")
    private val REF_ONLY = Regex("\\d+\\s+\\d+\\s+R")
    private val REF_AT = Regex("\\d+\\s+\\d+\\s+R\\b")
    private val LENGTH = Regex("/Length\\s+(\\d+)(\\s+\\d+\\s+R)?")
    private val TYPE_CATALOG = Regex("/Type\\s*/Catalog\\b")
    private val TYPE_PAGES = Regex("/Type\\s*/Pages\\b")
    private val TYPE_PAGE = Regex("/Type\\s*/Page\\b(?!s)")
    private val NUMBER = Regex("-?\\d+(?:\\.\\d+)?")
    private val DIFF_TOKEN = Regex("/[^\\s/\\[\\]]+|\\d+")
    private val BFCHAR = Regex("beginbfchar(.*?)endbfchar", RegexOption.DOT_MATCHES_ALL)
    private val BFRANGE = Regex("beginbfrange(.*?)endbfrange", RegexOption.DOT_MATCHES_ALL)
    private val HEX_PAIR = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]*)>")
    private val RANGE = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>\\s*(<[0-9A-Fa-f]*>|\\[[^\\]]*\\])")
    private fun INT_KEY(key: String) = Regex("/$key\\s+(-?\\d+)")
    private fun NAME_KEY(key: String) = Regex("/$key\\s*/(\\w+)")

    /** WinAnsi выше 127 — то, что встречается в выписках. */
    private val WIN_ANSI_HIGH = mapOf(0x96 to '–', 0x97 to '—', 0xA0 to ' ', 0x95 to '•', 0xAB to '«', 0xBB to '»', 0x93 to '“', 0x94 to '”', 0xB9 to '№')

    /** Имя глифа → символ: uniXXXX, кириллица afii, основные латинские имена. */
    internal fun glyph(name: String): String? {
        if (name.startsWith("uni") && name.length >= 7) return name.substring(3, 7).toIntOrNull(16)?.toChar()?.toString()
        if (name.startsWith("afii")) {
            val n = name.drop(4).toIntOrNull() ?: return null
            return when (n) {
                in 10017..10022 -> ('А' + (n - 10017)).toString()
                10023 -> "Ё"
                in 10024..10049 -> ('Ж' + (n - 10024)).toString()
                in 10065..10070 -> ('а' + (n - 10065)).toString()
                10071 -> "ё"
                in 10072..10097 -> ('ж' + (n - 10072)).toString()
                61352 -> "№"
                else -> null
            }
        }
        if (name.length == 1) return name
        return GLYPHS[name]
    }

    private val GLYPHS = mapOf(
        "space" to " ", "period" to ".", "comma" to ",", "hyphen" to "-", "minus" to "−", "colon" to ":", "semicolon" to ";",
        "slash" to "/", "parenleft" to "(", "parenright" to ")", "plus" to "+", "percent" to "%", "numbersign" to "#",
        "quotedbl" to "\"", "quotesingle" to "'", "asterisk" to "*", "underscore" to "_", "at" to "@", "ampersand" to "&",
        "zero" to "0", "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6",
        "seven" to "7", "eight" to "8", "nine" to "9", "endash" to "–", "emdash" to "—", "guillemotleft" to "«",
        "guillemotright" to "»", "numero" to "№", "nbspace" to " ", "ruble" to "₽", "equal" to "=",
    )
}
