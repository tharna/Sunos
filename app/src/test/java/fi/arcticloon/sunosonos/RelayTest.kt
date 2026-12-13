package fi.arcticloon.sunosonos

import fi.arcticloon.sunosonos.relay.Id3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayTest {

    @Test fun id3TagLayout() {
        val tag = Id3.tag("Two Cannot Be Last", "arcticloon", "Eternal Vigil", byteArrayOf(1, 2, 3))
        assertEquals("ID3", String(tag.copyOfRange(0, 3), Charsets.ISO_8859_1))
        assertEquals(3, tag[3].toInt())                      // ID3v2.3
        // syncsafe size in the header equals the bytes after the 10-byte header
        val size = (tag[6].toInt() shl 21) or (tag[7].toInt() shl 14) or (tag[8].toInt() shl 7) or tag[9].toInt()
        assertEquals(tag.size - 10, size)
        val text = String(tag, Charsets.ISO_8859_1)
        assertTrue("TIT2" in text && "TPE1" in text && "TALB" in text && "APIC" in text)
        // title is UTF-16LE after a BOM
        val title = "Two Cannot Be Last".toByteArray(Charsets.UTF_16LE)
        assertTrue(String(tag, Charsets.ISO_8859_1).contains(String(title, Charsets.ISO_8859_1)))
        assertEquals(0, Id3.tag(null, null, null).size)
    }

    @Test fun syncsafe() {
        assertArrayEquals(byteArrayOf(0, 0, 2, 1), Id3.syncsafe(257))
        assertArrayEquals(byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F), Id3.syncsafe(0x0FFFFFFF))
    }

    @Test fun rangesShiftByTagLength() {
        assertNull(Id3.upstreamRange(null, 500))                                     // whole file
        assertNull(Id3.upstreamRange(Id3.parseRange("bytes=0-"), 500))               // from start
        assertNull(Id3.upstreamRange(Id3.parseRange("bytes=200-"), 500))             // inside tag: audio from 0
        assertEquals("bytes=1000-", Id3.upstreamRange(Id3.parseRange("bytes=1500-"), 500))
        assertEquals("bytes=0-499", Id3.upstreamRange(Id3.parseRange("bytes=100-999"), 500))
        assertEquals(1234567L, Id3.totalFromContentRange("bytes 1000-1234566/1234567"))
        assertEquals(-1L, Id3.totalFromContentRange(null))
    }
}
