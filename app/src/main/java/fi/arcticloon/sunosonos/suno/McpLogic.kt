package fi.arcticloon.sunosonos.suno

import org.json.JSONObject

/** Pure helpers for MCP over Streamable HTTP: JSON-RPC framing, SSE parsing, tool results. */
/** A Suno tool refused because the sign-in lacks a scope (e.g. playlists need library:write). */
class MissingScopeException(val scope: String, message: String) : IllegalStateException(message)

object McpLogic {

    /** Turn a tool's error text (often JSON like {"error":"…","code":"…"}) into a readable exception. */
    fun toolError(text: String): Exception {
        val json = runCatching { JSONObject(text) }.getOrNull()
        val message = json?.optString("error")?.ifBlank { null } ?: json?.optString("message")?.ifBlank { null }
            ?: text.ifBlank { "Suno tool failed" }
        val code = json?.optString("code").orEmpty()
        val scope = Regex("""lacks the ([A-Za-z0-9_:.-]+) scope""").find(message)?.groupValues?.get(1)
        return if (scope != null && (code == "insufficient_scope" || "scope" in message)) {
            MissingScopeException(scope, message)
        } else IllegalStateException(message.take(300))
    }

    fun request(id: Int, method: String, params: JSONObject? = null): String =
        JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method)
            .apply { params?.let { put("params", it) } }.toString()

    fun notification(method: String): String =
        JSONObject().put("jsonrpc", "2.0").put("method", method).toString()

    fun initializeParams(version: String): JSONObject = JSONObject()
        .put("protocolVersion", "2025-06-18")
        .put("capabilities", JSONObject())
        .put("clientInfo", JSONObject().put("name", "sunos").put("version", version))

    fun toolCallParams(name: String, args: Map<String, Any?>): JSONObject = JSONObject()
        .put("name", name)
        .put("arguments", JSONObject().apply { args.forEach { (k, v) -> if (v != null) put(k, v) } })

    /**
     * Find the JSON-RPC response with [id] in a reply body, which is either plain JSON or a
     * text/event-stream with one JSON message per `data:` event.
     */
    fun findResponse(body: String, contentType: String?, id: Int): JSONObject? {
        val messages: List<String> = if (contentType?.contains("text/event-stream") == true) {
            body.split(Regex("\r?\n\r?\n")).mapNotNull { event ->
                event.lines().filter { it.startsWith("data:") }
                    .joinToString("\n") { it.removePrefix("data:").removePrefix(" ") }
                    .ifBlank { null }
            }
        } else listOf(body)
        return messages.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .firstOrNull { it.optInt("id", -1) == id && (it.has("result") || it.has("error")) }
    }

    /** The tool's JSON payload from a tools/call result, or an exception with its message. */
    fun toolPayload(response: JSONObject): JSONObject {
        response.optJSONObject("error")?.let { throw IllegalStateException(it.optString("message", "MCP error")) }
        val result = response.getJSONObject("result")
        val content = result.optJSONArray("content")
        val text = (0 until (content?.length() ?: 0)).map { content!!.getJSONObject(it) }
            .firstOrNull { it.optString("type") == "text" }?.optString("text").orEmpty()
        if (result.optBoolean("isError")) throw toolError(text)
        result.optJSONObject("structuredContent")?.let { return it }
        return runCatching { JSONObject(text) }.getOrElse {
            throw IllegalStateException("Unexpected reply from Suno: ${text.take(120)}")
        }
    }
}
