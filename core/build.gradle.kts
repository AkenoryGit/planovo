// Ядро расчёта: чистый Kotlin без Android (Kotlin Multiplatform).
// Цели: JVM (Android и сервер) и iOS (этап 12).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
    jvm()
    // iPhone (этап 12): klib для iOS; на Linux — только проверка сборки, фреймворк собирает Mac.
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.datetime)
            // api: формат обмена (core/wire) — общий у сервера и приложений, им нужен тот же JSON.
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
