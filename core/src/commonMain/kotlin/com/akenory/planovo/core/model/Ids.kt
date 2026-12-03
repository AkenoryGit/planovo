package com.akenory.planovo.core.model

import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlinx.datetime.Clock

/**
 * Номера записей, уникальные между телефонами семьи (шаг 9.1 ТЗ «Planovo для двоих»).
 *
 * 64-битный номер из времени и случайной части — как Snowflake у Twitter и Discord:
 * 41 бит — миллисекунды с 01.01.2025 (хватит до 2094 года), 22 бита — случайное число.
 * Два телефона получат один номер, только если создадут запись в одну и ту же миллисекунду
 * и у обоих выпадет одно из 4 194 304 чисел. На одном телефоне номера только растут:
 * пачка записей за одну миллисекунду получает номера подряд, без повторов.
 *
 * Старые номера 1, 2, 3… остаются как есть: любой новый номер не меньше 2²² (4 194 304),
 * а столько записей в одном бюджете не бывает. Поэтому ни база, ни файл копии не меняются.
 */
fun interface IdSource {
    fun next(): Long
}

/** Номера из часов телефона и случайной части. [now] — миллисекунды Unix-времени. */
class TimeIds(
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val random: Random = Random.Default,
) : IdSource {
    @Volatile
    private var last = 0L

    override fun next(): Long {
        // Часы раньше 2025 года (сбитая дата) — всё равно не меньше 1 мс: номер больше любого старого.
        val ms = (now() - EPOCH_MS).coerceIn(1L, MAX_MS)
        val candidate = (ms shl RANDOM_BITS) or random.nextLong(1L shl RANDOM_BITS)
        val id = if (candidate > last) candidate else last + 1
        last = id
        return id
    }

    companion object {
        /** 01.01.2025 00:00 UTC. */
        const val EPOCH_MS = 1_735_689_600_000L
        const val RANDOM_BITS = 22
        const val MAX_MS = (1L shl 41) - 1

        /** Меньше этого номера — старые номера по порядку (1, 2, 3…), не больше — из [TimeIds]. */
        const val FIRST = 1L shl RANDOM_BITS
    }
}

/** Откуда ядро берёт номера новых записей. Тесты могут поставить предсказуемый источник. */
object Ids {
    var source: IdSource = TimeIds()

    fun next(): Long = source.next()
}
