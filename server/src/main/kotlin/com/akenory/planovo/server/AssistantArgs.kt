package com.akenory.planovo.server

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Category
import com.akenory.planovo.core.model.SectionKind
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.math.BigDecimal

/** Поля команды помощника. [where] — где искать ошибку: «rows[12]: » у вложенных. */
class Args(val json: JsonObject, private val where: String = "") {
    fun fail(message: String): Nothing = refuse(where + message)

    fun has(name: String): Boolean = json[name].let { it != null && it !is JsonNull }

    private fun plain(name: String): JsonPrimitive? = if (!has(name)) null else json[name] as? JsonPrimitive ?: fail("«$name» — одно значение, а не список")

    fun text(name: String, limit: Int = 500): String? = plain(name)?.content?.trim()?.ifEmpty { null }
        ?.also { if (it.length > limit) fail("«$name» длиннее $limit знаков") }

    fun need(name: String, limit: Int = 500): String = text(name, limit) ?: fail("не хватает «$name»")

    fun int(name: String): Int? = plain(name)?.let { it.intOrNull ?: fail("«$name» — целое число") }

    fun id(name: String): Long? = text(name)?.let { it.toLongOrNull() ?: fail("«$name» — номер из ответа") }

    fun flag(name: String): Boolean = flagOrNull(name) ?: false

    fun flagOrNull(name: String): Boolean? = plain(name)?.let { it.booleanOrNull ?: fail("«$name» — true или false") }

    /** Сумма в рублях, копеек — не больше двух знаков. */
    fun money(name: String): Money? = plain(name)?.let { Money.parse(it.content) ?: fail("«$name» — сумма в рублях, например 1250.40") }
        ?.also { if (it.abs() > LIMIT) fail("«$name» — слишком большая сумма") }

    fun needMoney(name: String): Money = money(name) ?: fail("не хватает «$name»")

    /** Сумма операции: больше нуля, доход это или расход — решает статья. */
    fun amount(name: String = "amount"): Money? = money(name)?.also { if (it <= Money.ZERO) fail("«$name» — больше нуля: доход это или расход, решает статья") }

    fun needAmount(name: String = "amount"): Money = amount(name) ?: fail("не хватает «$name»")

    fun date(name: String): LocalDate? = text(name)?.let { parseDate(it) ?: fail("«$name» — дата ГГГГ-ММ-ДД") }

    fun needDate(name: String): LocalDate = date(name) ?: fail("не хватает «$name»")

    fun <T> choice(name: String, values: Map<String, T>): T? = text(name)?.let { values[it] ?: fail("«$name» — одно из: ${values.keys.joinToString()}") }

    fun texts(name: String): List<String> = array(name).map { (it as? JsonPrimitive)?.content?.trim() ?: fail("«$name» — список строк") }

    fun objects(name: String, limit: Int): List<Args> {
        val items = array(name)
        if (items.size > limit) fail("«$name»: не больше $limit за раз, пришлите частями")
        return items.mapIndexed { i, item -> Args(item as? JsonObject ?: fail("«$name» — список объектов"), "$name[${i + 1}]: ") }
    }

    private fun array(name: String): JsonArray = if (!has(name)) JsonArray(emptyList()) else json[name] as? JsonArray ?: fail("«$name» — список")

    companion object {
        private val LIMIT = Money.rub(1_000_000_000)
        private val YEARS = 2000..2100

        private fun parseDate(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()?.takeIf { it.year in YEARS }
    }
}

/** Описание полей команды (JSON Schema). Незнакомое поле — отказ: иначе опечатка молча меняла бы не то. */
class Schema {
    private val fields = LinkedHashMap<String, JsonElement>()
    private val nested = HashMap<String, Schema>()
    private val required = mutableListOf<String>()

    private fun field(name: String, type: String, about: String, need: Boolean, more: JsonObjectBuilder.() -> Unit = {}) {
        fields[name] = buildJsonObject {
            put("type", type)
            put("description", about)
            more()
        }
        if (need) required += name
    }

    fun text(name: String, about: String, need: Boolean = false) = field(name, "string", about, need)
    fun date(name: String, about: String, need: Boolean = false) = field(name, "string", "$about, ГГГГ-ММ-ДД", need)
    fun money(name: String, about: String, need: Boolean = false) = field(name, "number", "$about, рубли", need)
    fun int(name: String, about: String, need: Boolean = false) = field(name, "integer", about, need)
    fun flag(name: String, about: String, need: Boolean = false) = field(name, "boolean", about, need)
    fun choice(name: String, about: String, values: Collection<String>, need: Boolean = false) =
        field(name, "string", about, need) { putJsonArray("enum") { values.forEach { add(it) } } }

