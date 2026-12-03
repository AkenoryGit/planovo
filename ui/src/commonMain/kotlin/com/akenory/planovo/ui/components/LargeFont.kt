package com.akenory.planovo.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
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

/** Строк на название в списках: при крупном шрифте — две, чтобы «Зарплата Аня» не превращалась в «Зарпл…». */
@Composable
@ReadOnlyComposable
fun titleLines(): Int = if (largeFont()) 2 else 1
