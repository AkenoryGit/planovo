package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setStatus
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import com.akenory.planovo.core.model.Schedule
import com.akenory.planovo.core.model.SectionKind
import com.akenory.planovo.core.text.Words
import kotlinx.datetime.LocalDate
import kotlin.math.abs

// Сверка выписок с лентой и планом (этап 16.2, доска «Разбор выписки»). Порядок:
// 1) встречные пары между выписками — «между своими» (расходная сторона сначала ищет план: платёж по кредиту);
// 2) возвраты сливаются с покупкой; 3) уже записано (факт: сумма, дата ± 3 дня, каждая трата один раз);
// 4) по плану — отметить «прошло» суммой из банка; 5) «между своими» по словам; 6) вопросы: наличные, переводы
// людям, поступления; 7) остальное — новые траты, статья — по прошлым тратам из выписок (16.3).
// Отпечатков не храним: повторная загрузка той же выписки находит внесённое во «уже записано».

enum class ImportGroup { NEW, PLAN, RECORDED, OWN, QUESTION, MERGED }

/** Почему спрашиваем: наличные (не запоминаем — решение Дмитрия), перевод человеку, поступление не по плану. */
enum class ImportQuestion { CASH, PERSON, INCOME }

/**
 * Строка выписки после сверки. [amount] — сумма к внесению без знака (у покупки — за вычетом возврата [refund]);
 * [merchant] — коротко, для экрана; [key] — по нему запоминаем статью и «мой счёт»; [categoryId] — подсказка;
 * [operation] — найденная в ленте (уже записано или по плану); [pair] — номер встречной строки «между своими».
 */
data class ImportItem(
    val id: Int,
    val statement: Int,
    val line: StatementLine,
    val group: ImportGroup,
    val amount: Money,
    val merchant: String,
    val key: String,
    val question: ImportQuestion? = null,
    val categoryId: Long? = null,
    val operation: Operation? = null,
    val refund: Money = Money.ZERO,
    val pair: Int? = null,
) {
    val isExpense: Boolean get() = line.isExpense
}

/** Ответ человека по строке: внести в статью или не учитывать (не трата, мой счёт). */
sealed interface ImportAnswer {
    data class Spend(val categoryId: Long) : ImportAnswer
    data object Skip : ImportAnswer
}

data class ImportReview(val statements: List<Statement>, val items: List<ImportItem>) {
    fun group(g: ImportGroup): List<ImportItem> = items.filter { it.group == g }
    val newCount: Int get() = items.count { it.group == ImportGroup.NEW }
    val planCount: Int get() = items.count { it.group == ImportGroup.PLAN }
    val recordedCount: Int get() = items.count { it.group == ImportGroup.RECORDED }
    val ownCount: Int get() = items.count { it.group == ImportGroup.OWN }
    val questionCount: Int get() = items.count { it.group == ImportGroup.QUESTION }
    val lineCount: Int get() = statements.sumOf { it.lines.size }
    val allChecked: Boolean get() = statements.all { it.checked }

    /** Что войдёт в правку при этих ответах: новые с выбранной статьёй и отвеченные вопросы. */
    fun toEnter(answers: Map<Int, ImportAnswer>): List<Pair<ImportItem, Long>> = items.mapNotNull { item ->
        when (item.group) {
            ImportGroup.NEW, ImportGroup.QUESTION -> {
                val cat = when (val a = answers[item.id]) {
                    is ImportAnswer.Spend -> a.categoryId
                    ImportAnswer.Skip -> null
                    null -> if (item.group == ImportGroup.NEW) item.categoryId else null
                }
                cat?.let { item to it }
            }
            else -> null
        }
    }

    /** Новые траты без статьи и вопросы без ответа. */
    fun unanswered(answers: Map<Int, ImportAnswer>): List<ImportItem> = items.filter { item ->
        when (item.group) {
            ImportGroup.NEW -> answers[item.id] == null && item.categoryId == null
            ImportGroup.QUESTION -> answers[item.id] == null
            else -> false
        }
    }

    /** Кнопка: «Внести 52 траты и отметить 4». */
    fun buttonText(answers: Map<Int, ImportAnswer>): String {
        val n = toEnter(answers).size
        val m = planCount
        return when {
            n > 0 && m > 0 -> "Внести ${spends(n)} и отметить $m"
            n > 0 -> "Внести ${spends(n)}"
            m > 0 -> "Отметить ${Words.plural(m, "операцию", "операции", "операций").let { "$m $it" }} «прошло»"
            else -> "Готово"
        }
    }

