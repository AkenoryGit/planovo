package com.akenory.planovo.core.io

import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.EditKey
import com.akenory.planovo.core.model.Cushion
import kotlinx.datetime.LocalDate
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Правка ([Change]) текстом JSON — для журнала изменений и обмена между телефонами (шаг 9.2).
 * Записи — в том же виде, что в файле Planovo; для каждого вида — что поставить и что убрать.
 * У текста есть версия [VERSION]: правку из более новой версии приложение не применяет, а просит обновиться.
 * Версия 2 (0.12) — правка с долгами или подушкой «Целей»; остальные правки по-прежнему версии 1, чтобы
 * телефон с прежней версией приложения продолжал обмен, пока «Цели» не трогают.
 * Версия 3 (этап 15б + 17) — правка с движениями подушки, рангом или договором кредита.
 */
object ChangeCodec {
    /** Самая новая версия, которую это приложение читает. */
    const val VERSION = 3

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun encode(change: Change): String = json.encodeToString(ChangeDto.serializer(), change.toDto())

    /** Ошибки — [PlanovoFileException] с понятным текстом. */
    fun decode(text: String): Change {
        val dto = try {
            json.decodeFromString(ChangeDto.serializer(), text)
        } catch (e: SerializationException) {
            throw PlanovoFileException("Правка повреждена: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw PlanovoFileException("Правка повреждена: ${e.message}", e)
        }
        if (dto.v > VERSION) throw PlanovoFileException("Правка из более новой версии Planovo (${dto.v}) — обновите приложение")
        return try {
            dto.toChange()
        } catch (e: PlanovoFileException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw PlanovoFileException("Ошибка в правке: ${e.message}", e)
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class ChangeDto(
    @EncodeDefault val v: Int = 1,
    val sections: List<SectionDto> = emptyList(),
    val sectionsRemoved: List<Long> = emptyList(),
    val categories: List<CategoryDto> = emptyList(),
    val categoriesRemoved: List<Long> = emptyList(),
    val rules: List<RuleDto> = emptyList(),
    val rulesRemoved: List<Long> = emptyList(),
    val edits: List<EditDto> = emptyList(),
    val editsRemoved: List<EditKeyDto> = emptyList(),
    val operations: List<OperationDto> = emptyList(),
    val operationsRemoved: List<Long> = emptyList(),
    val purchases: List<PurchaseDto> = emptyList(),
    val purchasesRemoved: List<Long> = emptyList(),
    val adjustments: List<AdjustmentDto> = emptyList(),
    val adjustmentsRemoved: List<Long> = emptyList(),
    val earners: List<EarnerDto> = emptyList(),
    val earnersRemoved: List<Long> = emptyList(),
    val calendar: List<CalendarDayDto> = emptyList(),
    val calendarRemoved: List<String> = emptyList(),
    val account: AccountDto? = null,
    val settings: SettingsDto? = null,
    val debts: List<DebtDto> = emptyList(),
    val debtsRemoved: List<Long> = emptyList(),
    val cushion: CushionDto? = null,
    val cushionMoves: List<CushionMoveDto> = emptyList(),
    val cushionMovesRemoved: List<Long> = emptyList(),
    val path: PathDto? = null,
)

@Serializable
internal data class EditKeyDto(val rule: Long, val date: String)

private fun <K, V : Any, D> Map<K, V?>.puts(toDto: (V) -> D): List<D> = values.mapNotNull { it?.let(toDto) }

private fun <K, V> Map<K, V?>.removed(): List<K> = filterValues { it == null }.keys.toList()

private fun Change.toDto() = ChangeDto(
    v = when {
        cushionMoves.isNotEmpty() || path != null || debts.values.any { it?.usesV3() == true } -> 3
        debts.isNotEmpty() || (cushion != null && cushion != Cushion()) -> 2
        else -> 1
    },
    sections = sections.puts { it.toDto() },
    sectionsRemoved = sections.removed(),
    categories = categories.puts { it.toDto() },
    categoriesRemoved = categories.removed(),
    rules = rules.puts { it.toDto() },
    rulesRemoved = rules.removed(),
    edits = edits.puts { it.toDto() },
    editsRemoved = edits.removed().map { EditKeyDto(it.ruleId, it.originalDate.toString()) },
    operations = oneOffs.puts { it.toDto() },
    operationsRemoved = oneOffs.removed(),
    purchases = purchases.puts { it.toDto() },
    purchasesRemoved = purchases.removed(),
    adjustments = adjustments.puts { it.toDto() },
    adjustmentsRemoved = adjustments.removed(),
    earners = earners.puts { it.toDto() },
    earnersRemoved = earners.removed(),
    calendar = calendar.puts { it.toDto() },
    calendarRemoved = calendar.removed().map { it.toString() },
    account = account?.toDto(),
    settings = settings?.toDto(),
    debts = debts.puts { it.toDto() },
    debtsRemoved = debts.removed(),
    cushion = cushion?.toDto(),
    cushionMoves = cushionMoves.puts { it.toDto() },
    cushionMovesRemoved = cushionMoves.removed(),
    path = path?.toDto(),
)

/** Сначала то, что ставится (в прежнем порядке), потом то, что убирается. */
private fun <K, V, D> entries(puts: List<D>, removed: List<K>, model: (D) -> V, key: (V) -> K): Map<K, V?> {
    val map = LinkedHashMap<K, V?>()
    for (d in puts) {
        val v = model(d)
        map[key(v)] = v
    }
    for (k in removed) map[k] = null
    return map
}

private fun day(text: String): LocalDate = try {
    LocalDate.parse(text)
} catch (e: IllegalArgumentException) {
    throw PlanovoFileException("Правка: неверная дата «$text»", e)
}

private fun ChangeDto.toChange() = Change(
    rules = entries(rules, rulesRemoved, { it.toModel() }) { it.id },
    edits = entries(edits, editsRemoved.map { EditKey(it.rule, day(it.date)) }, { it.toModel() }) { EditKey(it.ruleId, it.originalDate) },
    oneOffs = entries(operations, operationsRemoved, { it.toModel() }) { it.id },
    sections = entries(sections, sectionsRemoved, { it.toModel() }) { it.id },
    categories = entries(categories, categoriesRemoved, { it.toModel() }) { it.id },
    purchases = entries(purchases, purchasesRemoved, { it.toModel() }) { it.id },
    adjustments = entries(adjustments, adjustmentsRemoved, { it.toModel() }) { it.id },
    account = account?.toModel(),
    settings = settings?.toModel(),
    earners = entries(earners, earnersRemoved, { it.toModel() }) { it.id },
    calendar = entries(calendar, calendarRemoved.map(::day), { it.toModel() }) { it.date },
    debts = entries(debts, debtsRemoved, { it.toModel() }) { it.id },
    cushion = cushion?.toModel(),
    cushionMoves = entries(cushionMoves, cushionMovesRemoved, { it.toModel() }) { it.id },
    path = path?.toModel(),
)
