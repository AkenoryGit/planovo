package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import com.akenory.planovo.core.calc.Operation
import com.akenory.planovo.core.calc.OperationSource
import com.akenory.planovo.core.edit.Change
import com.akenory.planovo.core.edit.FORGOTTEN
import com.akenory.planovo.core.edit.apply
import com.akenory.planovo.core.edit.closeRest
import com.akenory.planovo.core.edit.forgottenCategory
import com.akenory.planovo.core.edit.markPaid
import com.akenory.planovo.core.edit.setAmount
import com.akenory.planovo.core.edit.setNote
import com.akenory.planovo.core.epochDay
import com.akenory.planovo.core.model.Budget
import com.akenory.planovo.core.model.Ids
import com.akenory.planovo.core.model.OneOff
import com.akenory.planovo.core.model.OpStatus
import kotlinx.datetime.LocalDate

// Сверка выписок с лентой и планом (этап 16.2, доска «Разбор выписки»; план и бюджеты — этап 25). Порядок:
// 0) одна операция в двух выписках — один раз ([Repeats.kt]);
// 1) встречные пары между выписками — «между своими»; 2) возвраты сливаются с покупкой; 3) уже записано (сумма в
// пределах рубля, дата ± 3 дня, каждая трата один раз); 4) по плану на ту же сумму — а если совпала только круглая
// сумма, спросить; 5) «между своими» по словам; 6) вопросы: наличные, переводы людям, поступления; 7) остальное —
// по статье: платёж той же статьи рядом получит сумму и день из банка, покупка возьмётся из бюджета периода.
// Статьи — по прошлым выпискам (16.3) и по тому, что уже записано рукой.
// Отпечатков не храним: повторная загрузка той же выписки находит внесённое во «уже записано».

object Reconcile {
    /** Пометка в заметке операции, внесённой или уточнённой из выписки: по ней — «из выписок» и обучение статьям. */
    const val NOTE_PREFIX = "Из выписки: "

    /**
     * Сверить выписки с бюджетом. [ownKeys] — ключи описаний, которые человек назвал «мой счёт» (хранит телефон);
     * [days] — дни, за которые выписки полные: по умолчанию — от первой до последней строки каждой, у уведомлений банка
     * таких дней нет; [memory] — что известно о строках заранее; [repeats] — строки, которые есть и в другой выписке.
     */
    fun review(
        budget: Budget,
        statements: List<Statement>,
        today: LocalDate,
        ownKeys: Set<String> = emptySet(),
        days: List<ClosedRange<LocalDate>> = fullDays(statements),
        memory: StatementMemory = StatementMemory(),
        repeats: Map<Int, Int> = repeatedLines(statements),
    ): ImportReview = StatementMatcher(budget, statements, today, ownKeys, days, memory, repeats).review()

    private fun fullDays(statements: List<Statement>): List<ClosedRange<LocalDate>> =
        statements.filter { it.name != BankNotice.NAME && it.lines.isNotEmpty() }.map { st -> st.lines.minOf { it.date }..st.lines.maxOf { it.date } }

    /**
     * Одна правка (отменяется «Отменить», уходит в журнал семьи): новые траты — разовыми «по факту» с пометкой
     * [NOTE_PREFIX]; плановые — «прошло» днём и суммой из банка. Покупки сами уменьшают бюджет своего периода; если
     * период в выписке целиком, [closeRest] закрывает остальное: не потратили.
     */
    fun change(budget: Budget, review: ImportReview, answers: Map<Int, ImportAnswer>, closeRest: Boolean = true): Change {
        var b = budget
        var total = Change()
        fun add(c: Change) {
            total += c
            b = b.apply(c)
        }
        val outcomes = review.outcomes(answers)
        val forgotten = if (outcomes.values.none { it == ImportOutcome.Forgotten }) null else b.forgottenCategory().also { add(it.change) }.categoryId
        for (item in review.items) {
            val categoryId = when (val outcome = outcomes.getValue(item.id)) {
                is ImportOutcome.Enter -> outcome.categoryId
                ImportOutcome.Forgotten -> forgotten!!
                is ImportOutcome.Mark -> {
                    add(b.confirm(outcome.operation, item.line.date, item.amount, item.bankNote))
                    null
                }
                is ImportOutcome.Ask, is ImportOutcome.Aside -> null
            } ?: continue
            val id = Ids.next()
            add(Change(oneOffs = mapOf(id to OneOff(id, item.line.date, item.amount, categoryId, OpStatus.FACT, note = item.bankNote))))
        }
        for (use in review.budgets(answers)) add(b.settle(use, close = use.covered && closeRest))
        return total
    }

