package com.akenory.planovo.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.asAndroidBitmap
import com.akenory.planovo.BuildConfig
import com.akenory.planovo.core.wire.InviteInfo
import com.akenory.planovo.notify.AutoBackup
import com.akenory.planovo.notify.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Код приглашения — в мессенджер или почту (системное «Поделиться»). */
private fun shareInvite(context: Context, invite: InviteInfo) {
    val code = invite.code.chunked(3).joinToString(" ")
    val text = "Приглашение в общий бюджет Planovo: код $code (действует сутки). " +
        "Поставьте Planovo, войдите по почте и введите код в «Ещё» → «Семья».\n${invite.link}"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, "Пригласить в семью").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** «Сообщить о проблеме» (шаг 11.3): журнал обменов без сумм — в мессенджер или на почту. */
private fun shareReport(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Planovo: проблема с обменом")
        .putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, "Сообщить о проблеме").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** «Поделиться картинкой» нового ранга (этап 15б): PNG в кэш → FileProvider → системное «Поделиться». */
private fun sharePicture(context: Context, picture: androidx.compose.ui.graphics.ImageBitmap, text: String) {
    runCatching {
        val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
        val file = java.io.File(dir, "planovo-rank.png")
        file.outputStream().use { picture.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".share", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Поделиться").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Системные настройки уведомлений Planovo. */
private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/**
 * Оболочка Android вокруг общих экранов ([PlanovoScreens], модуль ui): системные окна выбора файлов и папки,
 * разрешение на уведомления, «Поделиться», ширина экрана, возврат в приложение (новый день, обмен с семьёй).
 */
@Composable
fun PlanovoApp(vm: MainViewModel) {
    val context = LocalContext.current
    // Разрешены ли уведомления — проверяем при каждом возвращении в приложение.
    var notificationsAllowed by remember { mutableStateOf(Notifier.allowed(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { notificationsAllowed = Notifier.allowed(context) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.model.refreshToday()
        vm.model.syncFamily()
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onFilePicked(uri)
    }
    // Выписка банка (этап 16): PDF, Excel и CSV; банки и облака иногда отдают их как «любой файл».
    val statementLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onStatementPicked(context.contentResolver, uri)
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.saveCopy(uri)
    }
    // Папка автокопий (ТЗ 9): системный выбор папки, доступ к ней запоминается.
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            AutoBackup.rememberFolder(context, uri, previous = vm.model.device.value.backupFolder)
            vm.setBackupFolder(uri.toString())
        }
    }
    // Уведомления (Android 13+): спросить разрешение; уже отказали — открыть настройки уведомлений приложения.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = Notifier.allowed(context)
        if (!granted || !notificationsAllowed) openNotificationSettings(context)
    }
    // Выгрузка CSV (ТЗ 9): текст ждёт в модели экрана, пока выберут файл.
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        vm.finishExport(uri)
    }
    // Файлы .json облачные диски часто отдают как «любой файл», поэтому фильтр не сужаем.
    val files = FileActions(
        exportCsv = { name, text ->
            vm.startExport(text)
            exportLauncher.launch(name)
        },
        pickFile = { openLauncher.launch(arrayOf("*/*")) },
        pickStatement = { statementLauncher.launch(StatementFiles.MIME_TYPES) },
        saveCopy = { saveLauncher.launch(vm.suggestedCopyName()) },
        pickFolder = { folderLauncher.launch(null) },
        askNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openNotificationSettings(context)
        },
        notificationsAllowed = notificationsAllowed,
    )
    // Имя папки автокопий — запрос к системе, не в главном потоке.
    val device by vm.model.device.collectAsStateWithLifecycle()
    val folderName by produceState<String?>(null, device.backupFolder) {
        value = withContext(Dispatchers.IO) { AutoBackup.folderName(context, device.backupFolder) }
    }

    PlanovoScreens(
        model = vm.model,
        platform = PlatformUi(
            files = files,
            widthDp = LocalConfiguration.current.screenWidthDp,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            backupFolderName = folderName,
            shareInvite = { shareInvite(context, it) },
            shareReport = { shareReport(context, it) },
            sharePicture = { picture, text -> sharePicture(context, picture, text) },
            shareText = { text ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                runCatching { context.startActivity(Intent.createChooser(send, "Поделиться").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            bankNotices = remember(context) {
                val store = com.akenory.planovo.notify.BankNoticeStore.get(context)
                com.akenory.planovo.ui.statement.BankNoticesUi(
                    state = store.states,
                    openAccess = { com.akenory.planovo.notify.BankNoticeStore.openAccess(context) },
                    setBank = { pkg, bank -> store.setBank(pkg, bank) },
                )
            },
        ),
    )
}
