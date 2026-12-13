package fi.arcticloon.sunosonos.relay

import fi.arcticloon.sunosonos.suno.Song
import java.net.URLEncoder

/** The URL Sonos fetches for a song: relay path plus title/artist/album/cover for its ID3 tag. */
object StreamUrl {
    fun of(base: String, song: Song): String {
        fun e(s: String) = URLEncoder.encode(s, "UTF-8")
        val q = buildList {
            add("t=" + e(song.title))
            add("a=" + e(song.artist))
            song.album?.let { add("al=" + e(it)) }
            song.coverUrl?.let { add("c=" + e(it)) }
        }
        return "$base/stream/${song.id}.mp3?" + q.joinToString("&")
    }
}
