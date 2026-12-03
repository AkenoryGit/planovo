package com.akenory.planovo.ui

import com.akenory.planovo.core.io.Release
import com.akenory.planovo.core.io.UpdateCheck
import com.akenory.planovo.core.io.Updates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * «Есть новая версия» (этап 14.3): что даёт платформа. Есть только на Android — приложение ставится файлом, а
 * версии лежат в релизах GitHub; iPhone обновляет TestFlight.
 */
interface UpdateSource {
    /** Свой versionCode (0.13.0 → 1300). */
    val currentCode: Int

    /** Ответ GitHub о последнем релизе (JSON, [Updates.LATEST_URL]); нет связи или ошибка — null. */
    suspend fun latestRelease(): String?

    /** Когда последний раз узнали ответ (мс с 1970); 0 — ни разу. */
    var lastCheckMillis: Long

    /** versionCode версии, которую отложили кнопкой «Позже»: про неё сами не напоминаем. 0 — не откладывали. */
    var laterCode: Int
}

/** Обновление глазами экранов. */
data class UpdateUi(
    /** Проверка есть на этой платформе (Android). */
    val enabled: Boolean = false,
    /** Идёт проверка по кнопке. */
    val checking: Boolean = false,
    /** Итог последней проверки; null — в этот раз ещё не проверяли. */
    val result: UpdateCheck? = null,
    /** Карточка на главной: есть версия новее и её не отложили. */
    val card: Release? = null,
) {
    /** Строка под кнопкой «Проверить обновление» в «Ещё». */
    val status: String?
        get() = when (val r = result) {
            null -> null
            UpdateCheck.Fresh -> "Стоит последняя версия"
            UpdateCheck.Failed -> "Не удалось проверить — нет связи с GitHub. Попробуйте позже"
            is UpdateCheck.Available -> "Есть Planovo ${r.release.version}"
        }

    /** Версия новее, если про неё уже знаем (для строки в «Ещё»). */
    val available: Release? get() = (result as? UpdateCheck.Available)?.release

    companion object {
        /** Для платформ без проверки (iPhone) и экранных тестов. */
        val Off: StateFlow<UpdateUi> = MutableStateFlow(UpdateUi())
    }
}

/**
 * Проверка обновления: сама — не чаще раза в сутки, когда возвращаются в приложение ([auto]); по кнопке — сразу
 * ([manual]). Карточка на главной — если версия новее и её не отложили «Позже» ([later]); по кнопке — всегда.
 */
class UpdateChecker(
    private val scope: CoroutineScope,
    private val source: UpdateSource?,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val _state = MutableStateFlow(UpdateUi(enabled = source != null))
    val state: StateFlow<UpdateUi> = _state.asStateFlow()

    fun auto() {
        val src = source ?: return
        if (_state.value.checking || !Updates.due(src.lastCheckMillis, now())) return
        run(src, manual = false)
    }

    fun manual() {
        val src = source ?: return
        if (_state.value.checking) return
        run(src, manual = true)
    }

    /** «Позже»: карточка уходит до следующей версии; в «Ещё» строка «Есть Planovo …» остаётся. */
    fun later() {
        val release = _state.value.card ?: return
        source?.laterCode = release.code
        _state.update { it.copy(card = null) }
    }

    private fun run(src: UpdateSource, manual: Boolean) {
        _state.update { it.copy(checking = manual) }
        scope.launch {
            val response = try {
                src.latestRelease()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val result = Updates.check(src.currentCode, response)
            if (result !is UpdateCheck.Failed) src.lastCheckMillis = now()
            val fresh = (result as? UpdateCheck.Available)?.release?.takeIf { manual || it.code > src.laterCode }
            _state.update {
                it.copy(
                    checking = false,
                    // Сама проверка не удалась — прежний итог и карточку не трогаем.
                    result = if (result is UpdateCheck.Failed && !manual) it.result else result,
                    card = when (result) {
                        is UpdateCheck.Available -> fresh
                        UpdateCheck.Fresh -> null
                        UpdateCheck.Failed -> it.card
                    },
                )
            }
        }
    }
}
