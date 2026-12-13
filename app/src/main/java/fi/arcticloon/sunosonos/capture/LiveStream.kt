package fi.arcticloon.sunosonos.capture

import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** AAC/ADTS framing and Icecast-style (ICY) metadata. Pure, unit-testable. */
object Adts {
    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 2

    private val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /** 7-byte ADTS header for one raw AAC-LC frame of [payloadLen] bytes. */
    fun header(payloadLen: Int, sampleRate: Int = SAMPLE_RATE, channels: Int = CHANNELS): ByteArray {
        val profile = 2 // AAC LC
        val freqIdx = rates.indexOf(sampleRate).also { require(it >= 0) { "unsupported rate $sampleRate" } }
        val len = payloadLen + 7
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(),                                                   // MPEG-4, layer 0, no CRC
            (((profile - 1) shl 6) or (freqIdx shl 2) or (channels shr 2)).toByte(),
            (((channels and 3) shl 6) or (len shr 11)).toByte(),
            ((len and 0x7FF) shr 3).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }

    const val ICY_METAINT = 16_000

    /** One ICY metadata block: a length byte (in 16-byte units), then StreamTitle='…'; padded. */
    fun icyBlock(title: String?): ByteArray {
        if (title == null) return byteArrayOf(0)
        val clean = title.replace("'", "’").take(200)
        val text = "StreamTitle='$clean';".toByteArray(Charsets.UTF_8)
        val units = (text.size + 15) / 16
        return ByteArray(1 + units * 16).also {
            it[0] = units.toByte()
            text.copyInto(it, 1)
        }
    }
}

/**
 * The live capture stream. The encoder publishes ADTS frames; each speaker connection gets
 * its own subscriber stream (with ICY titles if it asked for them). Slow listeners drop
 * frames rather than holding up the encoder.
 */
object LiveStream {
    @Volatile var title: String? = null
    private val subscribers = CopyOnWriteArrayList<Subscriber>()

    val listenerCount: Int get() = subscribers.size

    fun publish(frame: ByteArray) {
        for (s in subscribers) s.offer(frame)
    }

    fun subscribe(icy: Boolean): InputStream = Subscriber(icy).also { subscribers += it }

    /** Close every listener (capture stopped). */
    fun closeAll() {
        for (s in subscribers) s.close()
        subscribers.clear()
    }

    private class Subscriber(private val icy: Boolean) : InputStream() {
        private val queue = LinkedBlockingQueue<ByteArray>(256)   // ~5 s of 256 kbps AAC
        @Volatile private var closed = false
        private var chunk: ByteArray = ByteArray(0)
        private var pos = 0
        private var untilMeta = Adts.ICY_METAINT
        private var lastTitle: String? = null
        private var meta: ByteArray? = null
        private var metaPos = 0

        fun offer(frame: ByteArray) {
            if (!queue.offer(frame)) { queue.poll(); queue.offer(frame) }
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            // Pending metadata block goes out first.
            meta?.let { m ->
                val n = minOf(len, m.size - metaPos)
                m.copyInto(b, off, metaPos, metaPos + n)
                metaPos += n
                if (metaPos >= m.size) { meta = null; metaPos = 0; untilMeta = Adts.ICY_METAINT }
                return n
            }
            while (pos >= chunk.size) {
                if (closed) return -1
                val next = queue.poll(2, TimeUnit.SECONDS) ?: continue
                chunk = next; pos = 0
            }
            var n = minOf(len, chunk.size - pos)
            if (icy) n = minOf(n, untilMeta)
            chunk.copyInto(b, off, pos, pos + n)
            pos += n
            if (icy) {
                untilMeta -= n
                if (untilMeta == 0) {
                    val t = LiveStream.title
                    meta = if (t != lastTitle) Adts.icyBlock(t ?: "").also { lastTitle = t } else byteArrayOf(0)
                    metaPos = 0
                }
            }
            return n
        }

        override fun close() {
            closed = true
            subscribers.remove(this)
        }
    }
}
