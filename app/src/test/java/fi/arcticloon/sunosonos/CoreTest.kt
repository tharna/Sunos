package fi.arcticloon.sunosonos

import fi.arcticloon.sunosonos.sonos.SonosXml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {

    @Test fun radioDidlAndLiveUri() {
        val didl = SonosXml.didlRadio("Sunos & co")
        assertTrue("object.item.audioItem.audioBroadcast" in didl)
        assertTrue("<dc:title>Sunos &amp; co</dc:title>" in didl)
        assertEquals("x-rincon-mp3radio://192.168.1.5:8787/live.aac", SonosXml.liveUri("http://192.168.1.5:8787/live.aac", "mp3radio"))
        assertEquals("aac://http://192.168.1.5:8787/live.aac", SonosXml.liveUri("http://192.168.1.5:8787/live.aac", "aac"))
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

