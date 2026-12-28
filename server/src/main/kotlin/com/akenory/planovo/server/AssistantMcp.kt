package com.akenory.planovo.server

import com.akenory.planovo.core.wire.Wire
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("planovo.assistant")
private val VERSIONS = listOf("2025-11-25", "2025-06-18", "2025-03-26")

/**
 * MCP — протокол, по которому ChatGPT и Claude вызывают команды: один запрос — один ответ JSON, без сессий. Отказ
 * команды — ответ с `isError`: помощник прочитает, что не так, и поправит запрос. Содержимое запросов в журнал
 * сервера не пишем.
 */
fun Route.assistantMcp(s: Services) {
    val tools = AssistantTools(s.assistant)
    val limit = RateLimit(perMinute = 120)

    get("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }
    delete("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }
    post("/mcp") {
        call.response.header(HttpHeaders.CacheControl, "no-store")
        val token = call.request.header(HttpHeaders.Authorization)?.let(::bearer)
        val caller = s.db.io { c -> s.assistant.auth.caller(c, token) }
        if (caller == null) {
            call.response.header(
                HttpHeaders.WWWAuthenticate,
                "Bearer resource_metadata=\"${s.assistant.auth.origin}/.well-known/oauth-protected-resource/mcp\", scope=\"${AssistantAuth.SCOPE}\"",
            )
            return@post call.respondJson(buildJsonObject { put("error", "invalid_token") }, HttpStatusCode.Unauthorized)
        }
        if (!limit.allow(caller.user.toString())) return@post call.respond(HttpStatusCode.TooManyRequests)
        val body = call.receiveText()
        val message = runCatching { Wire.json.parseToJsonElement(body) as JsonObject }.getOrNull()
            ?: return@post call.respondJson(failure(JsonNull, -32700, "Запрос не похож на JSON"), HttpStatusCode.BadRequest)
        // Уведомление ответа не ждёт.
        val id = message["id"] ?: return@post call.respond(HttpStatusCode.Accepted)
        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        val answer = when (message.text("method")) {
            "initialize" -> success(
                id,
                buildJsonObject {
                    put("protocolVersion", params.text("protocolVersion").takeIf { it in VERSIONS } ?: VERSIONS.first())
                    putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
                    putJsonObject("serverInfo") {
                        put("name", "planovo")
                        put("title", "Planovo")
                        put("version", SERVER_VERSION)
                    }
                    put("instructions", AssistantTools.INSTRUCTIONS)
                },
            )
            "ping" -> success(id, JsonObject(emptyMap()))
            "tools/list" -> success(id, tools.list)
            "tools/call" -> {
                val name = params.text("name")
                val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
                try {
                    success(id, content(tools.call(caller, name, arguments).toString(), error = false))
                } catch (e: AssistantRefusal) {
                    success(id, content(e.message, error = true))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.error("Команда помощника $name не выполнена", e)
                    success(id, content("Команда не выполнилась, ничего не изменено. Попробуйте ещё раз.", error = true))
                }
            }
            else -> failure(id, -32601, "Нет такого метода")
        }
        call.respondJson(answer)
    }
}

private fun content(text: String, error: Boolean) = buildJsonObject {
    putJsonArray("content") {
        addJsonObject {
            put("type", "text")
            put("text", text)
        }
    }
    put("isError", error)
}

private fun success(id: JsonElement, result: JsonObject) = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    put("result", result)
}

private fun failure(id: JsonElement, code: Int, message: String) = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    putJsonObject("error") {
        put("code", code)
        put("message", message)
    }
}
