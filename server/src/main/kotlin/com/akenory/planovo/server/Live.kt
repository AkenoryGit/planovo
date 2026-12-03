package com.akenory.planovo.server

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * «Есть новое» для открытых приложений (WebSocket): по каждой семье — номер последнего изменения.
 * Подписчики получают только последний номер: пришло десять изменений подряд — телефон один раз
 * заберёт всё с того места, где остановился. Сервер один, поэтому хватает памяти процесса.
 *
 * Порядок при подписке: сначала [subscribe], потом прочитать номер из базы и передать в [published] —
 * тогда изменение, записанное между этими шагами, не потеряется.
 */
class Live {
    private val heads = ConcurrentHashMap<Long, MutableStateFlow<Long>>()

    /** Номера семьи [family]. */
    fun subscribe(family: Long): StateFlow<Long> = heads.computeIfAbsent(family) { MutableStateFlow(0L) }

    /** В журнал семьи [family] записаны изменения до номера [head]. */
    fun published(family: Long, head: Long) {
        heads[family]?.update { maxOf(it, head) }
    }
}
