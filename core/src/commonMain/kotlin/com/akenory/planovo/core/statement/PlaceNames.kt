package com.akenory.planovo.core.statement

// Названия мест в выписках: банк, уведомление и человек пишут одно и то же по-разному.

/** Одно ли место: «PYATEROCHKA 1234» и «Пятёрочка», «Такси» и «TAXI». Слов нет ни там, ни там — спорить не о чем. */
fun sameText(a: String, b: String): Boolean {
    val x = skeletons(a)
    val y = skeletons(b)
    if (x.isEmpty() || y.isEmpty()) return true
    return x.any { i -> y.any { j -> i == j || minOf(i.length, j.length) >= 3 && (i.startsWith(j) || j.startsWith(i)) } }
}

/**
 * Назван ли в описании сам платёж: «Погашение кредита» и «Кредит наличными», «Платёж по ипотеке» и «Ипотека».
 * Сравниваем начала слов от [ROOT] букв — окончания у банка свои.
 */
internal fun namesPayment(text: String, name: String): Boolean {
    val said = roots(text)
    return roots(name).any { it in said }
}

private const val ROOT = 5

private fun roots(text: String): Set<String> =
    text.lowercase().replace('ё', 'е').split(Regex("[^a-zа-я]+")).filter { it.length >= ROOT && it !in GENERAL }.mapTo(HashSet()) { it.take(ROOT) }

/** Слова, которые есть почти в любой строке выписки: по ним платёж не узнать. */
private val GENERAL = setOf(
    "оплата", "товаров", "услуг", "услуги", "покупка", "покупки", "операция", "перевод", "переводы", "платеж", "платежи",
    "клиенту", "номеру", "телефона", "банка", "карты", "карту", "счета", "другого", "между", "своими", "договору", "договор",
)

/** Слова латиницей, без гласных и удвоений: «Пятёрочка» и «pyaterochka», «Такси» и «TAXI» дают одно и то же. */
private fun skeletons(text: String): Set<String> =
    text.lowercase().split(Regex("[^a-zа-яё]+")).filter { it.length > 2 }.mapNotNullTo(LinkedHashSet()) { word ->
        val latin = word.map { LATIN[it] ?: it.toString() }.joinToString("")
            .replace("sch", "6").replace("sh", "6").replace("ch", "4").replace("zh", "5").replace("ph", "f").replace("x", "ks")
        val key = StringBuilder()
        for (ch in latin) {
            val c = when (ch) { 'w' -> 'v'; 'z' -> 's'; 'c', 'q' -> 'k'; else -> ch }
            if (c !in "aeiouyjh" && key.lastOrNull() != c) key.append(c)
        }
        key.toString().ifEmpty { null }
    }

private val LATIN: Map<Char, String> = mapOf(
    'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y",
    'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f",
    'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
)
