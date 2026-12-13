package fi.arcticloon.sunosonos

import fi.arcticloon.sunosonos.sonos.SonosXml
import fi.arcticloon.sunosonos.suno.Song
import fi.arcticloon.sunosonos.suno.findShortLink
import fi.arcticloon.sunosonos.suno.parseSongId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private val id = "08e40465-a3bb-44f3-920a-74f4fc48c096"

    @Test fun songIds() {
        assertEquals(id, parseSongId(id))
        assertEquals(id, parseSongId("Check this out https://suno.com/song/$id?sh=xyz"))
        assertEquals(id, parseSongId("/stream/$id.mp3"))
        assertNull(parseSongId("https://suno.com/@arcticloon"))
    }

    @Test fun shortShareLinks() {
        assertEquals("https://suno.com/s/Ab3dEf9_xY", findShortLink("Listen to my song! https://suno.com/s/Ab3dEf9_xY"))
        assertEquals("https://suno.com/s/q1W2e3", findShortLink("https://suno.com/s/q1W2e3?ref=share"))
        assertNull(findShortLink("https://suno.com/@arcticloon"))
        assertNull(parseSongId("https://suno.com/s/Ab3dEf9_xY"))
    }

    @Test fun songFromApiJson() {
        val json = JSONObject("""{"id":"$id","title":"Two Cannot Be Last","handle":"arcticloon",
            "cover_image_large_url":"https://cdn1.suno.ai/image_large_$id.jpeg",
            "metadata":{"duration":333.08}}""")
        val s = Song.fromJson(json)
        assertEquals("Two Cannot Be Last", s.title)
        assertEquals("arcticloon", s.artist)
        assertEquals(333.08, s.durationSec!!, 0.001)
    }

    @Test fun didlIsEscapedAndComplete() {
        val song = Song(id, "Fire & Ice <live>", "arcticloon", 333.08, "https://x/a.jpg?a=1&b=2", "Eternal Vigil")
        val didl = SonosXml.didl(song, "http://192.168.1.5:8787/stream/$id.mp3")
        assertTrue("<dc:title>Fire &amp; Ice &lt;live&gt;</dc:title>" in didl)
        assertTrue("duration=\"0:05:33\"" in didl)
        assertTrue("a=1&amp;b=2" in didl)
        assertEquals("Fire & Ice <live>", SonosXml.text(didl, "dc:title"))
        // Inside a SOAP envelope the whole DIDL is escaped once more.
        val env = SonosXml.envelope("urn:x", "AddURIToQueue", listOf("EnqueuedURIMetaData" to didl))
        assertTrue("&lt;dc:title&gt;Fire &amp;amp; Ice" in env)
    }

    @Test fun soapResponse() {
        val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>
            <u:GetVolumeResponse xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">
            <CurrentVolume>23</CurrentVolume></u:GetVolumeResponse></s:Body></s:Envelope>"""
        assertEquals("23", SonosXml.responseValues(xml, "GetVolume")["CurrentVolume"])
    }

    @Test fun zoneGroups() {
        val state = """<ZoneGroupState><ZoneGroups>
            <ZoneGroup Coordinator="RINCON_ARC01400" ID="RINCON_ARC01400:1">
              <ZoneGroupMember UUID="RINCON_ARC01400" Location="http://192.168.1.40:1400/xml/device_description.xml" ZoneName="Living Room"/>
              <ZoneGroupMember UUID="RINCON_SUB01400" Location="http://192.168.1.41:1400/xml/device_description.xml" ZoneName="Living Room" Invisible="1"/>
            </ZoneGroup>
            <ZoneGroup Coordinator="RINCON_ONE01400" ID="RINCON_ONE01400:2">
              <ZoneGroupMember UUID="RINCON_ONE01400" Location="http://192.168.1.42:1400/xml/device_description.xml" ZoneName="Bedroom"/>
            </ZoneGroup></ZoneGroups></ZoneGroupState>"""
        val rooms = SonosXml.parseZoneGroupState(state)
        assertEquals(listOf("Bedroom", "Living Room"), rooms.map { it.name })
        val arc = rooms.first { it.name == "Living Room" }
        assertEquals("192.168.1.40", arc.coordinatorIp)
        assertEquals("RINCON_ARC01400", arc.coordinatorUuid)
    }
}
