package fi.arcticloon.sunosonos

import android.content.Context

/**
 * App settings. The Suno token is kept in app-private storage. For a scaffold this is
 * fine; move it to the Android Keystore before sharing the app with anyone.
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var sunoToken: String
        get() = prefs.getString("suno_token", "") ?: ""
        set(v) = prefs.edit().putString("suno_token", v.trim()).apply()

    /** Check against Suno's API docs. */
    var sunoApiBase: String
        get() = prefs.getString("suno_api_base", "https://api.suno.com") ?: ""
        set(v) = prefs.edit().putString("suno_api_base", v.trim().trimEnd('/')).apply()

    var sunoCdnBase: String
        get() = prefs.getString("suno_cdn_base", "https://cdn1.suno.ai") ?: ""
        set(v) = prefs.edit().putString("suno_cdn_base", v.trim().trimEnd('/')).apply()

    /** Room name of the chosen Sonos speaker, e.g. "Living Room". */
    var speakerRoom: String
        get() = prefs.getString("speaker_room", "") ?: ""
        set(v) = prefs.edit().putString("speaker_room", v).apply()

    /** true: relay runs inside this app. false: use an external relay (e.g. the Pi/Docker one). */
    var builtInRelay: Boolean
        get() = prefs.getBoolean("builtin_relay", true)
        set(v) = prefs.edit().putBoolean("builtin_relay", v).apply()

    var externalRelayUrl: String
        get() = prefs.getString("external_relay", "") ?: ""
        set(v) = prefs.edit().putString("external_relay", v.trim().trimEnd('/')).apply()

    var relayPort: Int
        get() = prefs.getInt("relay_port", 8787)
        set(v) = prefs.edit().putInt("relay_port", v).apply()
}