    companion object {
        fun spends(n: Int): String = "$n ${Words.plural(n, "трату", "траты", "трат")}"
    }
}

object Reconcile {
    /** Пометка в заметке разовой операции, внесённой из выписки: по ней — «из выписок» и обучение статьям. */
    const val NOTE_PREFIX = "Из выписки: "

    /**
     * Сверить выписки с бюджетом. [ownKeys] — ключи описаний, которые человек назвал «мой счёт» (хранит телефон);
     * [today] — сегодня (план с датой позже не отмечаем).
     */
    fun review(budget: Budget, statements: List<Statement>, today: LocalDate, ownKeys: Set<String> = emptySet()): ImportReview {
        val flat = statements.flatMapIndexed { s, st -> st.lines.map { s to it } }
        val n = flat.size
        val group = arrayOfNulls<ImportGroup>(n)
        val amount = Array(n) { flat[it].second.amount.abs() }
        val refund = Array(n) { Money.ZERO }
        val pair = arrayOfNulls<Int>(n)
        val matched = arrayOfNulls<Operation>(n)
        val question = arrayOfNulls<ImportQuestion>(n)
        val keys = flat.map { merchantKey(it.second.text) }

        val from = flat.minOfOrNull { it.second.date }?.let { LocalDate.fromEpochDays(it.epochDay - 7) }
        val to = flat.maxOfOrNull { it.second.date }?.let { LocalDate.fromEpochDays(it.epochDay + 7) }
        val ops = if (from == null || to == null) emptyList() else
            Forecast(budget, today, maxOf(to, today)).operations.filter { it.date in from..to && it.categoryId != null }
        val usedOps = HashSet<Operation>()

        fun kindOf(op: Operation): SectionKind? = op.kind
        fun planMatch(i: Int): Operation? {
            val line = flat[i].second
            val kind = if (line.isExpense) SectionKind.EXPENSE else SectionKind.INCOME
            val day = line.date.epochDay
            return ops.asSequence()
                .filter { it !in usedOps && it.status == OpStatus.PLAN && kindOf(it) == kind && it.date <= maxOf(today, line.date) }
                .filter { abs(it.date.epochDay - day) <= 5 }
                .filter { op ->
                    if (kind == SectionKind.EXPENSE) {
                        // Недельные и ежедневные плановые (продукты, автобус) — конверты: их правит человек сам.
                        val rule = if (op.source == OperationSource.RULE) budget.rules.firstOrNull { it.id == op.sourceId } else null
                        val envelope = rule?.schedule is Schedule.Weekly || rule?.schedule == Schedule.Daily
                        !envelope && abs(op.amount.kopecks - amount[i].kopecks) <= 100
                    } else {
                        abs(op.amount.kopecks - amount[i].kopecks) * 5 <= op.amount.kopecks
                    }
                }
                .minByOrNull { abs(it.date.epochDay - day) * 1000L + abs(it.amount.kopecks - amount[i].kopecks) / 100 }
        }

        // 1. Встречные пары между выписками.
        for (i in 0 until n) {
            if (group[i] != null || !flat[i].second.isExpense) continue
            val (si, li) = flat[i]
            val j = (0 until n).firstOrNull { j ->
                group[j] == null && flat[j].first != si && !flat[j].second.isExpense &&
                    flat[j].second.amount.abs() == li.amount.abs() &&
                    abs(flat[j].second.date.epochDay - li.date.epochDay) <= 1
            } ?: continue
            group[j] = ImportGroup.OWN
            pair[i] = j
            pair[j] = i
            val plan = planMatch(i)
            if (plan != null) {
                group[i] = ImportGroup.PLAN
                matched[i] = plan
                usedOps += plan
            } else {
                group[i] = ImportGroup.OWN
            }
        }

        // 2. Возвраты: поступление с тем же описанием после покупки в той же выписке.
        for (j in 0 until n) {
            if (group[j] != null || flat[j].second.isExpense || keys[j].isEmpty()) continue
            val (sj, lj) = flat[j]
            val i = (0 until n).filter { i ->
                group[i] == null && flat[i].first == sj && flat[i].second.isExpense && keys[i] == keys[j] &&
                    flat[i].second.date <= lj.date && amount[i] >= lj.amount
            }.maxByOrNull { flat[it].second.date.epochDay } ?: continue
            amount[i] = amount[i] - lj.amount
            refund[i] = refund[i] + lj.amount
            group[j] = ImportGroup.MERGED
            pair[j] = i
            if (amount[i] == Money.ZERO) group[i] = ImportGroup.MERGED
        }

        // 3. Уже записано: факт той же суммы в пределах трёх дней.
        for (i in 0 until n) {
            if (group[i] != null) continue
            val line = flat[i].second
            val kind = if (line.isExpense) SectionKind.EXPENSE else SectionKind.INCOME
            val op = ops.filter {
                it !in usedOps && it.status == OpStatus.FACT && it.kind == kind && it.amount == amount[i] &&
                    abs(it.date.epochDay - line.date.epochDay) <= 3
            }.minByOrNull { abs(it.date.epochDay - line.date.epochDay) } ?: continue
            group[i] = ImportGroup.RECORDED
            matched[i] = op
            usedOps += op
        }

        // 4. По плану.
        for (i in 0 until n) {
            if (group[i] != null) continue
            val op = planMatch(i) ?: continue
            group[i] = ImportGroup.PLAN
            matched[i] = op
            usedOps += op
        }

        // 5–6. Между своими по словам; вопросы.
        for (i in 0 until n) {
            if (group[i] != null) continue
            val text = flat[i].second.text.lowercase()
            when {
                isOwnTransfer(text) || keys[i] in ownKeys -> group[i] = ImportGroup.OWN
                CASH_WORDS.containsMatchIn(text) -> { group[i] = ImportGroup.QUESTION; question[i] = ImportQuestion.CASH }
                !flat[i].second.isExpense -> { group[i] = ImportGroup.QUESTION; question[i] = ImportQuestion.INCOME }
                isPersonTransfer(text) -> { group[i] = ImportGroup.QUESTION; question[i] = ImportQuestion.PERSON }
                else -> group[i] = ImportGroup.NEW
            }
        }

        val learned = learnedCategories(budget)
        val items = (0 until n).map { i ->
            val (s, line) = flat[i]
            val g = group[i]!!
            val suggest = if (g == ImportGroup.NEW || (g == ImportGroup.QUESTION && question[i] == ImportQuestion.PERSON)) {
                learned[keys[i]]?.takeIf { cat -> budget.categories.any { it.id == cat && !it.archived } }
            } else null
            ImportItem(
                id = i,
                statement = s,
                line = line,
                group = g,
                amount = amount[i],
                merchant = merchant(line.text),
                key = keys[i],
                question = question[i],
                categoryId = suggest,
                operation = matched[i],
                refund = refund[i],
                pair = pair[i],
            )
        }
        return ImportReview(statements, items)
    }

