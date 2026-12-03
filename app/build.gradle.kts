import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Версия берётся из version.properties: 0.1.2 → versionCode 102.
val versionProps = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
val appVersionName: String = versionProps.getProperty("versionName")
val appVersionCode: Int = appVersionName.split(".").map { it.toInt() }.let { (ma, mi, pa) -> ma * 10000 + mi * 100 + pa }

// Ключ подписи передаётся сборке через переменные окружения (на GitHub — из секретов).
val keystorePath: String? = System.getenv("PLANOVO_KEYSTORE_FILE")

// Тихие пуши (ТЗ «Planovo для двоих», шаг 11.2): настройки Firebase — из app/google-services.json (его выдаёт
// консоль Firebase; секретов в нём нет — те же значения лежат в любом APK). Плагин Google Services не нужен:
// четыре значения идут в BuildConfig, Firebase запускается из кода — только у вошедшего в семью.
// Файла нет — пушей нет, остальное работает (телефон узнаёт о новом при открытии и по WebSocket).
val firebase: Map<String, String> = file("google-services.json").takeIf { it.exists() }?.let { f ->
    @Suppress("UNCHECKED_CAST")
    val json = groovy.json.JsonSlurper().parse(f) as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    fun Any?.obj() = this as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    fun Any?.list() = this as List<Any?>
    val project = json["project_info"].obj()
    val client = json["client"].list().map { it.obj() }.first {
        it["client_info"].obj()["android_client_info"].obj()["package_name"] == "com.akenory.planovo"
    }
    mapOf(
        "APP_ID" to client["client_info"].obj()["mobilesdk_app_id"].toString(),
        "API_KEY" to client["api_key"].list().first().obj()["current_key"].toString(),
        "PROJECT_ID" to project["project_id"].toString(),
        "SENDER_ID" to project["project_number"].toString(),
    )
}.orEmpty()

android {
    namespace = "com.akenory.planovo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.akenory.planovo"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        // Сервер семьи (ТЗ «Planovo для двоих», этап 11).
        buildConfigField("String", "SERVER_URL", "\"https://planovo-app.ru\"")
        for (key in listOf("APP_ID", "API_KEY", "PROJECT_ID", "SENDER_ID")) {
            buildConfigField("String", "FIREBASE_$key", "\"${firebase[key].orEmpty()}\"")
        }
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("PLANOVO_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PLANOVO_KEY_ALIAS")
                keyPassword = System.getenv("PLANOVO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystorePath != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Клиент сервера (Ktor, OkHttp) несёт служебные файлы с одинаковыми именами — в APK они не нужны.
    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/INDEX.LIST", "/META-INF/DEPENDENCIES", "/META-INF/io.netty.versions.properties")
        }
    }

    sourceSets {
        // Снимки экранов рисуются на данных из эталонной таблицы — тех же, что в тестах ядра.
        getByName("test").resources.srcDir(rootProject.file("core/src/jvmTest/resources"))
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    jvmToolchain(17)
}

// Снимки экранов (ScreensTest) — тоже результат тестов: когда приложение не менялось и тесты берутся
// из кэша сборки, снимки восстанавливаются вместе с итогами (иначе ветка ci-screens не обновлялась).
tasks.withType<Test>().matching { it.name == "testDebugUnitTest" }.configureEach {
    outputs.dir(project.layout.buildDirectory.dir("screens"))
}

dependencies {
    implementation(project(":data"))
    // Экраны, тема «Тетрадь» и элементы — общий модуль (шаг 12.1); здесь — оболочка Android.
    implementation(project(":ui"))
    // Семья и обмен с сервером (этап 11): общий клиент и сетевой движок Android.
    implementation(project(":client"))
    implementation(libs.ktor.client.okhttp)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Уведомления и автокопия по расписанию (ТЗ 8, 9), виджеты (ТЗ 8), папка автокопий.
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.documentfile)

    // Тихие пуши от сервера семьи (шаг 11.2): Firebase Cloud Messaging, без аналитики.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    // Firebase тянет Fragment 1.0, а «разрешение на уведомления» (ActivityResult API) требует 1.3+.
    implementation(libs.androidx.fragment)

    // Снимки экранов в CI (Robolectric рисует Compose без телефона).
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    // Обмен с семьёй на телефоне — с подставным сервером (FamilySyncTest).
    testImplementation(libs.ktor.client.mock)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
