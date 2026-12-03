package com.akenory.planovo.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Платформенное, что нужно общим экранам (шаг 12.1): на Android — Activity и ресурсы приложения,
 * на iPhone — своё (шаг 12.2).
 */

/** Системное «Назад» (жест или кнопка): пока [enabled], «Назад» вызывает [onBack], а не закрывает экран. */
@Composable
expect fun BackHandler(enabled: Boolean = true, onBack: () -> Unit)

/** Тексты лицензий шрифтов (OFL требует показывать их вместе с программой); null — прочитать не удалось. */
@Composable
expect fun rememberFontLicenses(): String?

/**
 * «Выбрано» для чтения с экрана. TalkBack на Android берёт его из `selectable(selected = …)` — там ничего
 * не добавляем; VoiceOver на iPhone (Compose Multiplatform 1.7) выбор из `selectable` не читает — ему
 * то же словом («выбрано»). Ставить рядом с `selectable` того же элемента.
 */
expect fun Modifier.selectedWords(selected: Boolean): Modifier

/**
 * Кнопка «Вход с Apple» (шаг 12.4) — на iPhone системная кнопка Apple (её вид задаёт Apple, на русском,
 * VoiceOver читает её сам). На Android не показывается: там вход только по почте.
 */
@Composable
expect fun AppleSignInButton(onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier)
