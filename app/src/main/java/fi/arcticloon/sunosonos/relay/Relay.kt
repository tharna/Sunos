package fi.arcticloon.sunosonos.relay

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import fi.arcticloon.sunosonos.capture.Adts
import fi.arcticloon.sunosonos.capture.LiveStream
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.net.Inet4Address

/**
 * The relay: serves the captured sound to the speaker at /live.aac, like an internet radio
 * station (AAC, with ICY titles when the speaker asks for them). /health is for the app.
 */
class Relay(port: Int) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val who = session.remoteIpAddress ?: "?"
        return when (session.uri) {
            "/health" -> NanoHTTPD.newFixedLengthResponse(Status.OK, "application/json", "{\"ok\":true}")
            "/live.aac" -> {
                val icy = session.headers["icy-metadata"] == "1"
                RelayLog.add("$who ${session.method?.name} /live.aac → 200, listener ${LiveStream.listenerCount + 1}" +
                    if (icy) ", titles" else "")
                NanoHTTPD.newChunkedResponse(Status.OK, "audio/aac", LiveStream.subscribe(icy)).apply {
                    addHeader("icy-name", "Sunos")
                    addHeader("Cache-Control", "no-cache")
                    if (icy) addHeader("icy-metaint", Adts.ICY_METAINT.toString())
                }
            }
            else -> {
                RelayLog.add("$who ${session.method?.name} ${session.uri.take(32)} → 404")
                NanoHTTPD.newFixedLengthResponse(Status.NOT_FOUND, "text/plain", "not found")
            }
        }
    }

    companion object {
        /** This phone's Wi-Fi IPv4 address: what the speaker must reach. */
        fun lanIp(context: Context): String? {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            // Prefer Wi-Fi/Ethernet: with a VPN or mobile data the "active" network can be one
            // the speaker can't reach.
            @Suppress("DEPRECATION")
            val networks = cm.allNetworks.sortedByDescending { n ->
                val caps = cm.getNetworkCapabilities(n)
                when {
                    caps == null -> 0
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 3
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> 0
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

        fun baseUrl(context: Context, port: Int): String? = lanIp(context)?.let { "http://$it:$port" }
    }
}
