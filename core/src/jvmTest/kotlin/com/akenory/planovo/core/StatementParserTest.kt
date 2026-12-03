package com.akenory.planovo.core

import com.akenory.planovo.core.statement.Csv
import com.akenory.planovo.core.statement.Inflate
import com.akenory.planovo.core.statement.PdfText
import com.akenory.planovo.core.statement.StatementNotUnderstood
import com.akenory.planovo.core.statement.StatementParser
import com.akenory.planovo.core.statement.Xlsx
import kotlinx.datetime.LocalDate
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Этап 16.1: общий разборщик выписок на обезличенных образцах — суммы и описания выдуманы, вид как у банков
 * (PDF с таблицей и шрифтом Type0 + ToUnicode, Excel, CSV в Windows-1251). Образцы собираются в самом тесте.
 */
class StatementParserTest {
    private fun deflate(data: ByteArray, level: Int = 6, zlib: Boolean = true): ByteArray {
        val d = Deflater(level, !zlib)
        d.setInput(data)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        return out.toByteArray()
    }

    @Test
    fun inflateMatchesJdk() {
        val rnd = Random(7)
        val text = buildString { repeat(3000) { append("Оплата PYATEROCHKA ${rnd.nextInt(1000)} ") } }.encodeToByteArray()
        val noise = ByteArray(70_000) { rnd.nextInt(256).toByte() }
        for (data in listOf(text, noise, ByteArray(0), "a".encodeToByteArray())) {
            for (level in listOf(0, 1, 6, 9)) {
                assertContentEquals(data, Inflate.zlib(deflate(data, level)), "уровень $level, ${data.size} байт")
                assertContentEquals(data, Inflate.raw(deflate(data, level, zlib = false)))
            }
        }
    }

    // ——— PDF ———

    /** Ячейка таблицы: текст в точке (x, y). */
    private class Cell(val x: Int, val y: Int, val text: String)

