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

    /** resource_metadata="…" from a WWW-Authenticate header, if present. */
    fun resourceMetadataFrom(wwwAuthenticate: String?): String? =
        wwwAuthenticate?.let { Regex("""resource_metadata\s*=\s*"([^"]+)"""").find(it)?.groupValues?.get(1) }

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

    /** Scopes to ask for: only what browsing and playing needs, never generation scopes. */
    fun chooseScopes(supported: List<String>?): String? {
        if (supported.isNullOrEmpty()) return null
        val wanted = listOf("library:read", "library:search", "offline_access")
        return supported.filter { it in wanted }.ifEmpty { null }?.joinToString(" ")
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
