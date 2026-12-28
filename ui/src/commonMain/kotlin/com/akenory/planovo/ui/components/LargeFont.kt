package com.akenory.planovo.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * Поля кнопок, стоящих по две в ряд: при крупном шрифте в телефоне («Перенести», «Пропустить»)
 * надпись помещается целиком, а не обрезается.
 */
val TightButton = PaddingValues(horizontal = 8.dp, vertical = 8.dp)

/** Шрифт в настройках телефона от 150 %: подписи — над значениями, карточки — друг под другом. */
@Composable
@ReadOnlyComposable
fun largeFont(): Boolean = LocalDensity.current.fontScale >= 1.5f

/**
 * Строк на название в списках: длинное переносится, а не обрывается, — по «Кредит на ремонт (…» не понять, какой это
 * кредит (этап 25). При крупном шрифте в строку влезает меньше — на строку больше.
 */
@Composable
@ReadOnlyComposable
fun titleLines(): Int = if (largeFont()) 3 else 2

/**
 * Название и сумма справа от него; при крупном шрифте сумма — под названием: рядом слово рвалось бы посередине
 * («Обязательн-ые»). [modifier] задаёт ширину.
 */
@Composable
fun NameAndValue(modifier: Modifier = Modifier, value: @Composable () -> Unit, name: @Composable () -> Unit) {
    if (largeFont()) {
        Column(modifier) {
            name()
            Box(Modifier.align(Alignment.End)) { value() }
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { name() }
            value()
        }
    }
}
