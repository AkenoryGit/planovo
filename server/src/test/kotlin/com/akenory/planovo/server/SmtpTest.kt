package com.akenory.planovo.server

import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Письма через почтовый ящик (SMTP): разговор с сервером, само письмо, ошибки, выбор почты по настройкам.
 * TLS (465 и STARTTLS, проверка сертификата и имени) проверен на поддельном сервере `deploy/ci/fake-smtp.py`
 * с самоподписанным сертификатом; здесь — без шифрования.
 */
class SmtpTest {
    /** Поддельный SMTP без TLS: запоминает команды и письмо; [reject] — что ответить на команду с этим началом. */
    private class FakeSmtp(private val password: String = "пароль-приложения", private val reject: Pair<String, String>? = null) : AutoCloseable {
        private val server = ServerSocket(0)
        val port get() = server.localPort
        val commands = mutableListOf<String>()
        var message = ""

        init {
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { s ->
                        val input = s.getInputStream().bufferedReader(Charsets.UTF_8)
                        val output = s.getOutputStream()
                        fun say(line: String) = output.write("$line\r\n".toByteArray()).also { output.flush() }
                        say("220 fake")
                        while (true) {
                            val line = input.readLine() ?: break
                            commands += line
                            val r = reject
                            when {
                                r != null && line.startsWith(r.first) -> say(r.second)
                                line.startsWith("EHLO") -> { say("250-fake"); say("250-SIZE 1000000"); say("250 AUTH LOGIN PLAIN") }
                                line.startsWith("AUTH PLAIN ") -> {
                                    val (_, _, p) = String(Base64.getDecoder().decode(line.removePrefix("AUTH PLAIN ")), Charsets.UTF_8).split('\u0000')
                                    say(if (p == password) "235 ok" else "535 5.7.8 Authentication failed")
                                }
                                line == "DATA" -> {
                                    say("354 go")
                                    val text = StringBuilder()
                                    while (true) {
                                        val l = input.readLine() ?: break
                                        if (l == ".") break
                                        text.append(l).append("\n")
                                    }
                                    message = text.toString()
                                    say("250 queued")
                                }
                                line == "QUIT" -> { say("221 bye"); break }
                                else -> say("250 ok")
                            }
                        }
                    }
                }
            }
        }

        override fun close() = server.close()
    }

    private val time = ZonedDateTime.of(2026, 10, 14, 13, 30, 0, 0, ZoneOffset.UTC)

    private fun mailer(fake: FakeSmtp, password: String = "пароль-приложения") = SmtpMailer(
        SmtpClient("127.0.0.1", fake.port, SmtpSecurity.NONE, "planovo.app@mail.ru", password),
        "Planovo <planovo.app@mail.ru>",
        now = { time },
    )

    /** Слова `=?UTF-8?B?…?=` обратно в текст. */
    private fun decode(header: String) = Regex("=\\?UTF-8\\?B\\?([^?]*)\\?=").findAll(header)
        .joinToString("") { String(Base64.getDecoder().decode(it.groupValues[1]), Charsets.UTF_8) }

    @Test
    fun loginCodeByMail() {
        FakeSmtp().use { fake ->
            val (subject, text) = loginMail("123456")
            runBlocking { mailer(fake).send("dima@example.com", subject, text) }

            assertTrue(fake.commands.first().startsWith("EHLO "), fake.commands.toString())
            val auth = fake.commands.single { it.startsWith("AUTH") }
            assertEquals("\u0000planovo.app@mail.ru\u0000пароль-приложения", String(Base64.getDecoder().decode(auth.removePrefix("AUTH PLAIN ")), Charsets.UTF_8))
            assertTrue("MAIL FROM:<planovo.app@mail.ru>" in fake.commands)
            assertTrue("RCPT TO:<dima@example.com>" in fake.commands)
            assertEquals("QUIT", fake.commands.last())

            val (head, body) = fake.message.split("\n\n", limit = 2)
            val headers = head.lines().fold(mutableListOf<String>()) { acc, l -> if (l.startsWith(" ")) acc[acc.lastIndex] += l else acc += l; acc }
                .associate { it.substringBefore(": ") to it.substringAfter(": ") }
            assertEquals("Planovo <planovo.app@mail.ru>", headers["From"])
            assertEquals("<dima@example.com>", headers["To"])
            assertEquals("Код для входа в Planovo: 123456", decode(headers["Subject"]!!))
            assertEquals("Wed, 14 Oct 2026 13:30:00 GMT", headers["Date"])
            assertTrue(headers["Message-ID"]!!.endsWith("@mail.ru>"))
            assertEquals("text/plain; charset=UTF-8", headers["Content-Type"])
            val decoded = String(Base64.getMimeDecoder().decode(body.trim()), Charsets.UTF_8)
            assertTrue("Ваш код для входа в Planovo: 123456\r\n" in decoded, decoded)
        }
    }

    @Test
    fun wrongPasswordAndRejectedAddress() {
        FakeSmtp().use { fake ->
            val e = assertFailsWith<MailException> { runBlocking { mailer(fake, password = "не тот").send("dima@example.com", "s", "t") } }
            assertTrue("535" in e.message!!, e.message)
            assertFalse("не тот" in e.message!!, "пароля в ошибке быть не должно")
        }
        FakeSmtp(reject = "RCPT" to "550 5.1.1 <dima@example.com>: user unknown").use { fake ->
            val e = assertFailsWith<MailException> { runBlocking { mailer(fake).send("dima@example.com", "s", "t") } }
            assertTrue("550" in e.message!!, e.message)
            assertFalse("dima@example.com" in e.message!!, "адреса в журнале сервера быть не должно: ${e.message}")
        }
        val closed = ServerSocket(0).use { it.localPort }
        val unreachable = SmtpMailer(SmtpClient("127.0.0.1", closed, SmtpSecurity.NONE, "u@mail.ru", "p"), "u@mail.ru")
        assertFailsWith<MailException> { runBlocking { unreachable.send("a@b.c", "s", "t") } }
    }

    @Test
    fun dotsAndLongHeaders() {
        FakeSmtp().use { fake ->
            val subject = "Planovo: диск сервера занят на 85 % — посмотрите, что выросло: журналы, копии"
            runBlocking { mailer(fake).send("dima@example.com", subject, ".\n..две точки\nобычная строка") }
            val subjectHeader = fake.message.lines().dropWhile { !it.startsWith("Subject: ") }
                .let { listOf(it.first()) + it.drop(1).takeWhile { l -> l.startsWith(" ") } }
            assertTrue(subjectHeader.size > 1, "длинная тема — в несколько слов: $subjectHeader")
            assertTrue(subjectHeader.all { it.length <= 78 }, subjectHeader.toString())
            assertEquals(subject, decode(subjectHeader.joinToString("")))
        }
        assertEquals("Planovo", MailMessage.header("Planovo"))
        assertEquals("x@mail.ru", mailAddress("Planovo <x@mail.ru>"))
        assertEquals("x@mail.ru", mailAddress("x@mail.ru"))
    }

    @Test
    fun mailerFromSettings() {
        val base = mapOf("PLANOVO_DB_URL" to "jdbc:postgresql://127.0.0.1/planovo", "PLANOVO_DB_USER" to "planovo")
        assertIs<NoMailer>(Config.fromEnv(base).mailer())

        val smtp = Config.fromEnv(
            base + mapOf(
                "PLANOVO_SMTP_HOST" to "smtp.mail.ru",
                "PLANOVO_SMTP_USER" to "planovo.app@mail.ru",
                "PLANOVO_SMTP_PASSWORD" to "секрет",
            ),
        )
        assertEquals(465, smtp.smtpPort)
        assertEquals(SmtpSecurity.SSL, smtp.smtpSecurity)
        assertEquals("Planovo <planovo.app@mail.ru>", smtp.mailFrom)
        assertIs<SmtpMailer>(smtp.mailer())

        val starttls = Config.fromEnv(base + mapOf("PLANOVO_SMTP_HOST" to "smtp.example.com", "PLANOVO_SMTP_PORT" to "587"))
        assertEquals(SmtpSecurity.STARTTLS, starttls.smtpSecurity)
        assertEquals(SmtpSecurity.NONE, Config.fromEnv(base + mapOf("PLANOVO_SMTP_TLS" to "none")).smtpSecurity)
        assertFailsWith<IllegalStateException> { Config.fromEnv(base + mapOf("PLANOVO_SMTP_TLS" to "maybe")) }

        // Ящик важнее Postbox; без ящика — Postbox.
        val both = Config.fromEnv(base + mapOf("PLANOVO_SMTP_HOST" to "smtp.mail.ru", "PLANOVO_POSTBOX_KEY_ID" to "k", "PLANOVO_POSTBOX_SECRET" to "s"))
        assertIs<SmtpMailer>(both.mailer())
        assertIs<PostboxMailer>(Config.fromEnv(base + mapOf("PLANOVO_POSTBOX_KEY_ID" to "k", "PLANOVO_POSTBOX_SECRET" to "s")).mailer())
    }
}