    /**
     * Одна правка (отменяется «Отменить», уходит в журнал семьи): новые траты и отвеченные вопросы — разовыми
     * «по факту» с пометкой [NOTE_PREFIX]; плановые — «прошло» суммой из банка.
     */
    fun change(budget: Budget, review: ImportReview, answers: Map<Int, ImportAnswer>): Change {
        var total = Change()
        for ((item, categoryId) in review.toEnter(answers)) {
            val id = Ids.next()
            total += Change(
                oneOffs = mapOf(
                    id to OneOff(
                        id = id,
                        date = item.line.date,
                        amount = item.amount,
                        categoryId = categoryId,
                        status = OpStatus.FACT,
                        note = NOTE_PREFIX + item.line.text.take(NOTE_LIMIT),
                    ),
                ),
            )
        }
        var b = budget.apply(total)
        for (item in review.group(ImportGroup.PLAN)) {
            val op = item.operation ?: continue
            var c = b.setStatus(op, OpStatus.FACT)
            b = b.apply(c)
            if (item.amount != op.amount) {
                val marked = op.copy(status = OpStatus.FACT)
                val a = b.setAmount(marked, item.amount)
                c += a
                b = b.apply(a)
            }
            total += c
        }
        return total
    }

    /** Статья по ключу описания — из последней по дате разовой траты, внесённой из выписки. */
    fun learnedCategories(budget: Budget): Map<String, Long> =
        budget.oneOffs.asSequence()
            .filter { it.status == OpStatus.FACT && it.note.startsWith(NOTE_PREFIX) }
            .sortedBy { it.date.epochDay }
            .associate { merchantKey(it.note.removePrefix(NOTE_PREFIX)) to it.categoryId }
            .filterKeys { it.isNotEmpty() }

    /** Сколько разовых трат месяца внесено из выписок (для итогов месяца). */
    fun fromStatements(budget: Budget, from: LocalDate, to: LocalDate): Int =
        budget.oneOffs.count { it.status == OpStatus.FACT && it.date in from..to && it.note.startsWith(NOTE_PREFIX) }

