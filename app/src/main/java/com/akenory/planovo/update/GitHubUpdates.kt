package com.akenory.planovo.update

import android.content.Context
import com.akenory.planovo.BuildConfig
import com.akenory.planovo.core.io.Updates
import com.akenory.planovo.ui.UpdateSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * «Есть новая версия» на Android (этап 14.3): последний релиз — у GitHub без входа ([Updates.LATEST_URL],
 * репозиторий открытый). В запросе — только адрес; когда проверяли и что отложили — свои настройки, в копию и в
 * семью не попадают.
 */
class GitHubUpdates(context: Context) : UpdateSource {
    private val prefs = context.getSharedPreferences("planovo-updates", Context.MODE_PRIVATE)

    override val currentCode: Int = BuildConfig.VERSION_CODE

    override suspend fun latestRelease(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL(Updates.LATEST_URL).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "Planovo-Android")
                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    connection.inputStream.bufferedReader().use { it.readText() }
                } else {
                    null
                }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    override var lastCheckMillis: Long
        get() = prefs.getLong(LAST_CHECK, 0L)
        set(value) = prefs.edit().putLong(LAST_CHECK, value).apply()

    override var laterCode: Int
        get() = prefs.getInt(LATER, 0)
        set(value) = prefs.edit().putInt(LATER, value).apply()

    private companion object {
        const val LAST_CHECK = "lastCheck"
        const val LATER = "laterCode"
    }
}
