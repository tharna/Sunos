package fi.arcticloon.sunosonos.suno

import org.json.JSONObject

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Double?,
    val coverUrl: String?,
    val album: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject, album: String? = null): Song {
            val meta = o.optJSONObject("metadata")
            val duration = meta?.optDouble("duration")?.takeUnless { it.isNaN() }
            return Song(
                id = o.getString("id"),
                title = o.optString("title").ifBlank { "Untitled" },
                artist = o.optString("display_name").ifBlank { o.optString("handle").ifBlank { "Suno" } },
                durationSec = duration,
                coverUrl = o.optString("cover_image_large_url").ifBlank { o.optString("cover_image_url") }
                    .ifBlank { null },
                album = album,
            )
        }

        /** Placeholder when only the id is known (no token / metadata lookup failed). */
        fun bare(id: String) = Song(id, "Suno ${id.take(8)}", "Suno", null, null)
    }
}

/** An album or playlist. */
data class Collection(val id: String, val name: String, val coverUrl: String?, val count: Int? = null)

data class Page<T>(val items: List<T>, val nextCursor: String?)

private val UUID_RE =
    Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

/** Accept a bare id or any text containing a suno.com song URL; return the clip id. */
fun parseSongId(text: String): String? = UUID_RE.find(text)?.value?.lowercase()

private val SHORT_LINK_RE =
    Regex("""https?://(?:www\.|app\.)?suno\.(?:com|ai)/s/[A-Za-z0-9_-]+""", RegexOption.IGNORE_CASE)

/** The short share link (suno.com/s/AbC123) the Suno app shares, if the text has one. */
fun findShortLink(text: String): String? = SHORT_LINK_RE.find(text)?.value
