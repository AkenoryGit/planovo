package com.akenory.planovo.sync

import com.akenory.planovo.core.wire.Wire
import com.akenory.planovo.ui.more.People
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.concurrent.Volatile

/**
 * Имена участников семьи и свои номера (шаг 11.3) — файл без копии в облако. Помним и тех, кто уже вышел
 * из семьи, и себя после выхода и удаления аккаунта: в «Истории изменений» их правки остаются подписанными.
 * [file] = null — только в памяти (тесты).
 */
class PeopleStore(private val file: TextFile?) {
    @Volatile
    private var cached: People? = null

    @JvmSynchronized
    fun load(): People {
        cached?.let { return it }
        val read = file?.read()?.let { text ->
            runCatching {
                val o = Wire.json.parseToJsonElement(text).jsonObject
                People(
                    names = o["names"]?.jsonObject.orEmpty().mapNotNull { (k, v) -> k.toLongOrNull()?.let { it to v.jsonPrimitive.content } }.toMap(),
                    me = o["me"]?.jsonArray.orEmpty().map { it.jsonPrimitive.long }.toSet(),
                )
            }.getOrNull()
        } ?: People()
        cached = read
        return read
    }

    /** Добавить имена [names] и свои номера [me]; что знали раньше — остаётся. */
    @JvmSynchronized
    fun remember(names: Map<Long, String> = emptyMap(), me: Set<Long> = emptySet()): People {
        val old = load()
        val now = People(old.names + names.filterValues { it.isNotBlank() }, old.me + me)
        if (now == old) return old
        cached = now
        file?.let { f ->
            val json = buildJsonObject {
                put("names", JsonObject(now.names.entries.associate { (k, v) -> k.toString() to JsonPrimitive(v) }))
                put("me", JsonArray(now.me.sorted().map { JsonPrimitive(it) }))
            }
            runCatching { f.write(json.toString()) }
        }
        return now
    }
}

/**
 * Журнал обменов для «Сообщить о проблеме» (ТЗ «для двоих», раздел «Качество»): что отдали, что получили,
 * какие ошибки — без сумм, записей и токенов. Последние [keep] строк, файл без копии в облако.
 */
class SyncLog(
    private val file: TextFile?,
    private val keep: Int = 300,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val memory = ArrayDeque<String>()

    @JvmSynchronized
    fun add(text: String) {
        val t = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault())
        val line = "${t.year.toString().padStart(4, '0')}-${two(t.monthNumber)}-${two(t.dayOfMonth)} " +
            "${two(t.hour)}:${two(t.minute)}:${two(t.second)} ${text.replace('\n', ' ')}"
        val f = file ?: run {
            memory.addLast(line)
            while (memory.size > keep) memory.removeFirst()
            return
        }
        runCatching {
            f.append(line + "\n")
            // Обрезаем редко: когда строк набралось в полтора раза больше нужного.
            if (f.size() > keep * 200L) {
                val lines = f.read().orEmpty().lines().filter { it.isNotEmpty() }
                if (lines.size > keep * 3 / 2) f.write(lines.takeLast(keep).joinToString("\n", postfix = "\n"))
            }
        }
    }

    @JvmSynchronized
    fun lines(): List<String> {
        val f = file ?: return memory.toList()
        return runCatching { f.read().orEmpty().lines().filter { it.isNotEmpty() }.takeLast(keep) }.getOrDefault(emptyList())
    }

    private fun two(v: Int) = v.toString().padStart(2, '0')
}
