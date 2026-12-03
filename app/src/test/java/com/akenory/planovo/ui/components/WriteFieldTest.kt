package com.akenory.planovo.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.ui.theme.PlanovoTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Строка для записи, когда ответ модели запаздывает на кадр (замечание Марины 21.10: на iPhone в шторке
 * «привет» печаталось как «риветп» — поле рисовалось со старым текстом и курсор уходил в начало).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WriteFieldTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun lettersStayInOrderWhenModelLagsOneFrame() {
        var model by mutableStateOf("")
        compose.setContent {
            PlanovoTheme(dark = false, grid = false) {
                // Поле получает текст модели кадром позже — как содержимое шторки на iPhone.
                var lagged by remember { mutableStateOf("") }
                LaunchedEffect(model) {
                    withFrameNanos {}
                    lagged = model
                }
                WriteField(value = lagged, onValueChange = { model = it }, modifier = Modifier.testTag("field"), singleLine = true)
            }
        }
        val field = compose.onNodeWithTag("field")
        field.performClick()
        for (letter in "привет") {
            field.performTextInput(letter.toString())
            compose.waitForIdle()
        }
        assertEquals("привет", model)
    }

    @Test
    fun modelCorrectionAndOutsideChangeAreShown() {
        var model by mutableStateOf("12")
        compose.setContent {
            PlanovoTheme(dark = false, grid = false) {
                // Модель берёт только цифры (как код приглашения).
                WriteField(value = model, onValueChange = { v -> model = v.filter { it.isDigit() } }, modifier = Modifier.testTag("field"))
            }
        }
        val field = compose.onNodeWithTag("field")
        field.performClick()
        field.performTextInput("-")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals("12", model)
        compose.onNodeWithTag("field").assert(hasText("12", substring = false))
        // Снаружи очистили — поле пустое.
        compose.runOnIdle { model = "" }
        compose.waitForIdle()
        compose.onNodeWithTag("field").assert(hasText("", substring = false))
    }
}
