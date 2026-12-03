package com.akenory.planovo.ui

import com.akenory.planovo.core.YearMonth
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Даты и месяцы по-русски. */
object Fmt {
    private val MONTHS = arrayOf(
        "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
        "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь",
    )
    private val MONTHS_GENITIVE = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря",
    )

    private fun two(n: Int) = n.toString().padStart(2, '0')

    /** «Октябрь 2026». */
    fun month(m: YearMonth): String = "${MONTHS[m.month - 1]} ${m.year}"

    /** «08.10.2026». */
    fun date(d: LocalDate): String = "${two(d.dayOfMonth)}.${two(d.monthNumber)}.${d.year}"

    /** «8 октября». */
    fun dayMonth(d: LocalDate): String = "${d.dayOfMonth} ${MONTHS_GENITIVE[d.monthNumber - 1]}"

    /** «17.10». */
    fun short(d: LocalDate): String = "${two(d.dayOfMonth)}.${two(d.monthNumber)}"

    /** «08.10.2026 17:24». */
    fun dateTime(t: LocalDateTime): String =
        "${two(t.dayOfMonth)}.${two(t.monthNumber)}.${t.year} ${two(t.hour)}:${two(t.minute)}"

    /** Миллисекунды → «08.10.2026 17:24» по часам телефона. */
    fun dateTime(millis: Long): String =
        dateTime(Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault()))

    /** Дата создания файла «2026-10-08T17:24:15» → «08.10.2026 17:24»; непонятная — как есть. */
    fun stamp(text: String): String =
        runCatching { dateTime(LocalDateTime.parse(text)) }.getOrDefault(text)
}
