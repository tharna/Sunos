package fi.arcticloon.sunosonos.sonos

import fi.arcticloon.sunosonos.suno.Song
import org.w3c.dom.Element
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Pure XML helpers for Sonos UPnP. No Android dependencies, so it's unit-testable. */
object SonosXml {

    fun esc(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> append(c)
        }
    }

    fun hms(seconds: Double?): String? = seconds?.toInt()?.let { s ->
        "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    }

    /** DIDL-Lite metadata so the Sonos app shows title, artist, album and cover art. */
    fun didl(song: Song, uri: String): String {
        val duration = hms(song.durationSec)?.let { " duration=\"$it\"" } ?: ""
        return buildString {
            append("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
            append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" ")
            append("xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" ")
            append("xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">")
            append("<item id=\"suno:${esc(song.id)}\" parentID=\"suno\" restricted=\"true\">")
            append("<dc:title>${esc(song.title)}</dc:title>")
            append("<dc:creator>${esc(song.artist)}</dc:creator>")
            song.album?.let { append("<upnp:album>${esc(it)}</upnp:album>") }
            song.coverUrl?.let { append("<upnp:albumArtURI>${esc(it)}</upnp:albumArtURI>") }
            append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
            append("<res protocolInfo=\"http-get:*:audio/mpeg:*\"$duration>${esc(uri)}</res>")
            append("<desc id=\"cdudn\" nameSpace=\"urn:schemas-rinconnetworks-com:metadata-1-0/\">")
            append("RINCON_AssociatedZPUDN</desc>")
            append("</item></DIDL-Lite>")
        }
    }

    /** Metadata for a live stream, so Sonos treats it as a radio station. */
    fun didlRadio(title: String): String =
        "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" " +
            "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" " +
            "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">" +
            "<item id=\"sunos-live\" parentID=\"-1\" restricted=\"true\">" +
            "<dc:title>${esc(title)}</dc:title>" +
            "<upnp:class>object.item.audioItem.audioBroadcast</upnp:class>" +
            "<desc id=\"cdudn\" nameSpace=\"urn:schemas-rinconnetworks-com:metadata-1-0/\">SA_RINCON65031_</desc>" +
            "</item></DIDL-Lite>"

    /** The URI Sonos gets for the live stream, in the chosen style. */
    fun liveUri(httpUrl: String, style: String): String = when (style) {
        "aac" -> "aac://$httpUrl"
        "http" -> httpUrl
        else -> "x-rincon-mp3radio://" + httpUrl.removePrefix("http://")
    }

    fun envelope(serviceType: String, action: String, args: List<Pair<String, String>>): String =
        buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
            append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
            append("<u:$action xmlns:u=\"$serviceType\">")
            for ((k, v) in args) append("<$k>${esc(v)}</$k>")
            append("</u:$action></s:Body></s:Envelope>")
        }

    private fun parse(xml: String) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
    }.newDocumentBuilder().parse(InputSource(StringReader(xml)))

    /** Text of the first element with this (prefixed or plain) tag name, or null. */
    fun text(xml: String, tag: String): String? {
        if (xml.isBlank()) return null
        val nodes = parse(xml).getElementsByTagName(tag)
        return if (nodes.length > 0) nodes.item(0).textContent else null
    }

    /** All SOAP response values, keyed by element name. */
    fun responseValues(xml: String, action: String): Map<String, String> {
        val doc = parse(xml)
        val list = doc.getElementsByTagName("u:${action}Response")
        if (list.length == 0) return emptyMap()
        val out = mutableMapOf<String, String>()
        val kids = list.item(0).childNodes
        for (i in 0 until kids.length) {
            val n = kids.item(i)
            if (n is Element) out[n.tagName] = n.textContent
        }
        return out
    }

    /** Parse ZoneGroupState into visible rooms with their group coordinator. */
    fun parseZoneGroupState(xml: String): List<Room> {
        val doc = parse(xml)
        val rooms = mutableListOf<Room>()
        val groups = doc.getElementsByTagName("ZoneGroup")
        for (g in 0 until groups.length) {
            val group = groups.item(g) as Element
            val coordUuid = group.getAttribute("Coordinator")
            val members = group.getElementsByTagName("ZoneGroupMember")
            val parsed = (0 until members.length).map { members.item(it) as Element }.map {
                Triple(it.getAttribute("UUID"), it.getAttribute("ZoneName"), it)
            }
            val coordIp = parsed.firstOrNull { it.first == coordUuid }?.third
                ?.getAttribute("Location")?.let(::hostOf)
            for ((uuid, name, el) in parsed) {
                if (el.getAttribute("Invisible") == "1") continue  // subs/surrounds
                val ip = hostOf(el.getAttribute("Location")) ?: continue
                rooms += Room(name, uuid, ip, coordUuid, coordIp ?: ip)
            }
        }
        return rooms.distinctBy { it.uuid }.sortedBy { it.name }
    }

    fun hostOf(location: String): String? =
        Regex("^https?://([^:/]+)").find(location)?.groupValues?.get(1)
}

data class Room(
    val name: String,
    val uuid: String,
    val ip: String,
    val coordinatorUuid: String,
    val coordinatorIp: String,
)

data class NowPlaying(
    /** Lets the app show its own title/cover: Sonos reads plain http tracks' tags, not our metadata. */
    val trackUri: String? = null,
    val title: String?,
    val artist: String?,
    val artUrl: String?,
    val playing: Boolean,
    val volume: Int?,
)
