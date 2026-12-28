package com.akenory.planovo.server

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/**
 * Страницы сайта planovo-app.ru (без внешних шрифтов и счётчиков): главная и ссылка-приглашение.
 * Ссылку `…/join/123456` Дима отправляет Марине; на телефоне с Planovo её откроет приложение (этапы 11–12),
 * без приложения — эта страница с кодом и подсказкой. Действует ли код, страница не говорит: так коды не перебрать.
 */
fun Route.pages() {
    get("/") {
        call.respondText(page("Planovo", "<h1>Planovo</h1><p>Бюджет семьи по дням.</p>"), ContentType.Text.Html)
    }
    get("/join/{code}") {
        val code = call.parameters["code"].orEmpty()
        if (code.length != 6 || !code.all { it.isDigit() }) {
            call.respondText(
                page("Приглашение не найдено", "<h1>Ссылка неполная</h1><p>Попросите прислать приглашение ещё раз.</p>"),
                ContentType.Text.Html,
                HttpStatusCode.NotFound,
            )
            return@get
        }
        val shown = code.substring(0, 3) + "&nbsp;" + code.substring(3)
        val body = """
            <h1>Приглашение в семью</h1>
            <p>Вас зовут вести общий бюджет в Planovo.</p>
            <p class="code">$shown</p>
            <ol>
              <li>Откройте Planovo на телефоне.</li>
              <li>Выберите «Войти в семью» и введите этот код.</li>
            </ol>
            <p class="note">Код действует 24 часа и подходит один раз. Если не успели — попросите новый.</p>
        """.trimIndent()
        call.respondText(page("Приглашение в Planovo", body), ContentType.Text.Html)
    }
    // Приглашение в друзья (этап 21): так же, без проверки кода.
    get("/friend/{code}") {
        val code = call.parameters["code"].orEmpty()
        if (code.length != 6 || !code.all { it.isDigit() }) {
            call.respondText(
                page("Приглашение не найдено", "<h1>Ссылка неполная</h1><p>Попросите прислать приглашение ещё раз.</p>"),
                ContentType.Text.Html,
                HttpStatusCode.NotFound,
            )
            return@get
        }
        val shown = code.substring(0, 3) + "&nbsp;" + code.substring(3)
        val body = """
            <h1>Приглашение в друзья</h1>
            <p>Вас зовут в друзья в Planovo: друзья видят только ранги и шаги — без сумм.</p>
            <p class="code">$shown</p>
            <ol>
              <li>Откройте Planovo на телефоне.</li>
              <li>«Путь» → «Друзья» → «У меня есть код» и введите эти цифры.</li>
            </ol>
            <p class="note">Код действует 7 дней и подходит один раз.</p>
        """.trimIndent()
        call.respondText(page("Приглашение в друзья", body), ContentType.Text.Html)
    }
}

/** Лист «тетради»: клетка, красное поле слева. [style] — своё оформление страницы, [nonce] — если страница закрыта CSP. */
internal fun page(title: String, body: String, style: String = "", nonce: String? = null) = """
    <!doctype html>
    <html lang="ru"><head>
    <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
    <meta name="robots" content="noindex">
    <title>$title</title>
    <style${nonce?.let { " nonce=\"$it\"" }.orEmpty()}>
      :root { --paper: #fbfaf5; --grid: #dfe6ee; --margin: #e06666; --ink: #1f2a44; --pencil: #6b7280; }
      @media (prefers-color-scheme: dark) { :root { --paper: #1c1f26; --grid: #2a303b; --margin: #a34a4a; --ink: #e8ebf2; --pencil: #9aa3b2; } }
      html, body { margin: 0; min-height: 100%; }
      body {
        background-color: var(--paper); color: var(--ink);
        background-image: linear-gradient(var(--grid) 1px, transparent 1px), linear-gradient(90deg, var(--grid) 1px, transparent 1px);
        background-size: 24px 24px;
        font: 18px/1.5 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
      }
      main { max-width: 520px; margin: 0 auto; padding: 48px 16px 48px 56px; border-left: 2px solid var(--margin); min-height: 100vh; box-sizing: border-box; }
      h1 { font-size: 28px; margin: 0 0 16px; }
      .code { font: 600 44px/1.2 ui-monospace, "JetBrains Mono", Menlo, monospace; letter-spacing: 2px; margin: 24px 0; }
      .note { color: var(--pencil); font-size: 16px; }
      $style
    </style></head>
    <body><main>
    $body
    </main></body></html>
""".trimIndent()
