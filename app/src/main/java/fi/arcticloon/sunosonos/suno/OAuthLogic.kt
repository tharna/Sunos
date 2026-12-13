package fi.arcticloon.sunosonos.suno

import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Pure helpers for the MCP authorization flow (RFC 9728 discovery, RFC 8414 metadata,
 * RFC 7591 dynamic registration, PKCE). No Android or network code, so it's unit-testable.
 */
object OAuthLogic {

    private fun param(header: String?, name: String): String? =
        header?.let { Regex("""(?:^|[\s,])$name\s*=\s*"([^"]*)"""").find(it)?.groupValues?.get(1) }

    /** resource_metadata="…" from a WWW-Authenticate header, if present. */
    fun resourceMetadataFrom(wwwAuthenticate: String?): String? = param(wwwAuthenticate, "resource_metadata")

    /** scope="…" a server asks for in its challenge (MCP scope selection / step-up). */
    fun scopeFrom(wwwAuthenticate: String?): String? = param(wwwAuthenticate, "scope")?.ifBlank { null }

    /** Human-readable reason from a Bearer challenge, e.g. "invalid_token: audience mismatch". */
    fun errorFrom(wwwAuthenticate: String?): String? {
        val error = param(wwwAuthenticate, "error") ?: return null
        return listOfNotNull(error, param(wwwAuthenticate, "error_description")).joinToString(": ")
    }

    /** Claims of a JWT access token (for diagnostics only; never trusted). Null if it isn't a JWT. */
    fun jwtClaims(token: String): org.json.JSONObject? = runCatching {
        val part = token.split('.').takeIf { it.size == 3 }?.get(1) ?: return null
        org.json.JSONObject(String(Base64.getUrlDecoder().decode(part.padEnd((part.length + 3) / 4 * 4, '='))))
    }.getOrNull()

    private fun split(url: String): Pair<String, String> {
        val m = Regex("^(https?://[^/]+)(/.*)?$").find(url.trimEnd('/'))
            ?: throw IllegalArgumentException("Not a URL: $url")
        return m.groupValues[1] to m.groupValues[2]
    }

    /** Where protected-resource metadata may live, in the order MCP clients try them. */
    fun protectedResourceCandidates(mcpUrl: String): List<String> {
        val (origin, path) = split(mcpUrl)
        return buildList {
            if (path.isNotEmpty()) add("$origin/.well-known/oauth-protected-resource$path")
            add("$origin/.well-known/oauth-protected-resource")
        }
    }

    /** Where authorization-server metadata may live for an issuer, in MCP's priority order. */
    fun authServerCandidates(issuer: String): List<String> {
        val (origin, path) = split(issuer)
        return if (path.isNotEmpty()) listOf(
            "$origin/.well-known/oauth-authorization-server$path",
            "$origin/.well-known/openid-configuration$path",
            "$origin$path/.well-known/openid-configuration",
        ) else listOf(
            "$origin/.well-known/oauth-authorization-server",
            "$origin/.well-known/openid-configuration",
        )
    }

    /**
     * Scopes to ask for when the server's challenge doesn't name any: what browsing and
     * playing needs plus any base/identity scope, never scopes that create, edit or spend.
     */
    fun chooseScopes(supported: List<String>?): String? {
        if (supported.isNullOrEmpty()) return null
        val wanted = setOf("api:v0", "library:read", "library:search", "offline_access", "openid", "profile", "mcp", "mcp:access", "account:read")
        val writeWords = listOf("create", "write", "edit", "delete", "generate", "upload", "download", "upgrade", "like", "spend")
        return supported.filter { s ->
            s in wanted || (s.endsWith(":read") && writeWords.none { it in s })
        }.ifEmpty { null }?.joinToString(" ")
    }

    private val rng = SecureRandom()
    private fun b64url(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun randomToken(bytes: Int = 32): String = ByteArray(bytes).also(rng::nextBytes).let(::b64url)

    fun codeChallenge(verifier: String): String =
        b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun authorizeUrl(
        endpoint: String, clientId: String, redirectUri: String, challenge: String,
        state: String, scope: String?, resource: String,
    ): String {
        fun e(s: String) = URLEncoder.encode(s, "UTF-8")
        val params = buildList {
            add("response_type" to "code")
            add("client_id" to clientId)
            add("redirect_uri" to redirectUri)
            add("code_challenge" to challenge)
            add("code_challenge_method" to "S256")
            add("state" to state)
            add("resource" to resource)
            scope?.let { add("scope" to it) }
        }
        val sep = if ('?' in endpoint) "&" else "?"
        return endpoint + sep + params.joinToString("&") { (k, v) -> "${e(k)}=${e(v)}" }
    }
}
