package com.akenory.planovo.core.sync

import kotlinx.datetime.Clock

/**
 * Метка изменения — «гибридные часы» (Hybrid Logical Clock, Kulkarni и др., 2014):
 * время телефона [millis], счётчик [counter] для изменений в одну миллисекунду и номер телефона [node]
 * (ничьих не бывает). Сравнение — по порядку полей.
 *
 * Зачем не просто время телефона: часы на двух телефонах расходятся. Гибридные часы, получив чужое
 * изменение, сдвигаются вперёд за него — поэтому правка, сделанная после того, как телефон увидел
 * чужую, всегда «позже» её, даже если часы этого телефона отстают (шаг 9.2 ТЗ «Planovo для двоих»).
 *
 * Текстом ([encode]) метки сортируются так же, как сравниваются, — для базы и сервера.
 */
data class Hlc(val millis: Long, val counter: Int, val node: Long) : Comparable<Hlc> {
    init {
        require(millis >= 0 && counter in 0..MAX_COUNTER && node >= 0) { "Неверная метка: $millis, $counter, $node" }
    }

    override fun compareTo(other: Hlc): Int = when {
        millis != other.millis -> millis.compareTo(other.millis)
        counter != other.counter -> counter.compareTo(other.counter)
        else -> node.compareTo(other.node)
    }

    /** «000001791787223756-0000-00f3a9…»: 15 цифр миллисекунд, счётчик и телефон в шестнадцатеричном виде. */
    fun encode(): String =
        millis.toString().padStart(15, '0') + "-" + counter.toString(16).padStart(4, '0') + "-" + node.toString(16).padStart(16, '0')

    override fun toString(): String = encode()

    companion object {
        val ZERO = Hlc(0, 0, 0)
        const val MAX_COUNTER = 0xFFFF

        fun parse(text: String): Hlc {
            val parts = text.split('-')
            require(parts.size == 3) { "Неверная метка «$text»" }
            return Hlc(parts[0].toLong(), parts[1].toInt(16), parts[2].toLong(16))
        }
    }
}

/**
 * Гибридные часы одного телефона [node]. [last] — последняя выданная метка: её хранят в базе,
 * чтобы после перезапуска метки продолжали расти. [now] — время телефона в миллисекундах.
 */
class HlcClock(
    val node: Long,
    last: Hlc = Hlc.ZERO,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    init {
        require(node >= 0) { "Номер телефона не может быть отрицательным" }
    }

    var last: Hlc = last
        private set

    /** Метка для своей правки: больше всех прежних. */
    fun tick(): Hlc {
        val pt = now()
        last = if (pt > last.millis) Hlc(pt, 0, node) else next(last.millis, last.counter + 1)
        return last
    }

    /** Пришла чужая правка с меткой [remote]: часы сдвигаются за неё. Возвращает новую свою метку. */
    fun receive(remote: Hlc): Hlc {
        val pt = now()
        val m = maxOf(pt, last.millis, remote.millis)
        val c = when {
            m == last.millis && m == remote.millis -> maxOf(last.counter, remote.counter) + 1
            m == last.millis -> last.counter + 1
            m == remote.millis -> remote.counter + 1
            else -> 0
        }
        last = next(m, c)
        return last
    }

    // Больше 65 535 правок в одну миллисекунду не бывает; если всё же — переходим на следующую.
    private fun next(millis: Long, counter: Int): Hlc =
        if (counter > Hlc.MAX_COUNTER) Hlc(millis + 1, 0, node) else Hlc(millis, counter, node)
}
