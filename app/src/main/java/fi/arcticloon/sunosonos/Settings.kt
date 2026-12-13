package fi.arcticloon.sunosonos

import android.content.Context
import androidx.core.content.edit

/**
 * App settings and the Suno sign-in. Kept in app-private storage, which suits a personal
 * app. Move the tokens to the Android Keystore before giving the app to anyone else.
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun str(key: String, default: String = "") = prefs.getString(key, default) ?: default
    private fun put(key: String, value: String?) = prefs.edit { putString(key, value) }

    // --- Suno -------------------------------------------------------------------
    /** Suno's MCP server: sign-in is discovered from it and library data comes through it. */
    var mcpUrl: String
        get() = str("mcp_url", "https://api.suno.com/mcp")
        set(v) = put("mcp_url", v.trim().trimEnd('/'))

    /** Origin of the MCP server, used for the audio stream endpoint. */
    val apiBase: String get() = Regex("^https?://[^/]+").find(mcpUrl)?.value ?: "https://api.suno.com"

    var sunoCdnBase: String
        get() = str("suno_cdn_base", "https://cdn1.suno.ai")
        set(v) = put("suno_cdn_base", v.trim().trimEnd('/'))

    /** Current access token: from "Sign in with Suno", or pasted manually. */
    var accessToken: String
        get() = str("access_token")
        set(v) = put("access_token", v.trim())

    var refreshToken: String
        get() = str("refresh_token")
        set(v) = put("refresh_token", v)

    /** Epoch millis; 0 = unknown. */
    var tokenExpiresAt: Long
        get() = prefs.getLong("token_expires_at", 0)
        set(v) = prefs.edit { putLong("token_expires_at", v) }

    var oauthClientId: String
        get() = str("oauth_client_id")
        set(v) = put("oauth_client_id", v)

    var oauthClientSecret: String
        get() = str("oauth_client_secret")
        set(v) = put("oauth_client_secret", v)

    var oauthTokenEndpoint: String
        get() = str("oauth_token_endpoint")
        set(v) = put("oauth_token_endpoint", v)

    /** The redirect URI the client was registered with; a new one needs a new registration. */
    var oauthRedirectUri: String
        get() = str("oauth_redirect_uri")
        set(v) = put("oauth_redirect_uri", v)

    /** The exact resource id Suno's metadata names; tokens are requested for it. */
    var oauthResource: String
        get() = str("oauth_resource").ifBlank { mcpUrl }
        set(v) = put("oauth_resource", v)

    /** Diagnostics shown under settings → advanced. */
    var authDiagnostics: String
        get() = str("auth_diag")
        set(v) = put("auth_diag", v)

    var lastAuthError: String
        get() = str("last_auth_error")
        set(v) = put("last_auth_error", v)

    /** The user turned playlists on (sign-in then also asks for library:write). Remembered. */
    var playlistsWanted: Boolean
        get() = prefs.getBoolean("playlists_wanted", false)
        set(v) = prefs.edit { putBoolean("playlists_wanted", v) }

    /** Scopes Suno actually granted at the last sign-in. */
    var grantedScope: String
        get() = str("granted_scope")
        set(v) = put("granted_scope", v)

    val playlistsGranted: Boolean get() = PLAYLIST_SCOPE in grantedScope.split(' ')

    val signedIn: Boolean get() = accessToken.isNotBlank()
    val canRefresh: Boolean get() = refreshToken.isNotBlank() && oauthTokenEndpoint.isNotBlank()

    fun signOut() = prefs.edit {
        remove("access_token"); remove("refresh_token"); remove("token_expires_at"); remove("granted_scope")
    }

    // --- Sonos / relay --------------------------------------------------------------
    var speakerRoom: String
        get() = str("speaker_room")
        set(v) = put("speaker_room", v)

    /** true: relay runs inside this app. false: use an external relay (the suno-sonos Docker one). */
    var builtInRelay: Boolean
        get() = prefs.getBoolean("builtin_relay", true)
        set(v) = prefs.edit { putBoolean("builtin_relay", v) }

    var externalRelayUrl: String
        get() = str("external_relay")
        set(v) = put("external_relay", v.trim().trimEnd('/'))

    var relayPort: Int
        get() = prefs.getInt("relay_port", 8787)
        set(v) = prefs.edit { putInt("relay_port", v) }

    // --- Playback ----------------------------------------------------------------------
    /**
     * "capture": play in Suno's web player on this phone and send the sound to the speaker.
     * "direct": stream song files to the speaker (Suno currently refuses this for suno.com songs).
     */
    var playbackMode: String
        get() = str("playback_mode", "capture")
        set(v) = put("playback_mode", v)

    /**
     * Where capture mode gets its sound: "app" = whatever the Suno app (or another app that
     * allows recording) plays; "sunos" = Suno's web player inside this app (needs a suno.com
     * sign-in in the embedded browser, where Google sign-in doesn't work).
     */
    var captureSource: String
        get() = str("capture_source", "app")
        set(v) = put("capture_source", v)

    /** In "app" capture: record only the Suno app (true) or any app that allows recording. */
    var captureOnlySuno: Boolean
        get() = prefs.getBoolean("capture_only_suno", true)
        set(v) = prefs.edit { putBoolean("capture_only_suno", v) }

    /** How the live stream URI is given to Sonos: "mp3radio" (x-rincon-mp3radio://), "aac" (aac://), "http". */
    var liveUriStyle: String
        get() = str("live_uri_style", "mp3radio")
        set(v) = put("live_uri_style", v)

    // --- Look -----------------------------------------------------------------
    /** "system" (phosphor when dark, daylight when light), "phosphor" or "daylight". */
    var theme: String
        get() = str("theme", "system")
        set(v) = put("theme", v)

    companion object {
        /** Suno lists playlists only for tokens that may also change the library. */
        const val PLAYLIST_SCOPE = "library:write"
    }
}
