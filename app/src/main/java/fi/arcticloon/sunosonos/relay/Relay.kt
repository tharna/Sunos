package fi.arcticloon.sunosonos.relay

import android.content.Context
import android.net.ConnectivityManager
import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.Settings
import fi.arcticloon.sunosonos.suno.Endpoints
import fi.arcticloon.sunosonos.suno.parseSongId
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.Response.Status
import okhttp3.Request
import java.io.IOException
import java.net.Inet4Address

/**
 * Stream relay inside the app. Sonos speakers can play any HTTP URL but can't send an
 * Authorization header, so they fetch http://<phone>:8787/stream/<id>.mp3 from here.
 * The relay adds the Suno token, passes Range through (so seeking works), and streams
 * the audio without storing it. If the API refuses a song, it falls back to the public CDN.
 *
 * When the URL carries ?t=&a=&al=&c= (title, artist, album, cover URL), the relay puts an
 * ID3 tag in front of the audio so the Sonos app shows the real title instead of the file
 * name. Byte ranges are shifted by the tag's length, so seeking still works.
 */
class Relay(
    port: Int,
    private val settings: Settings,
    /** Called before using the token, so an expiring sign-in is refreshed first. */
    private val beforeApi: () -> Unit = {},
) : NanoHTTPD(port) {

    private val passHeaders = listOf("Content-Range", "Accept-Ranges", "Last-Modified", "ETag")

    fun upstreams(id: String): List<Pair<String, String?>> = buildList {
        if (settings.accessToken.isNotBlank()) {
            add(settings.apiBase + Endpoints.STREAM.format(id) to "Bearer ${settings.accessToken}")
        }
        add("${settings.sunoCdnBase}/$id.mp3" to null)
    }

    /** Recent tags by request metadata; Sonos makes several range requests per track. */
    private val tagCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 24
    }

    /** ID3 tag for this request's ?t=&a=&al=&c= metadata (empty if none was given). */
    private fun tagFor(p: Map<String, String>): ByteArray {
        val key = listOf("t", "a", "al", "c").joinToString("\u0000") { p[it].orEmpty() }
        if (key.isBlank() || key == "\u0000\u0000\u0000") return ByteArray(0)
        synchronized(tagCache) { tagCache[key]?.let { return it } }
        val cover = p["c"]?.let { url ->
            runCatching {
                App.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    r.body?.takeIf { r.isSuccessful && it.contentLength() in 1..2_000_000 }?.bytes()
                }
            }.getOrNull()
        }
        val tag = Id3.tag(p["t"], p["a"], p["al"], cover)
        synchronized(tagCache) { tagCache[key] = tag }
        return tag
    }

    override fun serve(session: IHTTPSession): Response {
        val who = session.remoteIpAddress ?: "?"
        val range = session.headers["range"] ?: "-"
        val method = session.method?.name ?: "?"
        return try {
            serveInner(session).also { r ->
                if (session.uri != "/health") {
                    RelayLog.add("$who $method ${session.uri.take(24)}… range=$range → ${r.status.requestStatus}" +
                        (lastUpstream?.let { " (suno: $it)" } ?: ""))
                }
            }
        } catch (e: Throwable) {
            RelayLog.add("$who $method ${session.uri.take(24)}… ✗ ${e.javaClass.simpleName}: ${e.message}")
            NanoHTTPD.newFixedLengthResponse(Status.INTERNAL_ERROR, "text/plain", "relay error: ${e.message}")
        }
    }

    /** Suno API's last error body, shown in settings. */
    @Volatile var lastApiError: String? = null
        private set

    /** What the last upstream attempt(s) returned, e.g. "api 200" or "api 401, cdn 403". */
    @Volatile private var lastUpstream: String? = null

    private fun serveInner(session: IHTTPSession): Response {
        val path = session.uri
        if (path == "/live.aac") {
            // Capture mode: live AAC of Suno's player on this phone, like an internet radio station.
            val icy = session.headers["icy-metadata"] == "1"
            lastUpstream = "live, ${fi.arcticloon.sunosonos.capture.LiveStream.listenerCount + 1} listener(s)" + if (icy) ", titles" else ""
            return NanoHTTPD.newChunkedResponse(Status.OK, "audio/aac",
                fi.arcticloon.sunosonos.capture.LiveStream.subscribe(icy)).apply {
                addHeader("icy-name", "Sunos")
                addHeader("Cache-Control", "no-cache")
                if (icy) addHeader("icy-metaint", fi.arcticloon.sunosonos.capture.Adts.ICY_METAINT.toString())
            }
        }
        if (path == "/health") {
            return NanoHTTPD.newFixedLengthResponse(Status.OK, "application/json", "{\"ok\":true}")
        }
        val id = (if (path.startsWith("/stream/")) parseSongId(path) else null)
            ?: return NanoHTTPD.newFixedLengthResponse(Status.NOT_FOUND, "text/plain", "not found")

        val params = session.parameters.mapValues { it.value.firstOrNull().orEmpty() }.filterValues { it.isNotBlank() }
        val tag = tagFor(params)
        val T = tag.size
        // NanoHTTPD lower-cases incoming header names.
        val clientRange = Id3.parseRange(session.headers["range"])
        val upRange = when {
            T == 0 -> session.headers["range"]
            clientRange?.end != null && clientRange.end < T -> "bytes=0-0"   // only tag bytes wanted
            else -> Id3.upstreamRange(clientRange, T)
        }

        if (settings.accessToken.isNotBlank()) runCatching(beforeApi)
        val tried = mutableListOf<String>()
        lastUpstream = null
        for ((url, auth) in upstreams(id)) {
            val which = if (auth != null) "api" else "cdn"
            val req = Request.Builder().url(url).apply {
                upRange?.let { header("Range", it) }
                auth?.let { header("Authorization", it) }
            }.build()
            val resp = try {
                App.http.newCall(req).execute()
            } catch (e: IOException) {
                tried += "$which ${e.javaClass.simpleName}"
                lastUpstream = tried.joinToString(", ")
                continue
            }
            val body = resp.body
            val type = resp.header("Content-Type").orEmpty()
            tried += "$which ${resp.code} ${type.substringBefore(';')}".trim()
            lastUpstream = tried.joinToString(", ")
            // Anything that isn't audio (e.g. a JSON error with status 200) counts as a failure.
            if ((resp.code != 200 && resp.code != 206) || body == null ||
                (type.isNotBlank() && !type.startsWith("audio") && !type.startsWith("application/octet-stream"))) {
                // Keep Suno's reason (first bytes of the error body) so it shows in the relay log.
                if (which == "api") {
                    val reason = runCatching { body?.source()?.let { it.request(400); it.buffer.snapshot().utf8() } }
                        .getOrNull().orEmpty().replace(Regex("\\s+"), " ").take(240)
                    if (reason.isNotBlank()) {
                        tried[tried.lastIndex] = tried.last() + " «$reason»"
                        lastUpstream = tried.joinToString(", ")
                        lastApiError = reason
                    }
                }
                resp.close()
                continue
            }
            val mime = resp.header("Content-Type")?.takeIf { it.startsWith("audio") } ?: "audio/mpeg"
            if (T == 0) return passThrough(resp, body, mime)

            val audioTotal = if (resp.code == 206) Id3.totalFromContentRange(resp.header("Content-Range"))
            else body.contentLength()
            if (audioTotal < 0) {
                // Unknown length: no ranges possible; send tag + whole stream.
                val stream = java.io.SequenceInputStream(tag.inputStream(), body.byteStream())
                return NanoHTTPD.newChunkedResponse(Status.OK, mime, stream)
            }
            val total = audioTotal + T
            val start = clientRange?.start ?: 0
            if (start >= total) {
                resp.close()
                return NanoHTTPD.newFixedLengthResponse(Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                    .apply { addHeader("Content-Range", "bytes */$total") }
            }
            val end = minOf(clientRange?.end ?: (total - 1), total - 1)

            val tagPart = if (start < T) tag.copyOfRange(start.toInt(), minOf(T.toLong(), end + 1).toInt()) else ByteArray(0)
            val audioStart = maxOf(0L, start - T)
            val audioLen = if (end >= T) end - T - audioStart + 1 else 0L
            val audio: java.io.InputStream = if (audioLen > 0) {
                val raw = body.byteStream()
                // If Suno ignored our Range (200), skip to where the client wants to be.
                if (resp.code == 200 && audioStart > 0) raw.skipFully(audioStart)
                LimitedInputStream(raw, audioLen)
            } else {
                resp.close()
                java.io.ByteArrayInputStream(ByteArray(0))
            }
            val out = NanoHTTPD.newFixedLengthResponse(
                if (clientRange != null) Status.PARTIAL_CONTENT else Status.OK, mime,
                java.io.SequenceInputStream(tagPart.inputStream(), audio), end - start + 1,
            )
            out.addHeader("Accept-Ranges", "bytes")
            if (clientRange != null) out.addHeader("Content-Range", "bytes $start-$end/$total")
            return out
        }
        return NanoHTTPD.newFixedLengthResponse(
            Status.SERVICE_UNAVAILABLE, "text/plain", "Suno did not return audio for this song"
        )
    }

    private fun passThrough(resp: okhttp3.Response, body: okhttp3.ResponseBody, mime: String): Response {
        val status = if (resp.code == 206) Status.PARTIAL_CONTENT else Status.OK
        val length = body.contentLength()
        // Closing this stream (NanoHTTPD does when done or when Sonos hangs up) releases the upstream call.
        val stream = body.byteStream()
        val out = if (length >= 0) NanoHTTPD.newFixedLengthResponse(status, mime, stream, length)
        else NanoHTTPD.newChunkedResponse(status, mime, stream)
        passHeaders.forEach { h -> resp.header(h)?.let { out.addHeader(h, it) } }
        return out
    }

    private fun java.io.InputStream.skipFully(n: Long) {
        var left = n
        while (left > 0) {
            val skipped = skip(left)
            if (skipped <= 0) { if (read() < 0) return; left-- } else left -= skipped
        }
    }

    /** Reads at most [limit] bytes, then reports end of stream; closing closes the source. */
    private class LimitedInputStream(private val src: java.io.InputStream, private var limit: Long) : java.io.InputStream() {
        override fun read(): Int = if (limit <= 0) -1 else src.read().also { if (it >= 0) limit-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (limit <= 0) return -1
            val n = src.read(b, off, minOf(len.toLong(), limit).toInt())
            if (n > 0) limit -= n
            return n
        }
        override fun close() = src.close()
    }

    companion object {
        /** This phone's IPv4 address on the current (Wi-Fi) network: what the Arc must reach. */
        fun lanIp(context: Context): String? {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            // Prefer the Wi-Fi (or Ethernet) network: with a VPN or mobile data the "active"
            // network can be one the speaker can't reach.
            @Suppress("DEPRECATION")
            val networks = cm.allNetworks.sortedByDescending { n ->
                val caps = cm.getNetworkCapabilities(n)
                when {
                    caps == null -> 0
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> 3
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) -> 0
                    else -> 1
                }
            }
            for (n in networks) {
                val ip = cm.getLinkProperties(n)?.linkAddresses?.map { it.address }
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }?.hostAddress
                if (ip != null) return ip
            }
            return null
        }

        fun baseUrl(context: Context, settings: Settings): String? =
            if (settings.builtInRelay) lanIp(context)?.let { "http://$it:${settings.relayPort}" }
            else settings.externalRelayUrl.ifBlank { null }
    }
}
