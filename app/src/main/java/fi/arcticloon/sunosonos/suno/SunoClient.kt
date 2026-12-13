package fi.arcticloon.sunosonos.suno

import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.BuildConfig
import fi.arcticloon.sunosonos.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/** Audio stream path on the Suno API host, used by the relay. From Suno's API docs. */
object Endpoints {
    const val STREAM = "/v0/audio/%s/stream"
}

/**
 * Suno library access through Suno's own MCP server (the same tools Claude's Suno
 * connector uses: library-list, albums-list, albums-list-clips, playlists-list,
 * playlists-list-clips, audio-retrieve), authorised with the "Sign in with Suno" token.
 */
class SunoClient(private val settings: Settings, private val auth: SunoAuth) {

    val hasToken get() = settings.signedIn

    private val ids = AtomicInteger(1)
    private val sessionLock = Mutex()
    @Volatile private var sessionId: String? = null

    private class Unauthorized : Exception("Suno sign-in expired")
    private class SessionGone : Exception("Suno session lost")

    private suspend fun post(body: String): okhttp3.Response = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(settings.mcpUrl)
            .header("Authorization", "Bearer ${settings.accessToken}")
            .header("Accept", "application/json, text/event-stream")
            .apply { sessionId?.let { header("Mcp-Session-Id", it) } }
            .post(body.toRequestBody(JSON))
            .build()
        App.http.newCall(req).execute()
    }

    private suspend fun ensureSession() = sessionLock.withLock {
        if (sessionId != null) return@withLock
        val id = ids.getAndIncrement()
        post(McpLogic.request(id, "initialize", McpLogic.initializeParams(BuildConfig.VERSION_NAME))).use { resp ->
            if (resp.code == 401) throw Unauthorized()
            if (!resp.isSuccessful) error("Suno MCP initialize failed (HTTP ${resp.code})")
            sessionId = resp.header("Mcp-Session-Id") ?: ""
            withContext(Dispatchers.IO) { resp.body?.string() }
        }
        post(McpLogic.notification("notifications/initialized")).close()
    }

    /** Call one Suno MCP tool, re-initialising or refreshing the token once if needed. */
    private suspend fun tool(name: String, args: Map<String, Any?> = emptyMap(), retry: Boolean = true): JSONObject {
        check(hasToken) { "Sign in with Suno first (settings)." }
        auth.refreshIfNeeded()
        try {
            ensureSession()
            val id = ids.getAndIncrement()
            val (code, contentType, body) = post(McpLogic.request(id, "tools/call", McpLogic.toolCallParams(name, args)))
                .use { resp ->
                    Triple(resp.code, resp.header("Content-Type"),
                        withContext(Dispatchers.IO) { resp.body?.string().orEmpty() })
                }
            when {
                code == 401 -> throw Unauthorized()
                code == 404 && !sessionId.isNullOrEmpty() -> throw SessionGone()
                code !in 200..299 -> error("Suno $name failed (HTTP $code)")
            }
            val msg = McpLogic.findResponse(body, contentType, id) ?: error("No reply from Suno for $name")
            return McpLogic.toolPayload(msg)
        } catch (e: Unauthorized) {
            sessionId = null
            if (retry && auth.refreshIfNeeded(force = true)) return tool(name, args, retry = false)
            throw IllegalStateException("Suno sign-in expired. Sign in again in settings.")
        } catch (e: SessionGone) {
            sessionId = null
            if (retry) return tool(name, args, retry = false)
            throw IllegalStateException(e.message)
        }
    }

    private fun <T> JSONObject.page(map: (JSONObject) -> T?): Page<T> {
        val arr = optJSONArray("items")
        val items = buildList { if (arr != null) for (i in 0 until arr.length()) map(arr.getJSONObject(i))?.let(::add) }
        return Page(items, optString("next_cursor").ifBlank { null })
    }

    suspend fun song(id: String): Song = Song.fromJson(tool("audio-retrieve", mapOf("id" to id)))

    suspend fun library(cursor: String? = null, limit: Int = 50): Page<Song> =
        tool("library-list", mapOf("limit" to limit, "cursor" to cursor)).page { o ->
            if (o.optString("status") == "complete") Song.fromJson(o) else null
        }

    suspend fun albums(): List<Collection> = allPages("albums-list", emptyMap()) { collection(it) }

    suspend fun playlists(): List<Collection> = allPages("playlists-list", emptyMap()) { collection(it) }

    suspend fun albumSongs(album: Collection): List<Song> =
        allPages("albums-list-clips", mapOf("id" to album.id)) { Song.fromJson(it, album.name) }

    suspend fun playlistSongs(pl: Collection): List<Song> =
        allPages("playlists-list-clips", mapOf("id" to pl.id)) { Song.fromJson(it) }

    private suspend fun <T> allPages(name: String, args: Map<String, Any?>, map: (JSONObject) -> T): List<T> {
        val out = mutableListOf<T>()
        var cursor: String? = null
        do {
            val page = tool(name, args + mapOf("limit" to 50, "cursor" to cursor)).page(map)
            out += page.items
            cursor = page.nextCursor
        } while (cursor != null && out.size < 1000)
        return out
    }

    private fun collection(o: JSONObject) = Collection(
        id = o.getString("id"),
        name = o.optString("name").ifBlank { o.optString("title").ifBlank { "Untitled" } },
        coverUrl = listOf("image_large_url", "image_url", "cover_image_large_url", "cover_image_url")
            .firstNotNullOfOrNull { o.optString(it).ifBlank { null } },
    )

    companion object {
        private val JSON = "application/json".toMediaType()
    }
}