    /** Ключ описания: строчные буквы, без цифр, номеров карт и служебных слов; первые три слова. */
    fun merchantKey(text: String): String {
        val lower = text.lowercase().replace('ё', 'е')
        val words = lower.replace(Regex("[^a-zа-я0-9]+"), " ").split(' ').filter { it.isNotEmpty() }
        // Перевод человеку различаем по хвосту телефона и имени — цифры здесь важны.
        if (saysPerson(lower)) {
            return words.filter { it !in STOP_WORDS && it !in TRANSFER_WORDS }.joinToString(" ")
        }
        // Одно имя без телефона: «Сергей К.» и «Перевод Сергей К.» — один человек, «Сергей В.» — другой.
        personName(lower)?.let { return it.replace(Regex("[^а-я]+"), " ").trim() }
        val key = words.filter { w -> w.length > 1 && w.none { it.isDigit() } && w !in STOP_WORDS }.take(3)
        // «Внутренний перевод на договор 5012345678»: без номера все, кому переводили, стали бы одним человеком.
        val number = if ("перевод" in lower) words.filter { w -> w.length >= 10 && w.all { it.isDigit() } } else emptyList()
        return (key + number).joinToString(" ")
    }

    /** Описание для экрана: без служебных слов в начале и без хвоста из номеров. */
    fun merchant(text: String): String {
        var t = text.trim()
        PREFIXES.forEach { p -> t = t.replace(p, "") }
        t = t.replace(Regex("\\b(MCC|МСС)\\s*:?\\s*\\d{4}\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\*{2,}\\d{4}|•+\\s?\\d{2,4}|\\b\\d{6,}\\b"), "")
            .replace(Regex("\\s+"), " ").trim(' ', ',', '.', ';', '-')
        return (t.ifEmpty { text.trim() }).take(60)
    }

    /** Банк сам пишет, что деньги остались у хозяина: «перевод между своими счетами». */
    fun isOwnTransfer(text: String): Boolean = OWN_WORDS.containsMatchIn(text.lowercase())

    /** Перевод человеку: «перевод клиенту», телефон получателя или имя с буквой фамилии — «Сергей К.». */
    fun isPersonTransfer(text: String): Boolean = text.lowercase().let { saysPerson(it) || personName(it) != null }

    private fun saysPerson(lower: String): Boolean =
        PERSON_WORDS.containsMatchIn(lower) || (lower.contains("перевод") && PHONE.containsMatchIn(lower))

    private fun personName(lower: String): String? = (NAMED_TRANSFER.find(lower) ?: ONLY_NAME.find(lower))?.groupValues?.get(1)

    private const val NOTE_LIMIT = 120

    private val OWN_WORDS = Regex(
        "между (своими|собственными) счетами|собственных счетов|своих счетов|на свой счет|на свой счёт|" +
            "перевод себе|себе в |между счетами|со своего счета|со своего счёта|пополнение (накопительного|вклада)",
    )
    private val CASH_WORDS = Regex("снятие наличн|выдача наличн|наличные в банкомате|\\batm\\b|банкомат")
    private val PERSON_WORDS = Regex("перевод (клиенту|по номеру|по сбп|через сбп|для )|сбп.*перевод|перевод.*сбп|перевод с карты на карту")
    private const val NAME = "(?:[а-яё-]{2,}\\s+){1,2}[а-яё]\\."
    private val NAMED_TRANSFER = Regex("перевод[:,.]?\\s+(?:от\\s+)?($NAME|[а-яё]\\.\\s*[а-яё-]{2,})")
    // Имя без слова «перевод» — только если в описании больше ничего нет.
    private val ONLY_NAME = Regex("^\\s*($NAME)\\s*$")
    private val PHONE = Regex("\\+?7[\\s(]*9\\d\\d|\\*{2,}|•{2,}")
    private val PREFIXES = listOf(
        Regex("^(Оплата товаров и услуг|Оплата услуг|Покупка|Операция по карте|Безналичная оплата|Retail|Оплата)\\s*[.:,-]?\\s*", RegexOption.IGNORE_CASE),
    )
    private val TRANSFER_WORDS = setOf(
        "перевод", "клиенту", "номеру", "телефона", "сбп", "через", "для", "карты", "карту", "с", "банк", "банка",
    )
    private val STOP_WORDS = setOf(
        "оплата", "товаров", "услуг", "покупка", "операция", "по", "карте", "карта", "безналичная", "retail", "rus",
        "russia", "moscow", "москва", "мск", "mcc", "мсс", "и", "в", "на", "за", "от", "ооо", "ип", "ао", "пао",
        "card", "pos", "payment", "возврат", "отмена", "refund", "товара", "покупки", "операции",
    )
}
