package fi.arcticloon.sunosonos.suno

import fi.arcticloon.sunosonos.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Turn shared text into a Suno song id. Full links (suno.com/song/<id>) contain the id;
 * short share links (suno.com/s/AbC123) are followed: the redirect target, or failing
 * that the song page itself (its audio/cover URLs), carries the id.
 */
suspend fun resolveSongId(text: String): String? {
    parseSongId(text)?.let { return it }
    val short = findShortLink(text) ?: return null
    return withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(short)
                .header("User-Agent", "Mozilla/5.0 (Android) Sunos")
                .build()
            App.http.newCall(req).execute().use { resp ->
                parseSongId(resp.request.url.toString())
                    ?: resp.body?.source()?.let { src ->
                        src.request(512 * 1024)  // the id appears early in the page head
                        parseSongId(src.buffer.snapshot().utf8())
                    }
            }
        }.getOrNull()
    }
}
