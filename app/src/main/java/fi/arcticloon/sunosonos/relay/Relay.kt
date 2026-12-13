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

    override fun serve(session: IHTTPSession): Response {
        val path = session.uri
        if (path == "/health") {
            return NanoHTTPD.newFixedLengthResponse(Status.OK, "application/json", "{\"ok\":true}")
        }
        val id = (if (path.startsWith("/stream/")) parseSongId(path) else null)
            ?: return NanoHTTPD.newFixedLengthResponse(Status.NOT_FOUND, "text/plain", "not found")

        // NanoHTTPD lower-cases incoming header names.
        val range = session.headers["range"]

        if (settings.accessToken.isNotBlank()) runCatching(beforeApi)
        for ((url, auth) in upstreams(id)) {
            val req = Request.Builder().url(url).apply {
                range?.let { header("Range", it) }
                auth?.let { header("Authorization", it) }
            }.build()
            val resp = try {
                App.http.newCall(req).execute()
            } catch (e: IOException) {
                continue
            }
            if (resp.code != 200 && resp.code != 206) {
                resp.close()
                continue
            }
            val body = resp.body
            if (body == null) {
                resp.close()
                continue
            }
            val status = if (resp.code == 206) Status.PARTIAL_CONTENT else Status.OK
            val mime = resp.header("Content-Type") ?: "audio/mpeg"
            val length = body.contentLength()
            // Closing this stream (NanoHTTPD does when done or when Sonos hangs up) releases the upstream call.
            val stream = body.byteStream()
            val out = if (length >= 0) {
                NanoHTTPD.newFixedLengthResponse(status, mime, stream, length)
            } else {
                NanoHTTPD.newChunkedResponse(status, mime, stream)
            }
            passHeaders.forEach { h -> resp.header(h)?.let { out.addHeader(h, it) } }
            return out
        }
        return NanoHTTPD.newFixedLengthResponse(
            Status.SERVICE_UNAVAILABLE, "text/plain", "Suno did not return audio for this song"
        )
    }

    companion object {
        /** This phone's IPv4 address on the current (Wi-Fi) network: what the Arc must reach. */
        fun lanIp(context: Context): String? {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val props = cm.getLinkProperties(cm.activeNetwork) ?: return null
            return props.linkAddresses.map { it.address }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }

        fun baseUrl(context: Context, settings: Settings): String? =
            if (settings.builtInRelay) lanIp(context)?.let { "http://$it:${settings.relayPort}" }
            else settings.externalRelayUrl.ifBlank { null }
    }
}
