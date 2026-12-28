package com.akenory.planovo

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult

/**
 * Слова, разорванные посередине: строка кончилась между двумя буквами («Обязательн-ые»). Так бывает, когда названию
 * тесно — крупный шрифт, узкий экран, длинная сумма рядом. Перенос после дефиса или пробела — не разрыв.
 */
fun ComposeTestRule.brokenWords(): List<String> {
    val found = ArrayList<String>()
    fun look(node: SemanticsNode) {
        val layouts = ArrayList<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        for (layout in layouts) {
            val text = layout.layoutInput.text.text
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) {
                    found += text.substring(0, end) + "|" + text.substring(end)
                }
            }
        }
        node.children.forEach(::look)
    }
    onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::look)
    return found.distinct()
}
