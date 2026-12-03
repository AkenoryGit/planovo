package com.akenory.planovo.core.statement

// Распаковка Deflate (RFC 1951) и zlib (RFC 1950) — для PDF (FlateDecode) и xlsx (zip). Свой код, без java.*:
// ядро общее с iPhone. Скорость не главное — выписки маленькие.

/** Ошибка разбора файла выписки: файл повреждён или устроен не так, как мы ждём. */
class StatementFormatException(message: String) : Exception(message)

object Inflate {
    /** Поток zlib (два байта заголовка, Deflate, Adler-32). Без заголовка — как «сырой» Deflate. */
    fun zlib(data: ByteArray): ByteArray {
        if (data.size >= 2) {
            val cmf = data[0].toInt() and 0xFF
            val flg = data[1].toInt() and 0xFF
            if (cmf and 0x0F == 8 && (cmf * 256 + flg) % 31 == 0) return raw(data, 2)
        }
        return raw(data, 0)
    }

    /** «Сырой» Deflate с позиции [start]. Обрыв в конце (бывает в PDF) — отдаём, что успели распаковать. */
    fun raw(data: ByteArray, start: Int = 0): ByteArray {
        val r = Reader(data, start)
        val out = Output()
        try {
            while (true) {
                val last = r.bits(1)
                when (r.bits(2)) {
                    0 -> stored(r, out)
                    1 -> block(r, out, FIXED_LIT, FIXED_DIST)
                    2 -> {
                        val (lit, dist) = dynamic(r)
                        block(r, out, lit, dist)
                    }
                    else -> throw StatementFormatException("Повреждённый сжатый поток")
                }
                if (last == 1) break
            }
        } catch (e: IndexOutOfBoundsException) {
            if (out.size == 0) throw StatementFormatException("Сжатый поток оборван")
        }
        return out.toByteArray()
    }

    private class Reader(val data: ByteArray, var pos: Int) {
        private var bitBuf = 0
        private var bitCount = 0

        fun bits(n: Int): Int {
            while (bitCount < n) {
                if (pos >= data.size) throw IndexOutOfBoundsException()
                bitBuf = bitBuf or ((data[pos++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val v = bitBuf and ((1 shl n) - 1)
            bitBuf = bitBuf ushr n
            bitCount -= n
            return v
        }

        fun alignByte() {
            bitBuf = 0
            bitCount = 0
        }

        fun byte(): Int {
            if (pos >= data.size) throw IndexOutOfBoundsException()
            return data[pos++].toInt() and 0xFF
        }
    }

    private class Output {
        var buf = ByteArray(1 shl 16)
        var size = 0

        fun put(b: Int) {
            if (size == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[size++] = b.toByte()
        }

        fun copy(distance: Int, length: Int) {
            if (distance > size) throw StatementFormatException("Повреждённый сжатый поток")
            for (i in 0 until length) put(buf[size - distance].toInt())
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }

    /** Код Хаффмана: числа кодов каждой длины и символы по порядку. */
    private class Huffman(lengths: IntArray) {
        val counts = IntArray(16)
        val symbols: IntArray

        init {
            for (l in lengths) counts[l]++
            counts[0] = 0
            val offs = IntArray(16)
            for (i in 1 until 16) offs[i] = offs[i - 1] + counts[i - 1]
            symbols = IntArray(lengths.size)
            for (s in lengths.indices) if (lengths[s] != 0) symbols[offs[lengths[s]]++] = s
        }
    }

    private fun decode(r: Reader, h: Huffman): Int {
        var code = 0
        var first = 0
        var index = 0
        for (len in 1 until 16) {
            code = code or r.bits(1)
            val count = h.counts[len]
            if (code - count < first) return h.symbols[index + (code - first)]
            index += count
            first = (first + count) shl 1
            code = code shl 1
        }
        throw StatementFormatException("Повреждённый сжатый поток")
    }

    private fun stored(r: Reader, out: Output) {
        r.alignByte()
        val len = r.byte() or (r.byte() shl 8)
        r.byte(); r.byte() // дополнение длины
        repeat(len) { out.put(r.byte()) }
    }

    private val LEN_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LEN_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DIST_BASE = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769,
        1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
    )
    private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)

    private val FIXED_LIT = Huffman(IntArray(288) { i -> when { i < 144 -> 8; i < 256 -> 9; i < 280 -> 7; else -> 8 } })
    private val FIXED_DIST = Huffman(IntArray(30) { 5 })

    private fun block(r: Reader, out: Output, lit: Huffman, dist: Huffman) {
        while (true) {
            val sym = decode(r, lit)
            when {
                sym < 256 -> out.put(sym)
                sym == 256 -> return
                else -> {
                    val i = sym - 257
                    if (i >= 29) throw StatementFormatException("Повреждённый сжатый поток")
                    val length = LEN_BASE[i] + r.bits(LEN_EXTRA[i])
                    val d = decode(r, dist)
                    if (d >= 30) throw StatementFormatException("Повреждённый сжатый поток")
                    out.copy(DIST_BASE[d] + r.bits(DIST_EXTRA[d]), length)
                }
            }
        }
    }

    private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    private fun dynamic(r: Reader): Pair<Huffman, Huffman> {
        val nlen = r.bits(5) + 257
        val ndist = r.bits(5) + 1
        val ncode = r.bits(4) + 4
        val codeLengths = IntArray(19)
        for (i in 0 until ncode) codeLengths[ORDER[i]] = r.bits(3)
        val codes = Huffman(codeLengths)
        val lengths = IntArray(nlen + ndist)
        var i = 0
        while (i < nlen + ndist) {
            val sym = decode(r, codes)
            when {
                sym < 16 -> lengths[i++] = sym
                else -> {
                    val (value, repeat) = when (sym) {
                        16 -> {
                            if (i == 0) throw StatementFormatException("Повреждённый сжатый поток")
                            lengths[i - 1] to 3 + r.bits(2)
                        }
                        17 -> 0 to 3 + r.bits(3)
                        else -> 0 to 11 + r.bits(7)
                    }
                    repeat(repeat) { if (i < lengths.size) lengths[i++] = value }
                }
            }
        }
        return Huffman(lengths.copyOfRange(0, nlen)) to Huffman(lengths.copyOfRange(nlen, nlen + ndist))
    }
}
