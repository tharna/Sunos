package fi.arcticloon.sunosonos

import android.content.Context
import androidx.core.content.edit

/** App settings, in app-private storage. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun str(key: String, default: String = "") = prefs.getString(key, default) ?: default
    private fun put(key: String, value: String?) = prefs.edit { putString(key, value) }

    /** Room name of the chosen Sonos speaker, e.g. "Living Room". */
    var speakerRoom: String
        get() = str("speaker_room")
        set(v) = put("speaker_room", v)

    /** Record only the Suno app (true) or any app that allows recording. */
    var captureOnlySuno: Boolean
        get() = prefs.getBoolean("capture_only_suno", true)
        set(v) = prefs.edit { putBoolean("capture_only_suno", v) }

    /** Mute the phone while casting (restored afterwards), if this phone allows it. */
    var autoMute: Boolean
        get() = prefs.getBoolean("auto_mute", true)
        set(v) = prefs.edit { putBoolean("auto_mute", v) }

    /** Result of the one-time check whether capture still hears sound with the phone muted: "unknown", "yes", "no". */
    var muteWorks: String
        get() = str("mute_works", "unknown")
        set(v) = put("mute_works", v)

    /** How the live stream URI is given to Sonos: "aac" (aac://), "mp3radio" (x-rincon-mp3radio://), "http". */
    var liveUriStyle: String
        get() = str("live_uri_style", "aac")
        set(v) = put("live_uri_style", v)

    var relayPort: Int
        get() = prefs.getInt("relay_port", 8787)
        set(v) = prefs.edit { putInt("relay_port", v) }

    /** "system" (phosphor when dark, daylight when light), "phosphor" or "daylight". */
    var theme: String
        get() = str("theme", "system")
        set(v) = put("theme", v)
}