    /** PDF из ячеек: один шрифт Type0 (Identity-H) с ToUnicode, коды — номера символов; поток сжат. */
    private fun pdf(pages: List<List<Cell>>, compressObjects: Boolean = false): ByteArray {
        val chars = pages.flatten().flatMap { it.text.toList() }.distinct()
        val code = chars.withIndex().associate { (i, c) -> c to i + 1 }
        fun hex(s: String) = s.map { "%04X".format(code.getValue(it)) }.joinToString("")
        val cmap = buildString {
            append("/CIDInit /ProcSet findresource begin 12 dict begin begincmap\n1 begincodespacerange <0000> <FFFF> endcodespacerange\n")
            chars.chunked(100).forEach { chunk ->
                append("${chunk.size} beginbfchar\n")
                chunk.forEach { c -> append("<%04X> <%04X>\n".format(code.getValue(c), c.code)) }
                append("endbfchar\n")
            }
            append("endcmap CMapName currentdict /CMap defineresource pop end end")
        }.toByteArray(Charsets.ISO_8859_1)
        val objects = ArrayList<Pair<String, ByteArray?>>() // тело словаря и поток
        // 1 — каталог, 2 — страницы, 3 — шрифт, 4 — потомок, 5 — ToUnicode, дальше — страница и её содержимое.
        objects += "<< /Type /Catalog /Pages 2 0 R >>" to null
        val pageRefs = pages.indices.map { 6 + it * 2 }
        objects += "<< /Type /Pages /Kids [${pageRefs.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size} >>" to null
        objects += "<< /Type /Font /Subtype /Type0 /BaseFont /Demo /Encoding /Identity-H /DescendantFonts [4 0 R] /ToUnicode 5 0 R >>" to null
        objects += "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /Demo /DW 550 /W [1 [600 600] 3 10 500] >>" to null
        val cm = deflate(cmap)
        objects += "<< /Length ${cm.size} /Filter /FlateDecode >>" to cm
        pages.forEachIndexed { i, cells ->
            val content = buildString {
                cells.forEach { c -> append("BT /F1 9 Tf 1 0 0 1 ${c.x} ${c.y} Tm <${hex(c.text)}> Tj ET\n") }
            }.toByteArray(Charsets.ISO_8859_1)
            val z = deflate(content)
            objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> /Contents ${7 + i * 2} 0 R >>" to null
            objects += "<< /Length ${z.size} /Filter /FlateDecode >>" to z
        }
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.5\n%âã\n".toByteArray(Charsets.ISO_8859_1))
        if (compressObjects) {
            // Объекты без потоков — в потоке объектов (как у современных PDF).
            val plain = objects.withIndex().filter { it.value.second == null }
            val header = StringBuilder()
            val body = StringBuilder()
            plain.forEach { (i, o) -> header.append("${i + 1} ${body.length} "); body.append(o.first).append('\n') }
            val raw = (header.toString() + body).toByteArray(Charsets.ISO_8859_1)
            val z = deflate(raw)
            val n = objects.size + 1
            out.write("$n 0 obj\n<< /Type /ObjStm /N ${plain.size} /First ${header.length} /Length ${z.size} /Filter /FlateDecode >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
            out.write(z)
            out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            objects.forEachIndexed { i, (dict, stream) ->
                if (stream == null) return@forEachIndexed
                out.write("${i + 1} 0 obj\n$dict\nstream\n".toByteArray(Charsets.ISO_8859_1))
                out.write(stream)
                out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            }
            out.write("trailer\n<< /Root 1 0 R >>\n%%EOF".toByteArray(Charsets.ISO_8859_1))
        } else {
            objects.forEachIndexed { i, (dict, stream) ->
                out.write("${i + 1} 0 obj\n$dict\n".toByteArray(Charsets.ISO_8859_1))
                if (stream != null) {
                    out.write("stream\n".toByteArray(Charsets.ISO_8859_1))
                    out.write(stream)
                    out.write("\nendstream\n".toByteArray(Charsets.ISO_8859_1))
                }
                out.write("endobj\n".toByteArray(Charsets.ISO_8859_1))
            }
            out.write("trailer\n<< /Root 1 0 R >>\n%%EOF".toByteArray(Charsets.ISO_8859_1))
        }
        return out.toByteArray()
    }

    /** Выписка «как у банка»: шапка, итоги, таблица (дата и время, дата списания, сумма в валюте операции и карты). */
    private fun bankPdf(compressObjects: Boolean = false): ByteArray {
        val page1 = listOf(
            Cell(40, 800, "Справка о движении средств"),
            Cell(40, 780, "Пополнения:"), Cell(140, 780, "+55 000,00 ₽"),
            Cell(40, 766, "Расходы:"), Cell(140, 766, "-4 115,50 ₽"),
            Cell(40, 740, "Дата и время"), Cell(130, 740, "Дата списания"), Cell(220, 740, "Сумма в валюте операции"),
            Cell(330, 740, "Сумма в валюте карты"), Cell(430, 740, "Описание"),
            Cell(40, 720, "05.10.2026 12:31"), Cell(130, 720, "06.10.2026"), Cell(220, 720, "-1 250,00 ₽"),
            Cell(330, 720, "-1 250,00 ₽"), Cell(430, 720, "Оплата в DEMOMARKET 1234"),
            Cell(430, 708, "MOSCOW RUS"),
            Cell(40, 690, "06.10.2026 08:00"), Cell(130, 690, "06.10.2026"), Cell(220, 690, "+55 000,00 ₽"),
            Cell(330, 690, "+55 000,00 ₽"), Cell(430, 690, "Зарплата ООО Ромашка"),
        )
        val page2 = listOf(
            Cell(40, 800, "07.10.2026 19:45"), Cell(130, 800, "07.10.2026"), Cell(220, 800, "-2 620,50 ₽"),
            Cell(330, 800, "-2 620,50 ₽"), Cell(430, 800, "Перевод по СБП Анна П."),
            Cell(40, 780, "08.10.2026 10:10"), Cell(130, 780, "08.10.2026"), Cell(220, 780, "-245,00 ₽"),
            Cell(330, 780, "-245,00 ₽"), Cell(430, 780, "Оплата в KAFE ZHURAVL"),
        )
        return pdf(listOf(page1, page2), compressObjects)
    }

    @Test
    fun pdfTextIsReadLineByLine() {
        val lines = PdfText.lines(bankPdf())
        assertTrue(lines.any { it == "Справка о движении средств" }, lines.joinToString("\n"))
        assertTrue(lines.any { it.startsWith("05.10.2026 12:31 06.10.2026 -1 250,00 ₽ -1 250,00 ₽ Оплата в DEMOMARKET 1234") }, lines.joinToString("\n"))
        assertTrue("MOSCOW RUS" in lines)
        // Поток объектов (PDF 1.5) — то же самое.
        assertEquals(lines, PdfText.lines(bankPdf(compressObjects = true)))
    }

    @Test
    fun pdfStatementMatchesTotals() {
        val s = StatementParser.parse("выписка.pdf", bankPdf())
        assertTrue(s.checked)
        assertEquals(4, s.lines.size)
        assertEquals(Money.rub(55_000), s.income)
        assertEquals(Money(411_550), s.expense)
        val first = s.lines.first()
        assertEquals(LocalDate(2026, 10, 5), first.date)
        assertEquals(Money(-125_000), first.amount)
        assertEquals("Оплата в DEMOMARKET 1234 MOSCOW RUS", first.text)
        assertEquals("Перевод по СБП Анна П.", s.lines[2].text)
    }

    @Test
    fun wrongTotalsMeanNotUnderstood() {
        val lines = listOf(
            "Поступления: 1 000,00",
            "Списания: 999,00",
            "01.10.2026 Покупка 500,00",
        )
        assertFailsWith<StatementNotUnderstood> { StatementParser.fromLines("x", lines) }
    }

    @Test
    fun secondColumnChosenByTotals() {
        // Первая сумма — в валюте операции (доллары), вторая — в рублях; итоги выписки — в рублях.
        val lines = listOf(
            "Зачисления: 0,00",
            "Расходы: 900,00",
            "02.10.2026 -10,00 -900,00 Оплата APPSTORE",
        )
        val s = StatementParser.fromLines("x", lines)
        assertEquals(Money(-90_000), s.lines.single().amount)
    }

    // ——— Excel ———

    private fun xlsx(rows: List<List<Any?>>, dateStyle: Boolean = false): ByteArray {
        val strings = ArrayList<String>()
        fun col(i: Int) = ('A' + i).toString()
        val sheet = buildString {
            append("<?xml version=\"1.0\"?><worksheet><sheetData>")
            rows.forEachIndexed { r, row ->
                append("<row r=\"${r + 1}\">")
                row.forEachIndexed { c, v ->
                    when (v) {
                        null -> Unit
                        is Number -> append("<c r=\"${col(c)}${r + 1}\"${if (dateStyle && c == 0) " s=\"1\"" else ""}><v>$v</v></c>")
                        else -> {
                            strings += v.toString()
                            append("<c r=\"${col(c)}${r + 1}\" t=\"s\"><v>${strings.size - 1}</v></c>")
                        }
                    }
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }
        val shared = "<sst>" + strings.joinToString("") { "<si><t>${it.replace("&", "&amp;")}</t></si>" } + "</sst>"
        val styles = "<styleSheet><cellXfs count=\"2\"><xf numFmtId=\"0\"/><xf numFmtId=\"14\"/></cellXfs></styleSheet>"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, body) in listOf("xl/worksheets/sheet1.xml" to sheet, "xl/sharedStrings.xml" to shared, "xl/styles.xml" to styles)) {
                z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun xlsxStatementWithIncomeAndExpenseColumns() {
        val bytes = xlsx(
            listOf(
                listOf("Выписка по счёту"),
                listOf("Поступления", "30 000,00"),
                listOf("Списания", "1 700,00"),
                listOf("Дата", "Описание", "Приход", "Расход"),
                listOf("01.10.2026", "Зарплата аванс", "30 000,00", null),
                listOf("02.10.2026", "Покупка товаров DEMO APTEKA MCC 5912", null, "1 200,00"),
                listOf("03.10.2026", "Покупка товаров BUS TRANSPORT MCC 4131", null, "500,00"),
            ),
        )
        val s = StatementParser.parse("выписка.xlsx", bytes)
        assertTrue(s.checked)
        assertEquals(listOf(Money.rub(30_000), Money.rub(-1_200), Money.rub(-500)), s.lines.map { it.amount })
        assertEquals("Покупка товаров DEMO APTEKA MCC 5912", s.lines[1].text)
    }

    @Test
    fun xlsxDatesAsNumbers() {
        val bytes = xlsx(listOf(listOf(46300, "Покупка", "-150.50")), dateStyle = true)
        val rows = Xlsx.rows(bytes)
        assertEquals("05.10.2026", rows[0][0])
        val s = StatementParser.parse("x.xlsx", bytes)
        assertEquals(Money(-15_050), s.lines.single().amount)
        assertTrue(!s.checked, "итогов нет — проверить глазами")
    }

    // ——— CSV ———

    @Test
    fun csvInWindows1251() {
        val text = "Дата;Сумма;Описание\r\n05.10.2026;-1 250,00;\"Оплата; DEMOMARKET\"\r\n06.10.2026;55 000,00;Зарплата\r\n"
        val bytes = text.toByteArray(charset("windows-1251"))
        assertEquals(text, Csv.text(bytes))
        val s = StatementParser.parse("x.csv", bytes)
        assertEquals(listOf(Money(-125_000), Money.rub(55_000)), s.lines.map { it.amount })
        assertEquals("Оплата; DEMOMARKET", s.lines.first().text)
    }

    @Test
    fun cp1251TableIsComplete() {
        val all = ByteArray(128) { (it + 128).toByte() }
        assertEquals(String(all, charset("windows-1251")).replace('�', '\u0098'), Csv.text(all + byteArrayOf()).let {
            // Csv.text сначала пробует UTF-8 — эти байты в UTF-8 недопустимы, значит, Windows-1251.
            it
        })
    }
}
