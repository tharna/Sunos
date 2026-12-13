package fi.arcticloon.sunosonos.capture

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.MainActivity
import fi.arcticloon.sunosonos.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

/**
 * Records the Suno app's playback (or any app that allows it) with Android's playback
 * capture, encodes it to AAC and publishes ADTS frames to [LiveStream], which the
 * relay serves to the speaker at /live.aac. Needs the user's one-time "start recording or
 * casting" consent (media projection) and the record-audio permission.
 */
class CaptureService : Service() {

    data class State(
        val running: Boolean = false,
        /** 0..1 peak of the last capture buffer: shows whether sound is actually captured. */
        val level: Float = 0f,
        val error: String? = null,
        /** What auto-mute is doing, e.g. "phone muted · volume buttons control the speaker". */
        val mute: String? = null,
    )

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private var phoneMute: PhoneMute? = null

    private var projection: MediaProjection? = null
    @Volatile private var anyApp = false
    @Volatile private var onlyUid = -1
    private var worker: Thread? = null
    @Volatile private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        anyApp = intent?.getBooleanExtra(EXTRA_ANY_APP, false) ?: false
        onlyUid = intent?.getIntExtra(EXTRA_ONLY_UID, -1) ?: -1
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else intent?.getParcelableExtra(EXTRA_DATA)

        // Must be in the foreground with the media-projection type before using the consent.
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)

        if (worker != null) return START_NOT_STICKY
        if (data == null) {
            fail("No capture permission")
            return START_NOT_STICKY
        }
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = mpm.getMediaProjection(resultCode, data) ?: throw IllegalStateException("Capture permission was refused")
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            projection = mp
            stopping = false
            worker = Thread({ runCapture(mp) }, "sunos-capture").apply { start() }
            _state.value = State(running = true)
            phoneMute = PhoneMute(this, (application as App).settings, state, scope) { msg ->
                _state.update { it.copy(mute = msg) }
            }.also { it.start() }
        } catch (e: Exception) {
            fail(e.message ?: e.javaClass.simpleName)
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // RECORD_AUDIO is requested by the activity before starting
    private fun runCapture(mp: MediaProjection) {
        var record: AudioRecord? = null
        var codec: MediaCodec? = null
        try {
            val config = AudioPlaybackCaptureConfiguration.Builder(mp).apply {
                if (anyApp && onlyUid > 0) {
                    addMatchingUid(onlyUid)                    // only the Suno app
                } else if (anyApp) {
                    // Music from other apps (the Suno app) that allow recording.
                    addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    addMatchingUsage(AudioAttributes.USAGE_GAME)
                    addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                } else {
                    addMatchingUid(Process.myUid())
                }
            }.build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(Adts.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(Adts.SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuf * 4, 32 * 1024))
                .setAudioPlaybackCaptureConfig(config)
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("Audio capture didn't start")

            val mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, Adts.SAMPLE_RATE, Adts.CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            record.startRecording()

            val pcm = ByteArray(4096)
            val info = MediaCodec.BufferInfo()
            var samplesWritten = 0L
            var lastLevelAt = 0L
            while (!stopping) {
                val n = record.read(pcm, 0, pcm.size)
                if (n <= 0) continue
                // Level meter (peak of this buffer), throttled.
                val now = System.currentTimeMillis()
                if (now - lastLevelAt > 150) {
                    var peak = 0
                    var i = 0
                    while (i + 1 < n) {
                        val s = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
                        peak = maxOf(peak, abs(s.toShort().toInt()))
                        i += 2
                    }
                    _state.update { it.copy(level = peak / 32768f) }
                    lastLevelAt = now
                }
                // Feed the encoder.
                var offset = 0
                while (offset < n) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx < 0) break
                    val buf = codec.getInputBuffer(inIdx)!!
                    buf.clear()
                    val len = minOf(buf.remaining(), n - offset)
                    buf.put(pcm, offset, len)
                    val ptsUs = samplesWritten * 1_000_000L / Adts.SAMPLE_RATE
                    codec.queueInputBuffer(inIdx, 0, len, ptsUs, 0)
                    samplesWritten += len / (2 * Adts.CHANNELS)
                    offset += len
                }
                // Drain encoded frames.
                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(info, 0)
                    if (outIdx < 0) break
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val out = codec.getOutputBuffer(outIdx)!!
                        val frame = ByteArray(info.size + 7)
                        Adts.header(info.size).copyInto(frame, 0)
                        out.position(info.offset)
                        out.get(frame, 7, info.size)
                        LiveStream.publish(frame)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                }
            }
        } catch (e: Exception) {
            if (!stopping) fail(e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    private fun fail(message: String) {
        _state.value = State(running = false, error = message)
        stopSelf()
    }

    override fun onDestroy() {
        phoneMute?.stop()
        phoneMute = null
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        stopping = true
        worker?.join(1500)
        worker = null
        runCatching { projection?.stop() }
        projection = null
        LiveStream.closeAll()
        _state.update { it.copy(running = false, level = 0f, mute = null) }
        super.onDestroy()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, App.RELAY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(when {
                anyApp && onlyUid > 0 -> "Sending the Suno app's sound to your speaker"
                anyApp -> "Sending your phone's music to the speaker"
                else -> "Sending Suno's player to your speaker"
            })
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 2
        private const val ACTION_STOP = "stop"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_ANY_APP = "any_app"
        private const val EXTRA_ONLY_UID = "only_uid"

        private val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state

        /** [onlyUid]: record just this app (the Suno app); -1 = any app that allows recording. */
        fun start(context: Context, resultCode: Int, data: Intent, anyApp: Boolean, onlyUid: Int = -1) {
            _state.value = State(running = false)
            ContextCompat.startForegroundService(context, Intent(context, CaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode).putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_ANY_APP, anyApp).putExtra(EXTRA_ONLY_UID, onlyUid))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CaptureService::class.java))
        }
    }
}
