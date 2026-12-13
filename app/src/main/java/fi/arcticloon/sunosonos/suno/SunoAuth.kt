package fi.arcticloon.sunosonos.suno

import android.content.Context
import android.content.Intent
import android.net.Uri
import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.Settings
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Sign in with Suno", the way MCP clients (like Claude's Suno connector) sign in:
 *  1. discover Suno's authorization server from the MCP server's metadata,
 *  2. register this app with it (dynamic client registration),
 *  3. open the browser to Suno's sign-in page (authorization code + PKCE),
 *  4. receive the code on a one-off loopback server (http://127.0.0.1:8788/callback),
 *  5. trade it for an access token and refresh token.
 */
class SunoAuth(private val context: Context, private val settings: Settings) {

    class AuthError(message: String) : Exception(message)

    private data class Metadata(
        val issuer: String,
        val resource: String,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String?,
        val scope: String?,
        val scopesSupported: List<String>?,
    )

    private val refreshLock = Mutex()

    /**
     * Sign in. library:write (needed for playlists) is asked for only while the user has
     * playlists turned on; otherwise it's left out, which also drops it from a new token.
     */
    suspend fun signIn(extraScope: String? = null) {
        val discovered = discover()
        val scopes = (discovered.scope.orEmpty().split(' ') + extraScope.orEmpty().split(' '))
            .filter { it.isNotBlank() && it != Settings.PLAYLIST_SCOPE }
            .let { if (settings.playlistsWanted) it + Settings.PLAYLIST_SCOPE else it }
            .distinct()
        val meta = discovered.copy(scope = scopes.joinToString(" ").ifBlank { null })
        requestedScope = meta.scope.orEmpty()
        settings.oauthResource = meta.resource
        settings.lastAuthError = ""
        val redirectUri = "http://127.0.0.1:$CALLBACK_PORT/callback"
        val clientId = ensureClient(meta, redirectUri)
        val verifier = OAuthLogic.randomToken(48)
        val state = OAuthLogic.randomToken(16)
        val url = OAuthLogic.authorizeUrl(
            meta.authorizationEndpoint, clientId, redirectUri, OAuthLogic.codeChallenge(verifier),
            state, meta.scope, meta.resource,
        )

        val callback = CallbackServer(state).apply { start(NanoHTTPD.SOCKET_READ_TIMEOUT, true) }
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val code = withTimeout(5 * 60_000) { callback.result.await() }
            exchange(meta.tokenEndpoint, clientId, FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", redirectUri)
                .add("code_verifier", verifier), initial = true)
            settings.oauthTokenEndpoint = meta.tokenEndpoint
            recordDiagnostics(meta)
        } finally {
            callback.stop()
        }
    }

    /** Refresh the access token if it's about to expire. Returns false if it can't. */
    suspend fun refreshIfNeeded(force: Boolean = false): Boolean = refreshLock.withLock {
        val expiring = settings.tokenExpiresAt in 1..(System.currentTimeMillis() + 60_000)
        if (!force && !expiring) return true
        if (!settings.canRefresh) return !expiring
        runCatching {
            exchange(settings.oauthTokenEndpoint, settings.oauthClientId, FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", settings.refreshToken))
        }.isSuccess
    }

    // --- discovery -------------------------------------------------------------------
    private suspend fun discover(): Metadata = withContext(Dispatchers.IO) {
        // 1. Ask the MCP server; a 401 should point at its protected-resource metadata and
        //    may name the scopes it wants (MCP scope selection).
        val challenge = runCatching {
            App.http.newCall(Request.Builder().url(settings.mcpUrl)
                .post("""{"jsonrpc":"2.0","id":0,"method":"ping"}""".toRequestBody(JSON))
                .header("Accept", "application/json, text/event-stream").build()
            ).execute().use { it.header("WWW-Authenticate") }
        }.getOrNull()
        val hinted = OAuthLogic.resourceMetadataFrom(challenge)
        val challengeScope = OAuthLogic.scopeFrom(challenge)

        val candidates = listOfNotNull(hinted) + OAuthLogic.protectedResourceCandidates(settings.mcpUrl)
        val resource = candidates.firstNotNullOfOrNull(::getJson)
            ?: throw AuthError("Suno's server didn't publish sign-in details (no protected-resource metadata).")
        val issuer = resource.optJSONArray("authorization_servers")?.optString(0)?.ifBlank { null }
            ?: throw AuthError("Suno's server didn't name a sign-in server.")
        val scopes = resource.optJSONArray("scopes_supported")?.strings()

        val asMeta = OAuthLogic.authServerCandidates(issuer).firstNotNullOfOrNull(::getJson)
            ?: throw AuthError("Couldn't read Suno's sign-in server details at $issuer.")
        val supported = scopes ?: asMeta.optJSONArray("scopes_supported")?.strings()
        Metadata(
            issuer = issuer,
            resource = resource.optString("resource").ifBlank { settings.mcpUrl },
            scopesSupported = supported,
            authorizationEndpoint = asMeta.optString("authorization_endpoint").ifBlank { null }
                ?: throw AuthError("Sign-in server has no authorization endpoint."),
            tokenEndpoint = asMeta.optString("token_endpoint").ifBlank { null }
                ?: throw AuthError("Sign-in server has no token endpoint."),
            registrationEndpoint = asMeta.optString("registration_endpoint").ifBlank { null },
            scope = challengeScope ?: OAuthLogic.chooseScopes(supported),
        )
    }

    private fun getJson(url: String): JSONObject? = runCatching {
        App.http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use {
            if (it.isSuccessful) JSONObject(it.body!!.string()) else null
        }
    }.getOrNull()

    // --- registration ----------------------------------------------------------------
    private suspend fun ensureClient(meta: Metadata, redirectUri: String): String = withContext(Dispatchers.IO) {
        if (settings.oauthClientId.isNotBlank() && settings.oauthRedirectUri == redirectUri) {
            return@withContext settings.oauthClientId
        }
        val endpoint = meta.registrationEndpoint
            ?: throw AuthError("Suno's sign-in server doesn't let new apps register themselves.")
        val body = JSONObject()
            .put("client_name", "Sunos")
            .put("redirect_uris", JSONArray().put(redirectUri))
            .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", JSONArray().put("code"))
            .put("token_endpoint_auth_method", "none")
            .apply { meta.scope?.let { put("scope", it) } }
        App.http.newCall(Request.Builder().url(endpoint).post(body.toString().toRequestBody(JSON)).build())
            .execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw AuthError("Suno refused to register the app (HTTP ${resp.code}): ${text.take(200)}")
                val json = JSONObject(text)
                settings.oauthClientId = json.getString("client_id")
                settings.oauthClientSecret = json.optString("client_secret")
                settings.oauthRedirectUri = redirectUri
                settings.oauthClientId
            }
    }

    // --- tokens ----------------------------------------------------------------------
    private suspend fun exchange(tokenEndpoint: String, clientId: String, form: FormBody.Builder, initial: Boolean = false) =
        withContext(Dispatchers.IO) {
            form.add("client_id", clientId).add("resource", settings.oauthResource)
            settings.oauthClientSecret.takeIf { it.isNotBlank() }?.let { form.add("client_secret", it) }
            App.http.newCall(Request.Builder().url(tokenEndpoint).post(form.build())
                .header("Accept", "application/json").build()
            ).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw AuthError("Sign-in failed (HTTP ${resp.code}): ${text.take(200)}")
                val json = JSONObject(text)
                // Suno may omit "scope": after a sign-in that means "as requested"; after a refresh, unchanged.
                val reported = json.optString("scope").ifBlank { null }
                val granted = reported ?: if (initial) requestedScope else null
                if (granted != null) {
                    grantedScope = granted
                    settings.grantedScope = granted
                }
                settings.accessToken = json.getString("access_token")
                json.optString("refresh_token").ifBlank { null }?.let { settings.refreshToken = it }
                val expiresIn = json.optLong("expires_in", 0)
                settings.tokenExpiresAt = if (expiresIn > 0) System.currentTimeMillis() + expiresIn * 1000 else 0
            }
        }

    /** One-off server that receives Suno's redirect after sign-in. */
    private class CallbackServer(private val expectedState: String) : NanoHTTPD("127.0.0.1", CALLBACK_PORT) {
        val result = CompletableDeferred<String>()

        override fun serve(session: IHTTPSession): Response {
            if (session.uri != "/callback") return page(Response.Status.NOT_FOUND, "✗ not found")
            val p = session.parameters.mapValues { it.value.firstOrNull().orEmpty() }
            val error = p["error"]
            return when {
                error != null -> {
                    result.completeExceptionally(AuthError("Sign-in cancelled: ${p["error_description"] ?: error}"))
                    page(Response.Status.OK, "✗ sign-in cancelled")
                }
                p["state"] != expectedState -> page(Response.Status.BAD_REQUEST, "✗ sign-in link didn't match; try again")
                p["code"].isNullOrBlank() -> page(Response.Status.BAD_REQUEST, "✗ no code from Suno")
                else -> {
                    result.complete(p.getValue("code"))
                    page(Response.Status.OK, "✓ signed in to Suno")
                }
            }
        }

        private fun page(status: Response.Status, line: String): Response = newFixedLengthResponse(
            status, "text/html; charset=utf-8",
            """<!doctype html><meta name=viewport content="width=device-width,initial-scale=1">
            <body style="background:#070A08;color:#A3F0B5;font:15px/24px monospace;padding:32px 16px">
            <p>$line</p><p><a style="color:#86BDFF" href="sunos://signed-in">› back to sunos</a></p></body>""",
        )
    }

    private var grantedScope: String = ""
    private var requestedScope: String = ""

    private fun recordDiagnostics(meta: Metadata) {
        val claims = OAuthLogic.jwtClaims(settings.accessToken)
        settings.authDiagnostics = buildString {
            appendLine("issuer      ${meta.issuer}")
            appendLine("resource    ${meta.resource}")
            appendLine("supported   ${meta.scopesSupported?.joinToString(" ") ?: "(not published)"}")
            appendLine("requested   ${meta.scope ?: "(none)"}")
            appendLine("granted     ${grantedScope.ifBlank { "(not reported)" }}")
            if (claims != null) {
                appendLine("token aud   ${claims.opt("aud") ?: "-"}")
                appendLine("token scope ${claims.opt("scope") ?: claims.opt("scp") ?: "-"}")
            } else appendLine("token       opaque (not a JWT)")
            append("client      ${settings.oauthClientId.take(12)}…")
        }
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    companion object {
        const val CALLBACK_PORT = 8788
        private val JSON = "application/json".toMediaType()
    }
}
