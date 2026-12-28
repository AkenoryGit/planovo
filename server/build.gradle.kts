// Сервер Planovo (этап 10 ТЗ «Planovo для двоих»): хранит журнал изменений семьи и раздаёт его телефонам.
// Kotlin + Ktor + PostgreSQL; ядро (core) — общее с приложением: метки гибридных часов и тесты слияния.
// Собирается и тестируется отдельной сборкой «Сервер» (.github/workflows/server.yml) с настоящим PostgreSQL.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("com.akenory.planovo.server.MainKt")
    applicationName = "planovo-server"
}

dependencies {
    implementation(project(":core"))
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(platform(libs.netty.bom))
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.body.limit)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.postgresql)
    implementation(libs.hikari)
    runtimeOnly(libs.logback.classic)

    testImplementation(kotlin("test"))
    // Клиент приложения (модуль client) — сквозные тесты гоняют его против этого сервера.
    testImplementation(project(":client"))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
}

tasks.test {
    useJUnit()
    // База для тестов — настоящий PostgreSQL (PLANOVO_TEST_DB_URL): в CI — сервис сборки, локально — свой.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
