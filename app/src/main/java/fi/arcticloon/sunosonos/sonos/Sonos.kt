package fi.arcticloon.sunosonos.sonos

import android.content.Context
import android.net.wifi.WifiManager
import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.suno.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException

private const val AVT = "urn:schemas-upnp-org:service:AVTransport:1"
private const val AVT_PATH = "/MediaRenderer/AVTransport/Control"
private const val RC = "urn:schemas-upnp-org:service:RenderingControl:1"
private const val RC_PATH = "/MediaRenderer/RenderingControl/Control"
private const val ZGT = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
private const val ZGT_PATH = "/ZoneGroupTopology/Control"

/** Local-network Sonos control over UPnP/SOAP (the same protocol SoCo uses). */
class Sonos(private val context: Context) {

    /** Find one speaker via SSDP, then ask it for the whole household's rooms. */
    suspend fun discoverRooms(timeoutMs: Int = 3000): List<Room> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("sonos-discovery").apply { setReferenceCounted(false); acquire() }
        val ips = mutableSetOf<String>()
        try {
            MulticastSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.bind(null)
                socket.soTimeout = 500
                val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\nMX: 1\r\n" +
                    "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n").toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { socket.send(DatagramPacket(msg, msg.size, group, 1900)) }
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        val text = String(p.data, 0, p.length)
                        if ("Sonos" in text || "ZonePlayer" in text) ips += p.address.hostAddress!!
                    } catch (_: SocketTimeoutException) {
                        // 0.5 s of silence after at least one answer: one speaker is enough,
                        // because it reports the whole household.
                        if (ips.isNotEmpty()) break
                    }
                }
            }
        } finally {
            lock.release()
        }
        for (ip in ips) {
            runCatching {
                val state = soap(ip, ZGT_PATH, ZGT, "GetZoneGroupState")["ZoneGroupState"].orEmpty()
                val rooms = SonosXml.parseZoneGroupState(state)
                if (rooms.isNotEmpty()) return@withContext rooms
            }
        }
        emptyList()
    }

    /** Replace the queue with these songs and start playing (or append with [append]). */
    suspend fun playSongs(room: Room, songs: List<Song>, uriFor: (Song) -> String, append: Boolean = false) =
        withContext(Dispatchers.IO) {
            require(songs.isNotEmpty()) { "Nothing to play" }
            val ip = room.coordinatorIp
            if (!append) soap(ip, AVT_PATH, AVT, "RemoveAllTracksFromQueue", "InstanceID" to "0")
            for (song in songs) {
                val uri = uriFor(song)
                soap(ip, AVT_PATH, AVT, "AddURIToQueue",
                    "InstanceID" to "0",
                    "EnqueuedURI" to uri,
                    "EnqueuedURIMetaData" to SonosXml.didl(song, uri),
                    "DesiredFirstTrackNumberEnqueued" to "0",
                    "EnqueueAsNext" to "0")
            }
            if (!append) {
                soap(ip, AVT_PATH, AVT, "SetAVTransportURI",
                    "InstanceID" to "0",
                    "CurrentURI" to "x-rincon-queue:${room.coordinatorUuid}#0",
                    "CurrentURIMetaData" to "")
                soap(ip, AVT_PATH, AVT, "Seek", "InstanceID" to "0", "Unit" to "TRACK_NR", "Target" to "1")
                play(room)
            }
        }

    /** Play a live stream (capture mode) as a radio station. */
    suspend fun playStream(room: Room, uri: String, title: String) = withContext(Dispatchers.IO) {
        soap(room.coordinatorIp, AVT_PATH, AVT, "SetAVTransportURI",
            "InstanceID" to "0", "CurrentURI" to uri, "CurrentURIMetaData" to SonosXml.didlRadio(title))
        soap(room.coordinatorIp, AVT_PATH, AVT, "Play", "InstanceID" to "0", "Speed" to "1")
        Unit
    }

    /** The URI the speaker is currently playing (to see whether it's still on our live stream). */
    suspend fun currentUri(room: Room): String? = withContext(Dispatchers.IO) {
        soap(room.coordinatorIp, AVT_PATH, AVT, "GetMediaInfo", "InstanceID" to "0")["CurrentURI"]
    }

    suspend fun play(room: Room) = avt(room, "Play", "Speed" to "1")
    suspend fun pause(room: Room) = avt(room, "Pause")
    suspend fun stopPlayback(room: Room) = avt(room, "Stop")
    suspend fun next(room: Room) = avt(room, "Next")
    suspend fun previous(room: Room) = avt(room, "Previous")

    suspend fun setVolume(room: Room, volume: Int) = withContext(Dispatchers.IO) {
        soap(room.coordinatorIp, RC_PATH, RC, "SetVolume",
            "InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to "${volume.coerceIn(0, 100)}")
        Unit
    }

    suspend fun nowPlaying(room: Room): NowPlaying = withContext(Dispatchers.IO) {
        val ip = room.coordinatorIp
        val pos = soap(ip, AVT_PATH, AVT, "GetPositionInfo", "InstanceID" to "0")
        val state = soap(ip, AVT_PATH, AVT, "GetTransportInfo", "InstanceID" to "0")["CurrentTransportState"]
        val vol = runCatching {
            soap(ip, RC_PATH, RC, "GetVolume", "InstanceID" to "0", "Channel" to "Master")["CurrentVolume"]?.toInt()
        }.getOrNull()
        val meta = pos["TrackMetaData"].orEmpty().takeUnless { it.isBlank() || it == "NOT_IMPLEMENTED" }
        val art = meta?.let { SonosXml.text(it, "upnp:albumArtURI") }?.let {
            if (it.startsWith("/")) "http://$ip:1400$it" else it
        }
        NowPlaying(
            trackUri = pos["TrackURI"],
            title = meta?.let { SonosXml.text(it, "dc:title") },
            artist = meta?.let { SonosXml.text(it, "dc:creator") },
            artUrl = art,
            playing = state == "PLAYING" || state == "TRANSITIONING",
            volume = vol,
        )
    }

    private suspend fun avt(room: Room, action: String, vararg extra: Pair<String, String>) =
        withContext(Dispatchers.IO) {
            soap(room.coordinatorIp, AVT_PATH, AVT, action, "InstanceID" to "0", *extra)
            Unit
        }

    private fun soap(ip: String, path: String, service: String, action: String,
                     vararg args: Pair<String, String>): Map<String, String> {
        val body = SonosXml.envelope(service, action, args.toList())
            .toRequestBody("text/xml; charset=\"utf-8\"".toMediaType())
        val req = Request.Builder().url("http://$ip:1400$path")
            .header("SOAPACTION", "\"$service#$action\"")
            .post(body).build()
        App.http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val code = runCatching { SonosXml.text(text, "errorCode") }.getOrNull()
                error("Sonos $action failed (HTTP ${resp.code}${code?.let { ", UPnP error $it" } ?: ""})")
            }
            return SonosXml.responseValues(text, action)
        }
    }
}
