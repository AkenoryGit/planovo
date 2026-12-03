// Клиент сервера Planovo (этап 11 ТЗ «Planovo для двоих»): вход по коду, аккаунт, семья, приглашения,
// обмен изменениями. Kotlin Multiplatform — тот же код пойдёт в приложение для iPhone (этап 12);
// сейчас цель JVM (Android). Сетевой движок Ktor даёт платформа: на Android — OkHttp, в тестах — свой.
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
            api(project(":core"))
            api(libs.ktor.client.core)
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnit()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
