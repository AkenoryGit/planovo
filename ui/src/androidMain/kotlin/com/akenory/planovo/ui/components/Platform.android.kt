package com.akenory.planovo.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(enabled = enabled, onBack = onBack)
}

/** Лицензии — файлы assets/licenses приложения. */
@Composable
actual fun rememberFontLicenses(): String? {
    val context = LocalContext.current
    return remember {
        runCatching {
            context.assets.list("licenses").orEmpty().sorted().joinToString("\n\n— — —\n\n") { name ->
                context.assets.open("licenses/$name").bufferedReader().use { it.readText() }.trim()
            }
        }.getOrNull()
    }
}

/** TalkBack читает «выбрано» из selectable сам. */
actual fun Modifier.selectedWords(selected: Boolean): Modifier = this

/** На Android входа с Apple нет (кнопку экран не показывает). */
@Composable
actual fun AppleSignInButton(onClick: () -> Unit, enabled: Boolean, modifier: Modifier) {}
