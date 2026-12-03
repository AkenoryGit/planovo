pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "planovo"

// Сборка для iPhone на Mac (Xcode, шаг 12.2): -Pplanovo.iosOnly=true — только общие модули, без Android
// (Android SDK на Mac не нужен) и без сервера.
val iosOnly = providers.gradleProperty("planovo.iosOnly").orNull == "true"

include(":core")
// Клиент сервера (этап 11): вход, семья, обмен изменениями — общий для Android и iPhone.
include(":client")
// Общий модуль экранов (этап 12, шаг 12.1): экраны, тема «Тетрадь» и элементы — на Compose Multiplatform,
// для Android и iPhone; Android-оболочка (Activity, ViewModel, системные окна) остаётся в app.
include(":ui")
// Хранение (база Room, журнал, семья) — общее для Android и iPhone с шага 12.2.
include(":data")
if (!iosOnly) {
    include(":app")
    // Сервер для общего бюджета (этап 10 ТЗ «Planovo для двоих»): Ktor + PostgreSQL, собирается своей сборкой «Сервер».
    include(":server")
}