    fun texts(name: String, about: String, values: Collection<String> = emptyList()) = field(name, "array", about, false) {
        putJsonObject("items") {
            put("type", "string")
            if (values.isNotEmpty()) putJsonArray("enum") { values.forEach { add(it) } }
        }
    }

    fun objects(name: String, about: String, need: Boolean = false, item: Schema.() -> Unit) {
        val schema = Schema().apply(item)
        nested[name] = schema
        field(name, "array", about, need) { put("items", schema.json()) }
    }

    fun json(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(fields))
        putJsonArray("required") { required.forEach { add(it) } }
        put("additionalProperties", false)
    }

    fun check(json: JsonObject, where: String = "") {
        (json.keys - fields.keys).firstOrNull()?.let { refuse("${where}поля «$it» нет. Есть: ${fields.keys.joinToString().ifEmpty { "ни одного" }}") }
        for ((name, schema) in nested) (json[name] as? JsonArray)?.forEachIndexed { i, item -> (item as? JsonObject)?.let { schema.check(it, "$where$name[${i + 1}]: ") } }
    }
}

/** Статьи по номеру или названию: «Продукты», «Машина / Бензин», «Повседневные / Продукты». */
class CategoryIndex(private val budget: Budget) {
    private val byId = budget.categories.associateBy { it.id }
    private val sections = budget.sections.associate { it.id to it.name }

    /** «Статья / Подкатегория». */
    fun path(id: Long): String {
        val c = byId[id] ?: return "нет статьи"
        return c.parentId?.let { byId[it] }?.let { "${it.name} / ${c.name}" } ?: c.name
    }

    private fun full(c: Category) = "${sections[c.sectionId]} / ${path(c.id)}"

    /** Подходящие действующие статьи; пусто — такой нет. */
    fun find(text: String, kind: SectionKind? = null): List<Category> {
        text.toLongOrNull()?.let { id -> byId[id]?.let { return listOf(it) } }
        val parts = text.split('/').map(::norm).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()
        val found = budget.categories.filter { c -> !c.archived && (kind == null || budget.kindOf(c.id) == kind) && fits(c, parts) }
        // «Машина» — и статья, и подкатегория где-то ещё: простое название — сама статья.
        return found.filter { it.parentId == null }.takeIf { parts.size == 1 && it.isNotEmpty() } ?: found
    }

    /** Последняя часть — название статьи, прежние — её раздел и статья выше. */
    private fun fits(c: Category, parts: List<String>): Boolean {
        val names = listOfNotNull(sections[c.sectionId], c.parentId?.let { byId[it]?.name }).map(::norm)
        val above = parts.dropLast(1)
        return norm(c.name) == parts.last() && (above.isEmpty() || above == names || above == names.takeLast(1) || above == names.take(1))
    }

    fun one(text: String, kind: SectionKind? = null): Long {
        val found = find(text, kind).ifEmpty { find(text) }
        return when (found.size) {
            1 -> found[0].id
            0 -> refuse("Статьи «$text» нет.${like(text)} Все статьи: get_categories; новая: add_category")
            else -> refuse("Статей «$text» несколько: ${found.joinToString { "${it.id} — ${full(it)}" }}. Укажите id")
        }
    }

    private fun like(text: String): String {
        val word = norm(text.substringAfterLast('/')).take(4)
        if (word.length < 3) return ""
        val found = budget.categories.filter { c -> !c.archived && norm(c.name).split(' ').any { it.startsWith(word) } }.take(5)
        return if (found.isEmpty()) "" else " Похожие: ${found.joinToString { path(it.id) }}."
    }

    private fun norm(text: String) = text.lowercase().replace('ё', 'е').replace(Regex("[^a-zа-я0-9%]+"), " ").trim()
}

val WEEKDAYS: Map<String, DayOfWeek> = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс").zip(DayOfWeek.entries).toMap()

/** Сумма числом: 1250 или 1250.40. */
fun rub(m: Money): JsonPrimitive = JsonPrimitive(number(m))

private fun number(m: Money): Number = if (m.kopecks % 100 == 0L) m.kopecks / 100 else BigDecimal.valueOf(m.kopecks, 2)

/** То же внутри строки. */
fun plain(m: Money): String = number(m).toString()

fun kindName(kind: SectionKind?): String = if (kind == SectionKind.INCOME) "income" else "expense"
