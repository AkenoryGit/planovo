// Хранение данных: база Room, репозиторий, импорт, резервные копии (этап 2).
// С шага 12.2 — Kotlin Multiplatform: база, таблицы, запросы и репозиторий (журнал, семья, обмен) — общие
// для Android и iPhone (commonMain, Room 2.7 для KMP); копии, файлы и открытие базы — у платформы.
// На Mac для iPhone (-Pplanovo.iosOnly=true) Android не нужен — его здесь нет.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val withAndroid = providers.gradleProperty("planovo.iosOnly").orNull != "true"
if (withAndroid) apply(plugin = "com.android.library")

kotlin {
    jvmToolchain(17)
    if (withAndroid) androidTarget()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(libs.kotlinx.coroutines.core)
            api(libs.androidx.room.runtime)
        }
        iosMain.dependencies {
            // SQLite в составе приложения: одна версия на всех iPhone.
            implementation(libs.androidx.sqlite.bundled)
        }
        if (withAndroid) {
            getByName("androidMain").dependencies {
                api(libs.kotlinx.coroutines.android)
                implementation(libs.androidx.room.ktx)
            }
            getByName("androidUnitTest").dependencies {
                implementation(kotlin("test"))
                implementation(libs.junit)
                implementation(libs.robolectric)
                implementation(libs.androidx.test.core)
                implementation(libs.androidx.test.junit)
                implementation(libs.androidx.room.testing)
                implementation(libs.kotlinx.serialization.json)
            }
        }
    }
}

if (withAndroid) {
    extensions.configure<com.android.build.gradle.LibraryExtension>("android") {
        namespace = "com.akenory.planovo.data"
        compileSdk = 35
        defaultConfig {
            minSdk = 26
        }

        sourceSets {
            // Схемы базы — для теста миграций (MigrationTestHelper читает их из assets).
            getByName("debug").assets.srcDir("$projectDir/schemas")
            // Эталонная таблица Дмитрия — та же, что в тестах ядра.
            getByName("test").resources.srcDir(rootProject.file("core/src/jvmTest/resources"))
        }

        testOptions {
            unitTests {
                isIncludeAndroidResources = true
            }
        }
    }
}

// Каждая версия схемы базы сохраняется в data/schemas и коммитится — по ним проверяются миграции.
room {
    schemaDirectory("$projectDir/schemas")
}

// Room пишет код базы и запросов для каждой платформы (KSP).
dependencies {
    if (withAndroid) add("kspAndroid", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
}
