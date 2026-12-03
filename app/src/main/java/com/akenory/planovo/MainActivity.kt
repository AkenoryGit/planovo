package com.akenory.planovo

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.akenory.planovo.ui.MainViewModel
import com.akenory.planovo.ui.OpenRequest
import com.akenory.planovo.ui.PlanovoApp
import com.akenory.planovo.ui.ThemeMode
import com.akenory.planovo.ui.theme.PlanovoTheme
import com.akenory.planovo.update.GitHubUpdates

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = application as PlanovoApplication
                MainViewModel(app.data, app.uiPrefs, app, app.family, GitHubUpdates(app), app.crashes)
            }
        }
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Открыли из уведомления или виджета — сразу нужный экран (ТЗ 8). После поворота — уже открыт.
        // Запуск из «Недавних» повторяет старый интент — его экран уже открывали, второй раз не надо.
        val fromHistory = (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) {
            vm.model.open(OpenRequest.parse(intent?.getStringExtra(OpenRequest.EXTRA)))
            receiveStatement(intent)
        }
        askNotificationsOnce()
        setContent {
            val device by vm.model.device.collectAsStateWithLifecycle()
            val dark = when (device.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // «Скрывать экран в недавних» (ТЗ 11): чёрный снимок в списке приложений, снимки экрана запрещены.
            DisposableEffect(device.secure) {
                if (device.secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose {}
            }
            // Значки строки состояния — под выбранную тему, а не только под тему телефона.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(DARK_SCRIM) else SystemBarStyle.light(LIGHT_SCRIM, DARK_SCRIM),
                )
                onDispose {}
            }
            PlanovoTheme(dark = dark, grid = device.grid) {
                PlanovoApp(vm)
            }
        }
    }

    // Пока Planovo на экране — «есть новое» от сервера семьи: правка с другого телефона появляется за секунды.
    override fun onStart() {
        super.onStart()
        vm.model.familyVisible(true)
        // Траты из уведомлений банков (этап 19) — в разбор, на главной «ждут вас»; доступ мог поменяться в системе.
        val notices = com.akenory.planovo.notify.BankNoticeStore.get(this)
        notices.refresh()
        vm.model.statements?.addNotices(notices.take())
    }

    override fun onStop() {
        super.onStop()
        vm.model.familyVisible(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.model.open(OpenRequest.parse(intent.getStringExtra(OpenRequest.EXTRA)))
        receiveStatement(intent)
    }

    /** Выписку прислали из банка или браузера («Поделиться», «Открыть с помощью») — в разбор (этап 16). */
    private fun receiveStatement(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: return
        vm.onStatementPicked(contentResolver, uri)
    }

    /** Android 13+: уведомлениям нужно разрешение — спрашиваем один раз, дальше — из настроек. */
    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val prefs = (application as PlanovoApplication).uiPrefs
        if (prefs.askedNotifications) return
        prefs.askedNotifications = true
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private companion object {
        // Подложки под кнопки навигации — как у enableEdgeToEdge по умолчанию.
        val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
