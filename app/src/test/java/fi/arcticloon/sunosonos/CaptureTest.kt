package fi.arcticloon.sunosonos

import fi.arcticloon.sunosonos.capture.Adts
import fi.arcticloon.sunosonos.capture.LiveStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureTest {

    @Test fun adtsHeader() {
        // 48 kHz stereo AAC-LC, 371-byte payload -> frame length 378
        val h = Adts.header(371)
        assertEquals(7, h.size)
        assertEquals(0xFF, h[0].toInt() and 0xFF)
        assertEquals(0xF1, h[1].toInt() and 0xFF)
        assertEquals(1, (h[2].toInt() and 0xC0) shr 6)          // profile - 1 = 1 (LC)
        assertEquals(3, (h[2].toInt() and 0x3C) shr 2)          // freq index 3 = 48000
        val channels = ((h[2].toInt() and 1) shl 2) or ((h[3].toInt() and 0xC0) shr 6)
        assertEquals(2, channels)
        val len = ((h[3].toInt() and 3) shl 11) or ((h[4].toInt() and 0xFF) shl 3) or ((h[5].toInt() and 0xE0) shr 5)
        assertEquals(378, len)
    }

    @Test fun icyBlock() {
        val b = Adts.icyBlock("arcticloon - Two Cannot Be Last")
        assertEquals(0, (b.size - 1) % 16)
        assertEquals((b.size - 1) / 16, b[0].toInt())
        assertTrue(String(b, 1, b.size - 1, Charsets.UTF_8).startsWith("StreamTitle='arcticloon - Two Cannot Be Last';"))
        assertArrayEquals(byteArrayOf(0), Adts.icyBlock(null))
        // quotes can't break the StreamTitle value
        assertTrue(String(Adts.icyBlock("it's"), Charsets.UTF_8).contains("it’s"))
    }

    @Test fun liveStreamInterleavesTitles() {
        LiveStream.title = "a - b"
        val sub = LiveStream.subscribe(icy = true)
        val frame = ByteArray(1000) { 7 }
        repeat(20) { LiveStream.publish(frame) }               // 20 000 audio bytes
        val first = ByteArray(Adts.ICY_METAINT)
        var got = 0
        while (got < first.size) got += sub.read(first, got, first.size - got)
        assertTrue(first.all { it == 7.toByte() })
        // right after metaint bytes: a metadata block carrying the title
        val lenByte = sub.read()
        assertTrue(lenByte > 0)
        val meta = ByteArray(lenByte * 16)
        var m = 0
        while (m < meta.size) m += sub.read(meta, m, meta.size - m)
        assertTrue(String(meta, Charsets.UTF_8).startsWith("StreamTitle='a - b';"))
        // then audio again
        assertEquals(7, sub.read())
        sub.close()
        assertEquals(0, LiveStream.listenerCount)
    }

    @Test fun liveStreamWithoutTitles() {
        val sub = LiveStream.subscribe(icy = false)
        LiveStream.publish(byteArrayOf(1, 2, 3))
        val buf = ByteArray(10)
        assertEquals(3, sub.read(buf, 0, 10))
        assertArrayEquals(byteArrayOf(1, 2, 3), buf.copyOf(3))
        sub.close()
    }
}
