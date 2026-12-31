package ai.skydive.agent

import ai.skydive.agent.mcp.AntiGemBridgeHelper
import ai.skydive.agent.mcp.McpBackend
import ai.skydive.agent.mcp.McpRemoteClient
import ai.skydive.agent.mcp.McpResourceDefinition
import ai.skydive.agent.mcp.McpServer
import ai.skydive.agent.mcp.McpToolCallResult
import ai.skydive.agent.mcp.McpToolDefinition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

/**
 * Pure JVM end-to-end verification for v4.8.0 Two-Way Muse.ai MCP:
 * 1) Outbound Streamable HTTP MCP Client (McpRemoteClient) against live McpServer + SSE parsing
 * 2) Inbound RFC 9728 + OAuth 2.1 + PKCE S256 + RFC 7591 registration for muse.ai Custom Connectors
 * 3) Trusted muse.ai CORS/Origin guard & AntiGemBridgeHelper Muse connector generators
 */
class MuseMcpTwoWayTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun remoteMcpUrlNormalizationAndSseParsingWork() {
        assertEquals("https://api.useapi.net/v1/muse/mcp", McpRemoteClient.normalizeEndpointUrl("https://api.useapi.net/v1/muse/mcp/"))
        assertEquals("https://api.useapi.net/v1/muse/mcp", McpRemoteClient.normalizeEndpointUrl("api.useapi.net/v1/muse/mcp#frag"))
        assertEquals("http://127.0.0.1:8789/mcp", McpRemoteClient.normalizeEndpointUrl("http://127.0.0.1:8789/mcp"))
        // Non-loopback plaintext HTTP must be rejected
        assertEquals("", McpRemoteClient.normalizeEndpointUrl("http://insecure.example.com/mcp"))
        assertEquals("", McpRemoteClient.normalizeEndpointUrl(""))

