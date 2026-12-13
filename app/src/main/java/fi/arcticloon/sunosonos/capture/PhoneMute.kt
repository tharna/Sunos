package fi.arcticloon.sunosonos.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.content.ContextCompat
import androidx.media.VolumeProviderCompat
import fi.arcticloon.sunosonos.Settings
import fi.arcticloon.sunosonos.sonos.Room
import fi.arcticloon.sunosonos.sonos.Sonos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The speaker being cast to, so the capture service can set its volume without the UI. */
object CastTarget {
    @Volatile var room: Room? = null
}

/**
 * Keeps the phone quiet while casting, without silencing the cast:
 *  - mutes the phone's media volume and restores it when casting stops;
 *  - checks once per phone that the capture still hears sound while muted (on some phones
 *    the recording follows the phone's volume); if it doesn't, it restores the volume and
 *    remembers that this phone can't be muted;
 *  - makes the phone's volume buttons change the speaker's volume while casting.
 */
class PhoneMute(
    private val context: Context,
    private val settings: Settings,
    private val capture: StateFlow<CaptureService.State>,
    private val scope: CoroutineScope,
    private val report: (String?) -> Unit,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sonos = Sonos(context)
    private var savedVolume: Int? = null
    private var session: MediaSessionCompat? = null
    private var receiver: BroadcastReceiver? = null
    private var testJob: Job? = null
    private var speakerVolume = 20

    private val muted: Boolean get() = savedVolume != null

    fun start() {
        startVolumeButtons()
        if (!settings.autoMute) { report(null); return }
        when (settings.muteWorks) {
            "no" -> report("phone keeps playing: muting this phone also silences the cast")
            "yes" -> { mute(); report("phone muted · volume buttons control the speaker") }
            else -> testJob = scope.launch { selfTest() }
        }
    }

    fun stop() {
        testJob?.cancel()
        restore()
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        session?.run { isActive = false; release() }
        session = null
    }

    /** Wait for sound, mute, and see whether the capture still hears it. */
    private suspend fun selfTest() {
        report("waiting for sound to test muting this phone…")
        val heard = withTimeoutOrNull(10 * 60_000L) {
            while (capture.value.level < SOUND) delay(200)
            true
        } ?: return report(null)
        mute()
        report("testing whether this phone can be muted…")
        var peak = 0f
        repeat(25) { delay(200); peak = maxOf(peak, capture.value.level) }   // 5 s
        if (heard && peak >= SOUND / 2) {
            settings.muteWorks = "yes"
            report("phone muted · volume buttons control the speaker")
        } else {
            restore()
            settings.muteWorks = "no"
            report("phone keeps playing: muting this phone also silences the cast")
        }
    }

    private fun mute() {
        if (muted) return
        savedVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
    }

    private fun restore() {
        val v = savedVolume ?: return
        savedVolume = null
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
    }

    // --- volume buttons → speaker volume ----------------------------------------------------
    private fun startVolumeButtons() {
        scope.launch(Dispatchers.IO) {
            CastTarget.room?.let { r -> runCatching { sonos.nowPlaying(r).volume }.getOrNull()?.let { speakerVolume = it } }
        }
        // A media session with remote volume: Android sends the volume buttons here while it's
        // the active session. If the Suno app's session wins instead, the receiver below catches
        // the phone's volume going up from mute, passes it to the speaker and mutes again.
        val provider = object : VolumeProviderCompat(VOLUME_CONTROL_ABSOLUTE, 100, speakerVolume) {
            override fun onSetVolumeTo(volume: Int) = setSpeaker(volume, this)
            override fun onAdjustVolume(direction: Int) = setSpeaker(currentVolume + direction * STEP, this)
        }
        session = MediaSessionCompat(context, "sunos-cast").apply {
            setPlaybackState(PlaybackStateCompat.Builder()
                .setState(PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1f).build())
            setPlaybackToRemote(provider)
            isActive = true
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (!muted) return
                if (intent.getIntExtra(EXTRA_STREAM, -1) != AudioManager.STREAM_MUSIC) return
                val now = intent.getIntExtra(EXTRA_VALUE, 0)
                if (now > 0) {
                    setSpeaker(speakerVolume + STEP * now, provider)
                    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
                }
            }
        }.also {
            ContextCompat.registerReceiver(context, it, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    private fun setSpeaker(volume: Int, provider: VolumeProviderCompat) {
        val v = volume.coerceIn(0, 100)
        speakerVolume = v
        provider.currentVolume = v
        val room = CastTarget.room ?: return
        scope.launch(Dispatchers.IO) { runCatching { sonos.setVolume(room, v) } }
    }

    companion object {
        private const val SOUND = 0.02f
        private const val STEP = 3
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
    }
}
