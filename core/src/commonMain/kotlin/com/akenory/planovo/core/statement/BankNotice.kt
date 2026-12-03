package com.akenory.planovo.core.statement

import com.akenory.planovo.core.Money
import kotlinx.datetime.LocalDate

// Траты из уведомлений банков (этап 19, Android): тот же подход, что у выписок, — без шаблонов под банки.
// Из уведомления берём только сумму, приход или расход и описание; текст уведомления не храним.

/** Разбор текста уведомления банка. */
object BankNotice {
    /** Имя «выписки» из уведомлений в разборе. */
    const val NAME = "Уведомления банков"

    /** Сумма с рублём: «1 234,50 ₽», «350 р.», «350.00 RUB», «-1 200 руб». */
    private val RUB = Regex(
        "(?<![\\d.,])([+\\-−]?)\\s?(\\d{1,3}(?:[ \u00a0\u202f]\\d{3})+|\\d+)(?:[.,](\\d{1,2}))?\\s?(₽|RUB|RUR|руб(?:л[а-яё]*)?\\.?|р\\.)(?![а-яёa-z])",
        RegexOption.IGNORE_CASE,
    )

    /** Хвосты с балансом — их суммы не трата. */
    private val BALANCE = Regex("(баланс|доступно|остаток|осталось|лимит)[^\\d]{0,20}[\\d\\s\u00a0\u202f.,]+\\s?(₽|RUB|RUR|руб\\.?|р\\.)?", RegexOption.IGNORE_CASE)

    /** Не трата: коды, отказы, реклама, напоминания. */
    private val NOT_SPEND = Regex(
        "(код|пароль|никому не сообщайте|отклон|недостаточно средств|отказ|не прошл|предлагаем|одобрен|выгодн|кешбэк до|скидк|напоминаем|задолженност|к оплате|ожидается)",
        RegexOption.IGNORE_CASE,
    )

    /** Приход: зачисление, пополнение, перевод от. */
    private val INCOME = Regex("(зачисл|поступ|пополнен|перевод от|получен|возврат|входящий)", RegexOption.IGNORE_CASE)

    /** Служебные слова в описании. */
    private const val L = "(?<![а-яёa-z0-9])"
    private const val R = "(?![а-яёa-z0-9])"
    private val NOISE = Regex(
        "$L(покупка|оплата|списание|платёж|платеж|операция|успешно|карта|карты|картой|счёт|счет|мир|visa|mastercard)$R" +
            "|[*•]+\\s?\\d{2,4}|$L\\d{2}:\\d{2}$R|$L\\d{2}\\.\\d{2}(\\.\\d{2,4})?$R",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Трата из уведомления: [title] и [text] — заголовок и текст, [day] — когда пришло. null — не трата
     * (нет суммы в рублях, код, отказ, реклама). Сумма со знаком: минус — расход.
     */
    fun parse(title: String, text: String, day: LocalDate): StatementLine? {
        val all = "$title. $text".replace('\n', ' ')
        if (NOT_SPEND.containsMatchIn(all)) return null
        val body = BALANCE.replace(all, " ")
        val m = RUB.find(body) ?: return null
        val whole = m.groupValues[2].filter { it.isDigit() }
        if (whole.isEmpty() || whole.length > 9) return null
        val kopecks = whole.toLong() * 100 + (m.groupValues[3].padEnd(2, '0').ifEmpty { "00" }).toLong()
        if (kopecks <= 0) return null
        val income = m.groupValues[1] == "+" || (m.groupValues[1].isEmpty() && INCOME.containsMatchIn(all))
        val described = describe(body.removeRange(m.range))
        return StatementLine(day, Money(if (income) kopecks else -kopecks), described)
    }

    /** Описание: без суммы, баланса, номеров карт, времени и служебных слов. */
    private fun describe(s: String): String {
        val t = RUB.replace(s, " ").replace(NOISE, " ")
            .replace(Regex("[«»\"]"), " ")
            .replace(Regex("\\s*[.,:;]\\s*(?=[.,:;]|$)"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '.', ',', ':', ';', '-')
            .replace(Regex("^((в|на|по|от)\\s+)+", RegexOption.IGNORE_CASE), "")
        return t.take(80)
    }

    /** Отпечаток траты — чтобы одно уведомление не попало в разбор дважды. */
    fun fingerprint(line: StatementLine): String = "${line.date}|${line.amount.kopecks}|${Reconcile.merchantKey(line.text)}"

    /** Разбор из накопленных трат: «выписка» без итогов (проверять глазами), дубли — по отпечатку. */
    fun statement(lines: List<StatementLine>): Statement {
        val unique = lines.distinctBy { fingerprint(it) }.sortedBy { it.date }
        return Statement(
            NAME,
            unique,
            income = Money(unique.filter { it.amount > Money.ZERO }.sumOf { it.amount.kopecks }),
            expense = Money(-unique.filter { it.amount < Money.ZERO }.sumOf { it.amount.kopecks }),
            checked = false,
        )
    }

    /** Строка для хранения в очереди: «2026-10-08|-35000|описание». */
    fun encode(line: StatementLine): String = "${line.date}|${line.amount.kopecks}|${line.text.replace('|', ' ').replace('\n', ' ')}"

    fun decode(s: String): StatementLine? {
        val parts = s.split('|', limit = 3)
        if (parts.size != 3) return null
        val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return null
        val k = parts[1].toLongOrNull() ?: return null
        return StatementLine(date, Money(k), parts[2])
    }
}