        val sseBody = """
            event: message
            data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":50}}

            event: message
            data: {"jsonrpc":"2.0","id":7,"result":{"content":[{"type":"text","text":"Muse SSE reply OK"}]}}
        """.trimIndent()
        val parsed = McpRemoteClient.parseJsonRpcPayload(sseBody, "text/event-stream")
        assertNotNull(parsed)
        assertEquals("Muse SSE reply OK", McpRemoteClient.extractToolResultText(parsed!!["result"]!!.jsonObject))
    }

    @Test
    fun remoteMcpClientDiscoversAndCallsToolsEndToEnd() {
        var capturedPrompt = ""
        val backend = object : McpBackend {
            override fun listTools(): List<McpToolDefinition> = listOf(
                McpToolDefinition(
                    name = "muse_ask",
                    description = "Send a task prompt to Meta Muse",
                    inputSchema = buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("prompt", buildJsonObject { put("type", "string") })
                        })
                        put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("prompt")) })
                    }
                ),
                McpToolDefinition(
                    name = "get_status",
                    description = "Check server health",
                    inputSchema = buildJsonObject { put("type", "object") }
                )
            )
            override fun listResources(): List<McpResourceDefinition> = emptyList()
            override fun readResource(uri: String): String = "{}"
            override fun call(name: String, arguments: JsonObject): McpToolCallResult {
                if (name == "muse_ask") {
                    capturedPrompt = arguments["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    return McpToolCallResult(buildJsonObject {
                        put("ok", true)
                        put("echo", "Muse received: $capturedPrompt")
                    })
                }
                return McpToolCallResult(buildJsonObject { put("ok", true) })
            }
        }

        val port = ServerSocket(0).use { it.localPort }
        val token = "sk_muse_client_test_token_9876543210"
        val server = McpServer(port = port, expectedToken = token, backend = backend)
        server.start()
        try {
            val endpoint = "http://127.0.0.1:$port/mcp"

            // 1. Bad token fails with 401
            val bad = McpRemoteClient.connectAndDiscover(endpoint, "wrong_token")
            assertFalse(bad.ok)
            assertTrue(bad.message.contains("401"))

            // 2. Valid token initializes, negotiates session, and discovers tools
            val disc = McpRemoteClient.connectAndDiscover(endpoint, token)
            assertTrue(disc.message, disc.ok)
            assertEquals(McpServer.SERVER_NAME, disc.serverName)
            assertFalse(disc.sessionId.isNullOrBlank())
            assertEquals(2, disc.tools.size)

            // 3. Smart prompt tool picker picks `muse_ask` + `prompt`
            val picked = McpRemoteClient.pickBestPromptTool(disc.tools)
            assertNotNull(picked)
            assertEquals("muse_ask", picked!!.first.name)
            assertEquals("prompt", picked.second)

            // 4. End-to-end tools/call works with Bengali UTF-8 text
            val outcome = McpRemoteClient.callTool(
                endpointUrl = endpoint,
                bearerToken = token,
                toolName = picked.first.name,
                arguments = buildJsonObject { put(picked.second, "হ্যালো মিউজ এমসিপি") },
                sessionId = disc.sessionId
            )
            assertTrue(outcome.text, outcome.ok)
            assertFalse(outcome.isError)
            assertEquals("হ্যালো মিউজ এমসিপি", capturedPrompt)
            assertTrue(outcome.text.contains("হ্যালো মিউজ এমসিপি"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun museOAuth21PkceFlowAndOriginPolicyWorkEndToEnd() {
        val backend = object : McpBackend {
            override fun listTools(): List<McpToolDefinition> = listOf(
                McpToolDefinition("get_status", "Status tool", buildJsonObject { put("type", "object") })
            )
            override fun listResources(): List<McpResourceDefinition> = emptyList()
            override fun readResource(uri: String): String = "{}"
            override fun call(name: String, arguments: JsonObject): McpToolCallResult =
                McpToolCallResult(buildJsonObject { put("ok", true); put("tool", name) })
        }

        val port = ServerSocket(0).use { it.localPort }
        val pairingToken = "sk_owner_pairing_token_abcdef123456"
        val server = McpServer(port = port, expectedToken = pairingToken, backend = backend)
        server.start()
        try {
            val base = "http://127.0.0.1:$port"

            // 1. Origin policy: allow https://muse.ai, https://platform.muse.ai, https://claude.ai, & same-origin HTTPS tunnel; reject untrusted
            assertEquals(204, rawOptions("$base/mcp", "https://muse.ai"))
            assertEquals(204, rawOptions("$base/mcp", "https://platform.muse.ai"))
            assertEquals(204, rawOptions("$base/mcp", "https://claude.ai"))
            assertEquals(204, rawOptions("$base/mcp", "https://demo-tunnel.tunnelmole.net", hostHeader = "demo-tunnel.tunnelmole.net"))
            assertEquals(403, rawOptions("$base/mcp", "https://evil.example.com"))
            assertEquals(403, rawOptions("$base/mcp", "https://evil.example.com", hostHeader = "demo-tunnel.tunnelmole.net"))

            // 2. Unauthenticated /mcp returns 401 with RFC 9728 resource_metadata pointer
            val unauthConn = (URL("$base/mcp").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("X-Forwarded-Proto", "https")
                setRequestProperty("X-Forwarded-Host", "jarvis-demo.trycloudflare.com")
            }
            unauthConn.outputStream.use { it.write("{}".toByteArray()) }
            assertEquals(401, unauthConn.responseCode)
            val wwwAuth = unauthConn.getHeaderField("WWW-Authenticate").orEmpty()
            assertTrue(wwwAuth, wwwAuth.contains("https://jarvis-demo.trycloudflare.com/.well-known/oauth-protected-resource"))
            unauthConn.disconnect()

            // 3. RFC 9728 Protected Resource Metadata + OAuth Authorization Server Metadata
            val prm = getJson("$base/.well-known/oauth-protected-resource", mapOf(
                "X-Forwarded-Proto" to "https",
                "X-Forwarded-Host" to "jarvis-demo.trycloudflare.com"
            ))
            assertEquals("https://jarvis-demo.trycloudflare.com/mcp", prm["resource"]?.jsonPrimitive?.contentOrNull)

            val asm = getJson("$base/.well-known/oauth-authorization-server", mapOf(
                "X-Forwarded-Proto" to "https",
                "X-Forwarded-Host" to "jarvis-demo.trycloudflare.com"
            ))
            assertEquals("https://jarvis-demo.trycloudflare.com/oauth/authorize", asm["authorization_endpoint"]?.jsonPrimitive?.contentOrNull)
            assertEquals("https://jarvis-demo.trycloudflare.com/oauth/token", asm["token_endpoint"]?.jsonPrimitive?.contentOrNull)
            assertEquals("S256", asm["code_challenge_methods_supported"]?.jsonArray?.first()?.jsonPrimitive?.contentOrNull)

            // Path-suffixed & OpenID discovery aliases also resolve cleanly for diverse Custom Connectors
            val asmMcp = getJson("$base/.well-known/oauth-authorization-server/mcp", mapOf(
                "X-Forwarded-Proto" to "https",
                "X-Forwarded-Host" to "jarvis-demo.trycloudflare.com"
            ))
            assertEquals("https://jarvis-demo.trycloudflare.com/oauth/token", asmMcp["token_endpoint"]?.jsonPrimitive?.contentOrNull)
            val oidc = getJson("$base/.well-known/openid-configuration", mapOf(
                "X-Forwarded-Proto" to "https",
                "X-Forwarded-Host" to "jarvis-demo.trycloudflare.com"
            ))
            assertEquals("https://jarvis-demo.trycloudflare.com/oauth/authorize", oidc["authorization_endpoint"]?.jsonPrimitive?.contentOrNull)

            // 4. Dynamic client registration (RFC 7591)
            val regResp = postJson("$base/oauth/register", """{"client_name":"Meta Muse","redirect_uris":["https://muse.ai/oauth/callback"]}""")
            assertEquals(201, regResp.first)
            val clientId = json.parseToJsonElement(regResp.second).jsonObject["client_id"]!!.jsonPrimitive.content
            assertTrue(clientId.startsWith("muse_cli_"))

            // 5. PKCE S256 verifier + challenge
            val verifier = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2w3x4y5z6"
            val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
            )
            val redirectUri = "https://muse.ai/oauth/callback"

            // Unsafe redirect_uri rejected on GET /oauth/authorize
            val unsafeAuth = getStatus("$base/oauth/authorize?client_id=$clientId&redirect_uri=javascript:alert(1)&code_challenge=$challenge&code_challenge_method=S256")
            assertEquals(400, unsafeAuth)

            // Valid GET /oauth/authorize serves HTML form
            val formStatus = getStatus(
                "$base/oauth/authorize?client_id=$clientId&redirect_uri=${URLEncoder.encode(redirectUri, "UTF-8")}&state=st_42&code_challenge=$challenge&code_challenge_method=S256"
            )
            assertEquals(200, formStatus)

            // Wrong pairing token rejected on POST /oauth/authorize
            val wrongApprove = postForm(
                "$base/oauth/authorize",
                mapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "state" to "st_42",
                    "code_challenge" to challenge,
                    "pairing_token" to "wrong_token"
                )
            )
            assertEquals(403, wrongApprove.first)

            // Same-origin HTTPS tunnel browser POST to /oauth/authorize must succeed (302), not 403 Forbidden Origin!
            val sameOriginTunnelApprove = rawPostFormWithOrigin(
                url = "$base/oauth/authorize",
                hostHeader = "demo-tunnel.tunnelmole.net",
                originHeader = "https://demo-tunnel.tunnelmole.net",
                fields = mapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "state" to "st_tunnel",
                    "code_challenge" to challenge,
                    "pairing_token" to pairingToken
                )
            )
            assertEquals(302, sameOriginTunnelApprove)

            // Valid pairing token redirects 302 with single-use authorization code
            val okApprove = postForm(
                "$base/oauth/authorize",
                mapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "state" to "st_42",
                    "code_challenge" to challenge,
                    "pairing_token" to pairingToken
                )
            )
            assertEquals(302, okApprove.first)
            val loc = okApprove.second
            assertTrue(loc, loc.startsWith("$redirectUri?"))
            val queryParams = URI(loc).rawQuery.split('&').associate {
                val p = it.split('=', limit = 2)
                p[0] to p.getOrElse(1) { "" }
            }
            val authCode = queryParams["code"].orEmpty()
            assertEquals("st_42", queryParams["state"])
            assertTrue(authCode.startsWith("sk_code_"))

            // Wrong PKCE verifier rejected (and code stays consumed -> replay impossible)
            // First test a second fresh code for wrong verifier, then real code for valid exchange:
            val okApprove2 = postForm(
                "$base/oauth/authorize",
                mapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "state" to "st_43",
                    "code_challenge" to challenge,
                    "pairing_token" to pairingToken
                )
            )
            val authCode2 = URI(okApprove2.second).rawQuery.substringAfter("code=").substringBefore('&')
            val badPkce = postForm(
                "$base/oauth/token",
                mapOf(
                    "grant_type" to "authorization_code",
                    "code" to authCode2,
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "code_verifier" to "wrong_verifier_value_that_is_over_43_characters_long_12345"
                )
            )
            assertEquals(400, badPkce.first)

            // Valid PKCE exchange returns OAuth Bearer access_token
            val tokResp = postForm(
                "$base/oauth/token",
                mapOf(
                    "grant_type" to "authorization_code",
                    "code" to authCode,
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "code_verifier" to verifier
                )
            )
            assertEquals(200, tokResp.first)
            val tokJson = json.parseToJsonElement(tokResp.third).jsonObject
            val accessToken = tokJson["access_token"]!!.jsonPrimitive.content
            assertTrue(accessToken.startsWith("sk_oauth_"))

            // Replay of consumed authCode must fail
            val replay = postForm(
                "$base/oauth/token",
                mapOf(
                    "grant_type" to "authorization_code",
                    "code" to authCode,
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "code_verifier" to verifier
                )
            )
            assertEquals(400, replay.first)

            // Issued OAuth access_token works directly against POST /mcp!
            val disc = McpRemoteClient.connectAndDiscover("$base/mcp", accessToken)
            assertTrue(disc.message, disc.ok)
            assertEquals(1, disc.tools.size)
            assertEquals("get_status", disc.tools.first().name)
        } finally {
            server.stop()
        }
    }

    @Test
    fun museConnectorHelperGeneratesValidPromptsAndTunnelCommands() {
        assertEquals("https://demo.trycloudflare.com/mcp", AntiGemBridgeHelper.normalizePublicMcpUrl("demo.trycloudflare.com"))
        assertEquals("https://demo.trycloudflare.com/mcp", AntiGemBridgeHelper.normalizePublicMcpUrl("https://demo.trycloudflare.com/mcp/"))
        val prompt = AntiGemBridgeHelper.museCustomConnectorPrompt("https://demo.trycloudflare.com")
        assertTrue(prompt.contains("https://demo.trycloudflare.com/mcp"))
        assertTrue(prompt.contains("Auth: OAuth"))
        assertTrue(AntiGemBridgeHelper.tunnelmoleCommand(8789).contains("8789"))
        assertTrue(AntiGemBridgeHelper.cloudflareQuickTunnelCommand(8789).contains("127.0.0.1:8789"))
        assertTrue(AntiGemBridgeHelper.tailscaleFunnelCommand(8789).contains("8789"))
    }

    private fun rawOptions(url: String, origin: String, hostHeader: String? = null): Int {
        val uri = URI(url)
        val host = hostHeader ?: "${uri.host}:${uri.port}"
        val extra = if (hostHeader != null) "X-Forwarded-Proto: https\r\nX-Forwarded-Host: $hostHeader\r\n" else ""
        val raw = "OPTIONS ${uri.rawPath} HTTP/1.1\r\n" +
            "Host: $host\r\n" +
            extra +
            "Origin: $origin\r\n" +
            "Connection: close\r\n\r\n"
        java.net.Socket(uri.host, uri.port).use { sock ->
            sock.soTimeout = 5_000
            sock.getOutputStream().write(raw.toByteArray(StandardCharsets.ISO_8859_1))
            sock.getOutputStream().flush()
            val statusLine = sock.getInputStream().bufferedReader(StandardCharsets.ISO_8859_1).readLine().orEmpty()
            return statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        }
    }

    private fun rawPostFormWithOrigin(
        url: String,
        hostHeader: String,
        originHeader: String,
        fields: Map<String, String>
    ): Int {
        val uri = URI(url)
        val body = fields.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val raw = "POST ${uri.rawPath} HTTP/1.1\r\n" +
            "Host: $hostHeader\r\n" +
            "X-Forwarded-Proto: https\r\n" +
            "X-Forwarded-Host: $hostHeader\r\n" +
            "Origin: $originHeader\r\n" +
            "Content-Type: application/x-www-form-urlencoded\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        java.net.Socket(uri.host, uri.port).use { sock ->
            sock.soTimeout = 5_000
            sock.getOutputStream().write(raw.toByteArray(StandardCharsets.ISO_8859_1))
            sock.getOutputStream().write(bodyBytes)
            sock.getOutputStream().flush()
            val statusLine = sock.getInputStream().bufferedReader(StandardCharsets.ISO_8859_1).readLine().orEmpty()
            return statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        }
    }

    private fun getStatus(url: String): Int {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
        }
        return try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private fun getJson(url: String, headers: Map<String, String> = emptyMap()): JsonObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            assertEquals(200, conn.responseCode)
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            json.parseToJsonElement(body).jsonObject
        } finally {
            conn.disconnect()
        }
    }

    private fun postJson(url: String, body: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to (stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty())
        } finally {
            conn.disconnect()
        }
    }

    private fun postForm(url: String, fields: Map<String, String>): Triple<Int, String, String> {
        val form = fields.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        return try {
            conn.outputStream.use { it.write(form.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location").orEmpty()
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            Triple(code, loc, body)
        } finally {
            conn.disconnect()
        }
    }
}
