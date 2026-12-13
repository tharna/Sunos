package fi.arcticloon.sunosonos.relay

import java.io.ByteArrayOutputStream

/**
 * Builds an ID3v2.3 tag (title, artist, album, cover) to put in front of a Suno MP3.
 * Sonos reads a plain-http track's own tags for its title, and Suno's files carry none,
 * so without this the Sonos app shows the file name. Pure Kotlin, unit-testable.
 */
object Id3 {

    fun tag(title: String?, artist: String?, album: String?, coverJpeg: ByteArray? = null): ByteArray {
        val frames = ByteArrayOutputStream()
        title?.let { frames.write(textFrame("TIT2", it)) }
        artist?.let { frames.write(textFrame("TPE1", it)) }
        album?.let { frames.write(textFrame("TALB", it)) }
        coverJpeg?.let { frames.write(apicFrame(it)) }
        val body = frames.toByteArray()
        if (body.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
        out.write(syncsafe(body.size))
        out.write(body)
        return out.toByteArray()
    }

    /** Text frame, UTF-16 with BOM (encoding 1) so any title survives. */
    private fun textFrame(id: String, text: String): ByteArray {
        val content = ByteArrayOutputStream()
        content.write(1)
        content.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        content.write(text.toByteArray(Charsets.UTF_16LE))
        return frame(id, content.toByteArray())
    }

    private fun apicFrame(jpeg: ByteArray): ByteArray {
        val content = ByteArrayOutputStream()
        content.write(0)                                   // ISO-8859-1 for mime/description
        content.write("image/jpeg".toByteArray(Charsets.ISO_8859_1)); content.write(0)
        content.write(3)                                   // picture type: front cover
        content.write(0)                                   // empty description
        content.write(jpeg)
        return frame("APIC", content.toByteArray())
    }

    private fun frame(id: String, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf((content.size ushr 24).toByte(), (content.size ushr 16).toByte(),
            (content.size ushr 8).toByte(), content.size.toByte()))   // v2.3: plain 32-bit size
        out.write(byteArrayOf(0, 0))
        out.write(content)
        return out.toByteArray()
    }

    fun syncsafe(n: Int): ByteArray = byteArrayOf(
        ((n ushr 21) and 0x7F).toByte(), ((n ushr 14) and 0x7F).toByte(),
        ((n ushr 7) and 0x7F).toByte(), (n and 0x7F).toByte(),
    )

    /** A byte range as asked for by "Range: bytes=S-" or "bytes=S-E" (single range only). */
    data class ByteRange(val start: Long, val end: Long?)

    fun parseRange(header: String?): ByteRange? {
        val m = Regex("""bytes=(\d+)-(\d*)""").find(header ?: return null) ?: return null
        return ByteRange(m.groupValues[1].toLong(), m.groupValues[2].ifEmpty { null }?.toLong())
    }

    /**
     * Map a client range on (tag + audio) to the audio range to ask Suno for.
     * Returns the upstream Range header value, or null when the whole file is wanted.
     */
    fun upstreamRange(client: ByteRange?, tagLen: Int): String? {
        if (client == null) return null
        val start = (client.start - tagLen).coerceAtLeast(0)
        val end = client.end?.let { (it - tagLen).coerceAtLeast(0) }
        return if (start == 0L && end == null) null else "bytes=$start-${end ?: ""}"
    }

    /** Total length from "bytes a-b/total", or -1. */
    fun totalFromContentRange(header: String?): Long =
        header?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1
}
