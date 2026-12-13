package fi.arcticloon.sunosonos.suno

import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/**
 * Suno API client.
 *
 * Only GET /v0/audio/{id}/stream is confirmed from Suno's API docs. The other paths
 * follow the same /v0 pattern but are guesses: check them against Suno's API reference
 * and fix them here. Nothing else in the app needs to change.
 */
object Endpoints {
    const val AUDIO = "/v0/audio/%s"                    // VERIFY
    const val STREAM = "/v0/audio/%s/stream"            // confirmed
    const val LIBRARY = "/v0/library"                   // VERIFY
    const val ALBUMS = "/v0/albums"                     // VERIFY
    const val ALBUM_CLIPS = "/v0/albums/%s/clips"       // VERIFY
    const val PLAYLISTS = "/v0/playlists"               // VERIFY
    const val PLAYLIST_CLIPS = "/v0/playlists/%s/clips" // VERIFY
}

class SunoClient(private val settings: Settings) {

    val hasToken get() = settings.sunoToken.isNotBlank()

    private suspend fun get(path: String, params: Map<String, String> = emptyMap()): JSONObject =
        withContext(Dispatchers.IO) {
            check(hasToken) { "Add your Suno token in Settings first." }
            val url = (settings.sunoApiBase + path).toHttpUrl().newBuilder().apply {
                params.forEach { (k, v) -> addQueryParameter(k, v) }
            }.build()
            val req = Request.Builder().url(url)
                .header("Authorization", "Bearer ${settings.sunoToken}")
                .build()
            App.http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Suno API ${resp.code} on $path")
                JSONObject(body)
            }
        }

    private fun cursorParams(cursor: String?, limit: Int) =
        buildMap { put("limit", "$limit"); if (cursor != null) put("cursor", cursor) }

    private fun <T> JSONObject.page(map: (JSONObject) -> T?): Page<T> {
        val arr = optJSONArray("items")
        val items = buildList { if (arr != null) for (i in 0 until arr.length()) map(arr.getJSONObject(i))?.let(::add) }
        return Page(items, optString("next_cursor").ifBlank { null })
    }

    suspend fun song(id: String): Song = Song.fromJson(get(Endpoints.AUDIO.format(id)))

    suspend fun library(cursor: String? = null, limit: Int = 50): Page<Song> =
        get(Endpoints.LIBRARY, cursorParams(cursor, limit)).page { o ->
            if (o.optString("status") == "complete") Song.fromJson(o) else null
        }

    suspend fun albums(): List<Collection> = get(Endpoints.ALBUMS, mapOf("limit" to "50")).page(::collection).items

    suspend fun playlists(): List<Collection> = get(Endpoints.PLAYLISTS, mapOf("limit" to "50")).page(::collection).items

    suspend fun albumSongs(album: Collection): List<Song> = allPages(Endpoints.ALBUM_CLIPS.format(album.id), album.name)

    suspend fun playlistSongs(pl: Collection): List<Song> = allPages(Endpoints.PLAYLIST_CLIPS.format(pl.id), null)

    private suspend fun allPages(path: String, album: String?): List<Song> {
        val out = mutableListOf<Song>()
        var cursor: String? = null
        do {
            val page = get(path, cursorParams(cursor, 50)).page { Song.fromJson(it, album) }
            out += page.items
            cursor = page.nextCursor
        } while (cursor != null)
        return out
    }

    private fun collection(o: JSONObject) = Collection(
        id = o.getString("id"),
        name = o.optString("name").ifBlank { o.optString("title").ifBlank { "Untitled" } },
        coverUrl = o.optString("image_url").ifBlank { o.optString("cover_image_url") }.ifBlank { null },
    )
}