    /**
     * Бюджет периода после покупок выписки. Отмеченный «как в плане» уступает им место: внутри отметки остаётся остальное,
     * иначе неделя посчиталась бы дважды. [close] — остальное не потратили.
     */
    fun Budget.settle(use: BudgetUse, close: Boolean): Change {
        val op = use.operation
        return when {
            op.status == OpStatus.FACT -> setAmount(op, if (close) Money.ZERO else use.left)
            close && use.left > Money.ZERO -> closeRest(op.envelope!!.let { op.copy(envelope = it.copy(spent = it.spent + use.entered)) })
            else -> Change()
        }
    }

    /** Платёж подтверждён банком: день и сумма — из выписки, описание [note] — в заметку, по нему потом узнаём статью. */
    fun Budget.confirm(op: Operation, day: LocalDate, amount: Money, note: String): Change {
        // Записано рукой: день покупки человек помнит лучше банка — меняем только сумму.
        if (op.source == OperationSource.ONE_OFF && op.status == OpStatus.FACT) {
            val sum = setAmount(op, amount)
            return sum + apply(sum).setNote(op, listOf(op.note.trim(), note).filter { it.isNotEmpty() }.joinToString("; "))
        }
        return markPaid(op, day, amount, note)
    }

    /** Заметка операции из выписки: пометка и описание, как у банка. */
    fun bankNote(text: String): String = NOTE_PREFIX + text.take(NOTE_LIMIT)

    private val ImportItem.bankNote: String get() = bankNote(line.text)

    /**
     * Статья по ключу описания — из последней по дате операции, внесённой или подтверждённой выпиской. «Не помню, на
     * что» — не ответ на будущее: в следующий раз спросим снова.
     */
    fun learnedCategories(budget: Budget): Map<String, Long> {
        val rules = budget.rules.associateBy { it.id }
        val spent = budget.oneOffs.asSequence().filter { it.status == OpStatus.FACT }.map { Triple(it.date, it.note, it.categoryId) }
        val paid = budget.edits.asSequence().filter { it.status == OpStatus.FACT }
            .mapNotNull { e -> rules[e.ruleId]?.let { Triple(e.newDate ?: e.originalDate, e.note.orEmpty(), it.categoryId) } }
        val forgotten = budget.categories.filter { it.name.equals(FORGOTTEN, ignoreCase = true) }.mapTo(HashSet()) { it.id }
        return (spent + paid)
            .filter { (_, note, category) -> NOTE_PREFIX in note && category !in forgotten }
            .sortedBy { (date) -> date.epochDay }
            .associate { (_, note, category) -> merchantKey(note.substringAfterLast(NOTE_PREFIX)) to category }
            .filterKeys { it.isNotEmpty() }
    }

    /** Сколько разовых трат месяца внесено из выписок (для итогов месяца). */
    fun fromStatements(budget: Budget, from: LocalDate, to: LocalDate): Int =
        budget.oneOffs.count { it.status == OpStatus.FACT && it.date in from..to && it.note.startsWith(NOTE_PREFIX) }

    /** Снятие наличных. */
    fun isCash(text: String): Boolean = CASH_WORDS.containsMatchIn(text.lowercase())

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

    /** Перевод вообще: человеку, на другую карту, по договору. Кому и за что — знает только хозяин. Комиссия — не перевод. */
    fun isTransfer(text: String): Boolean = isPersonTransfer(text) || TRANSFER.containsMatchIn(text) && !FEE.containsMatchIn(text)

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
    private val TRANSFER = Regex("перевод|perevod|p2p|c2c|card2card", RegexOption.IGNORE_CASE)
    private val FEE = Regex("комисси|komissi|\\bfee\\b", RegexOption.IGNORE_CASE)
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
