package fi.arcticloon.sunosonos

import fi.arcticloon.sunosonos.suno.McpLogic
import fi.arcticloon.sunosonos.suno.OAuthLogic
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInTest {

    @Test fun discoveryUrls() {
        assertEquals(
            listOf(
                "https://api.suno.com/.well-known/oauth-protected-resource/mcp",
                "https://api.suno.com/.well-known/oauth-protected-resource",
            ),
            OAuthLogic.protectedResourceCandidates("https://api.suno.com/mcp"),
        )
        assertEquals(
            listOf(
                "https://auth.suno.com/.well-known/oauth-authorization-server",
                "https://auth.suno.com/.well-known/openid-configuration",
            ),
            OAuthLogic.authServerCandidates("https://auth.suno.com"),
        )
        assertEquals(
            "https://auth.example.com/.well-known/oauth-authorization-server/tenant1",
            OAuthLogic.authServerCandidates("https://auth.example.com/tenant1").first(),
        )
    }

    @Test fun wwwAuthenticate() {
        assertEquals(
            "https://api.suno.com/.well-known/oauth-protected-resource/mcp",
            OAuthLogic.resourceMetadataFrom(
                "Bearer error=\"invalid_token\", resource_metadata=\"https://api.suno.com/.well-known/oauth-protected-resource/mcp\""
            ),
        )
        assertNull(OAuthLogic.resourceMetadataFrom("Bearer realm=\"x\""))
    }

    @Test fun sunoRealScopes() {
        // scopes_supported as Suno actually publishes it (from the app's diagnostics, 2026-12-13)
        val suno = listOf("api:v0", "credits:spend", "download", "library:read", "library:search",
            "library:write", "offline_access", "profile:read")
        assertEquals("api:v0 library:read library:search offline_access profile:read", OAuthLogic.chooseScopes(suno))
    }

    @Test fun challengeDetails() {
        val h = "Bearer error=\"insufficient_scope\", error_description=\"needs mcp\", scope=\"mcp library:read\", " +
            "resource_metadata=\"https://api.suno.com/.well-known/oauth-protected-resource/mcp\""
        assertEquals("mcp library:read", OAuthLogic.scopeFrom(h))
        assertEquals("insufficient_scope: needs mcp", OAuthLogic.errorFrom(h))
        assertNull(OAuthLogic.errorFrom("Bearer realm=\"x\""))
    }

    @Test fun jwtClaimsForDiagnostics() {
        // header.payload.signature with payload {"aud":"https://api.suno.com/mcp","scope":"library:read"}
        val payload = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"aud":"https://api.suno.com/mcp","scope":"library:read"}""".toByteArray())
        val claims = OAuthLogic.jwtClaims("eyJhbGciOiJub25lIn0.$payload.sig")!!
        assertEquals("https://api.suno.com/mcp", claims.getString("aud"))
        assertNull(OAuthLogic.jwtClaims("opaque-token"))
    }

    @Test fun scopesNeverIncludeGeneration() {
        assertEquals(
            "mcp library:read library:search account:read offline_access",
            OAuthLogic.chooseScopes(listOf("audio:create", "mcp", "library:read", "library:search", "library:write",
                "download", "account:read", "offline_access")),
        )
        assertNull(OAuthLogic.chooseScopes(null))
        assertNull(OAuthLogic.chooseScopes(listOf("audio:create")))
    }

    @Test fun pkce() {
        // Expected value computed independently: base64url(sha256(verifier)) without padding
        assertEquals(
            "tHf72JkuBNYVSFz-gt42GPnOL_D7CBwneG9mrUf0aJo",
            OAuthLogic.codeChallenge("dBjftJeZ4CVP-mJ92K9rpbFr6hYEKkqkUCzFWwU5oCk"),
        )
        val url = OAuthLogic.authorizeUrl("https://auth.suno.com/authorize", "abc", "http://127.0.0.1:8788/callback",
            "ch", "st", "library:read", "https://api.suno.com/mcp")
        assertTrue(url.startsWith("https://auth.suno.com/authorize?response_type=code&client_id=abc"))
        assertTrue("redirect_uri=http%3A%2F%2F127.0.0.1%3A8788%2Fcallback" in url)
        assertTrue("code_challenge_method=S256" in url)
        assertTrue("resource=https%3A%2F%2Fapi.suno.com%2Fmcp" in url)
        assertTrue("scope=library%3Aread" in url)
    }

    @Test fun mcpSseReply() {
        val sse = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\n" +
            "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[{\"type\":\"text\"," +
            "\"text\":\"{\\\"items\\\":[{\\\"id\\\":\\\"a\\\"}],\\\"next_cursor\\\":\\\"c1\\\"}\"}]}}\n\n"
        val msg = McpLogic.findResponse(sse, "text/event-stream", 7)!!
        val payload = McpLogic.toolPayload(msg)
        assertEquals("c1", payload.getString("next_cursor"))
        assertEquals("a", payload.getJSONArray("items").getJSONObject(0).getString("id"))
    }

    @Test fun mcpJsonReplyPrefersStructuredContent() {
        val body = """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"summary"}],
            "structuredContent":{"items":[],"next_cursor":null}}}"""
        val payload = McpLogic.toolPayload(McpLogic.findResponse(body, "application/json", 3)!!)
        assertTrue(payload.has("items"))
    }

    @Test fun mcpToolError() {
        val body = """{"jsonrpc":"2.0","id":4,"result":{"isError":true,"content":[{"type":"text","text":"403 forbidden"}]}}"""
        val msg = McpLogic.findResponse(body, "application/json", 4)!!
        val err = runCatching { McpLogic.toolPayload(msg) }.exceptionOrNull()
        assertEquals("403 forbidden", err?.message)
    }

    @Test fun missingScopeFromSunoToolError() {
        // The exact error Suno returned for playlists-list (2026-12-13)
        val text = """{"error":"this access token lacks the library:write scope; sign in with Suno again to grant it","code":"insufficient_scope"}"""
        val e = McpLogic.toolError(text)
        assertTrue(e is fi.arcticloon.sunosonos.suno.MissingScopeException)
        assertEquals("library:write", (e as fi.arcticloon.sunosonos.suno.MissingScopeException).scope)
        assertEquals("plain failure", McpLogic.toolError("""{"error":"plain failure","code":"x"}""").message)
    }

    @Test fun mcpToolCallArgsDropNulls() {
        val p = McpLogic.toolCallParams("library-list", mapOf("limit" to 50, "cursor" to null))
        val args = p.getJSONObject("arguments")
        assertEquals(50, args.getInt("limit"))
        assertTrue(!args.has("cursor"))
        assertEquals("tools/call", JSONObject(McpLogic.request(1, "tools/call", p)).getString("method"))
    }
}
