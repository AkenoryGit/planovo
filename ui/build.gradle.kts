// Общий модуль экранов (ТЗ «Planovo для двоих», этап 12): экраны, тема «Тетрадь», элементы, черновики правок —
// Compose Multiplatform. Android берёт отсюда всё, что рисует, — пиксель в пиксель как раньше (те же библиотеки
// androidx Compose); iPhone — тот же код во фреймворке PlanovoUI (его собирает Xcode, проект iosApp).
// Платформенное — expect/actual: шрифты, «Назад», лицензии шрифтов, «выбрано» для VoiceOver. Что общий код
// собирается без Android, проверяет сборка под iOS (в CI — klib на Linux). На Mac для iPhone
// (-Pplanovo.iosOnly=true) Android не нужен — его здесь нет.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val withAndroid = providers.gradleProperty("planovo.iosOnly").orNull != "true"
if (withAndroid) apply(plugin = "com.android.library")

kotlin {
    jvmToolchain(17)
    if (withAndroid) androidTarget()
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "PlanovoUI"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            // База Room, журнал правок, семья (шаг 12.2) — общие для Android и iPhone.
            api(project(":data"))
            // Семья: ошибки сервера (ApiError) по-русски — общий клиент.
            api(project(":client"))
            api(compose.runtime)
            api(compose.foundation)
            api(compose.material3)
            api(compose.ui)
            api(libs.compose.mp.material.icons.core)
            // collectAsStateWithLifecycle в общей оболочке экранов.
            api(libs.jetbrains.lifecycle.runtime.compose)
            api(libs.kotlinx.coroutines.core)
        }
        iosMain.dependencies {
            // Семья на iPhone (шаг 12.4): сеть Ktor через NSURLSession.
            implementation(libs.ktor.client.darwin)
        }
        if (withAndroid) {
            getByName("androidMain").dependencies {
                // Системное «Назад» (BackHandler).
                implementation(libs.androidx.activity.compose)
            }
        }
    }
}

if (withAndroid) {
    extensions.configure<com.android.build.gradle.LibraryExtension>("android") {
        namespace = "com.akenory.planovo.ui"
        compileSdk = 35
        defaultConfig {
            minSdk = 26
        }
    }
}
