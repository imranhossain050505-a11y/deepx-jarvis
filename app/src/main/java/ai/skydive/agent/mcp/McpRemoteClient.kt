package ai.skydive.agent.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

data class RemoteMcpTool(
    val name: String,
    val description: String = "",
    val inputSchema: JsonObject = JsonObject(emptyMap()),
    val requiredParams: List<String> = emptyList(),
    val propertyNames: List<String> = emptyList()
)

data class RemoteMcpDiscoveryResult(
    val ok: Boolean,
    val endpointUrl: String,
    val serverName: String = "",
    val serverVersion: String = "",
    val sessionId: String? = null,
    val tools: List<RemoteMcpTool> = emptyList(),
    val message: String
)

data class RemoteMcpCallOutcome(
    val ok: Boolean,
    val toolName: String,
    val text: String,
    val isError: Boolean = false,
    val sessionId: String? = null,
    val rawPayload: JsonObject? = null
)

/**
 * Dependency-free Streamable HTTP MCP Client (JSON-RPC 2.0, MCP 2025-06-18).
 *
 * Connects DeepX-Jarvis outward to remote MCP servers such as:
 * - Muse.ai MCP bridges (e.g., https://api.useapi.net/v1/muse/mcp or self-hosted muse-mcp)
 * - Any standard Streamable HTTP MCP server (JSON or SSE responses, Bearer or custom headers)
 */
object McpRemoteClient {

    const val PROTOCOL_VERSION = "2025-06-18"
    const val CLIENT_NAME = "deepx-jarvis"
    const val MUSE_USEAPI_MCP_URL = "https://api.useapi.net/v1/muse/mcp"

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 25_000

    private val rpcId = AtomicInteger(1)
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Validates and normalizes a remote MCP Streamable HTTP endpoint URL.
     * Enforces HTTPS for all non-loopback hosts; permits HTTP only on localhost/127.0.0.1/::1.
     * Returns empty string if the URL is blank or unsafe.
     */
    fun normalizeEndpointUrl(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty().substringBefore('#').trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val parsed = runCatching { URI(withScheme) }.getOrNull() ?: return ""
        val scheme = parsed.scheme?.lowercase(Locale.US).orEmpty()
        val host = parsed.host?.lowercase(Locale.US).orEmpty()
        if (host.isBlank()) return ""
        val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        if (scheme != "https" && !(scheme == "http" && isLoopback)) {
            return ""
        }
        return withScheme.trimEnd('/')
    }

    /**
     * Parses a Streamable HTTP MCP response body, supporting both direct JSON-RPC payloads
     * and Server-Sent Events (`text/event-stream`) where JSON-RPC messages appear in `data:` lines.
     */
    internal fun parseJsonRpcPayload(rawBody: String, contentType: String? = null): JsonObject? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null

        val isSse = contentType?.lowercase(Locale.US)?.contains("text/event-stream") == true ||
            trimmed.startsWith("event:") || trimmed.startsWith("data:")

        if (!isSse) {
            return runCatching {
                val parsed = json.parseToJsonElement(trimmed)
                when (parsed) {
                    is JsonObject -> parsed
                    is JsonArray -> parsed.firstOrNull { it is JsonObject }?.jsonObject
                    else -> null
                }
            }.getOrNull()
        }

        // Collect multi-line SSE data frames separated by blank lines; prefer the last JSON-RPC
        // message containing `result` or `error`.
        val frames = mutableListOf<JsonObject>()
        val dataBuf = StringBuilder()
        fun flushFrame() {
            val payload = dataBuf.toString().trim()
            dataBuf.setLength(0)
            if (payload.isEmpty() || payload == "[DONE]") return
            runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull()?.let { frames.add(it) }
        }

        for (rawLine in trimmed.lines()) {
            val line = rawLine.trimEnd('\r')
            when {
                line.isEmpty() -> flushFrame()
                line.startsWith("data:") -> {
                    if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                    dataBuf.append(line.removePrefix("data:").trimStart())
                }
            }
        }
        flushFrame()

        return frames.lastOrNull { it.containsKey("result") || it.containsKey("error") }
            ?: frames.lastOrNull()
    }

    fun connectAndDiscover(
        endpointUrl: String,
        bearerToken: String = "",
        extraHeaders: Map<String, String> = emptyMap()
    ): RemoteMcpDiscoveryResult {
        val normalized = normalizeEndpointUrl(endpointUrl)
        if (normalized.isEmpty()) {
            return RemoteMcpDiscoveryResult(
                ok = false,
                endpointUrl = endpointUrl.trim(),
                message = "Invalid MCP URL. Use an https:// endpoint (or http://127.0.0.1 for local)."
            )
        }

        val initParams = buildJsonObject {
            put("protocolVersion", PROTOCOL_VERSION)
            put(
                "capabilities",
                buildJsonObject {
                    put("tools", buildJsonObject {})
                }
            )
            put(
                "clientInfo",
                buildJsonObject {
                    put("name", CLIENT_NAME)
                    put("version", "4.8.0")
                }
            )
        }

        val initResp = postJsonRpc(
            endpointUrl = normalized,
            method = "initialize",
            params = initParams,
            bearerToken = bearerToken,
            sessionId = null,
            extraHeaders = extraHeaders,
            expectResponse = true
        )

        if (!initResp.ok) {
            return RemoteMcpDiscoveryResult(
                ok = false,
                endpointUrl = normalized,
                message = initResp.errorMessage
            )
        }

        val sessionId = initResp.sessionId
        val resultObj = initResp.payload?.get("result") as? JsonObject
        val serverInfo = resultObj?.get("serverInfo") as? JsonObject
        val serverName = serverInfo?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val serverVersion = serverInfo?.get("version")?.jsonPrimitive?.contentOrNull.orEmpty()

        // Best-effort MCP lifecycle notification (`notifications/initialized`)
        runCatching {
            postJsonRpc(
                endpointUrl = normalized,
                method = "notifications/initialized",
                params = JsonObject(emptyMap()),
                bearerToken = bearerToken,
                sessionId = sessionId,
                extraHeaders = extraHeaders,
                expectResponse = false
            )
        }

        val toolsResp = postJsonRpc(
            endpointUrl = normalized,
            method = "tools/list",
            params = JsonObject(emptyMap()),
            bearerToken = bearerToken,
            sessionId = sessionId,
            extraHeaders = extraHeaders,
            expectResponse = true
        )

        if (!toolsResp.ok) {
            return RemoteMcpDiscoveryResult(
                ok = false,
                endpointUrl = normalized,
                serverName = serverName,
                serverVersion = serverVersion,
                sessionId = sessionId,
                message = "Connected to ${serverName.ifBlank { "MCP server" }}, but tools/list failed: ${toolsResp.errorMessage}"
            )
        }

        val tools = parseTools(toolsResp.payload)
        val label = serverName.ifBlank { URI(normalized).host ?: "MCP server" }
        return RemoteMcpDiscoveryResult(
            ok = true,
            endpointUrl = normalized,
            serverName = serverName,
            serverVersion = serverVersion,
            sessionId = toolsResp.sessionId ?: sessionId,
            tools = tools,
            message = "Connected to $label (${tools.size} tools ready)."
        )
    }

    fun callTool(
        endpointUrl: String,
        bearerToken: String = "",
        toolName: String,
        arguments: JsonObject = JsonObject(emptyMap()),
        sessionId: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): RemoteMcpCallOutcome {
        val normalized = normalizeEndpointUrl(endpointUrl)
        if (normalized.isEmpty()) {
            return RemoteMcpCallOutcome(
                ok = false,
                toolName = toolName,
                text = "Invalid remote MCP URL.",
                isError = true
            )
        }

        var activeSession = sessionId
        if (activeSession.isNullOrBlank()) {
            val init = connectAndDiscover(normalized, bearerToken, extraHeaders)
            if (!init.ok) {
                return RemoteMcpCallOutcome(
                    ok = false,
                    toolName = toolName,
                    text = init.message,
                    isError = true
                )
            }
            activeSession = init.sessionId
        }

        val callParams = buildJsonObject {
            put("name", toolName)
            put("arguments", arguments)
        }

        var resp = postJsonRpc(
            endpointUrl = normalized,
            method = "tools/call",
            params = callParams,
            bearerToken = bearerToken,
            sessionId = activeSession,
            extraHeaders = extraHeaders,
            expectResponse = true
        )

        // Retry once with a fresh session if the previous Mcp-Session-Id expired
        if (!resp.ok && (resp.httpCode == 400 || resp.httpCode == 404) && !sessionId.isNullOrBlank()) {
            val reinit = connectAndDiscover(normalized, bearerToken, extraHeaders)
            if (reinit.ok) {
                activeSession = reinit.sessionId
                resp = postJsonRpc(
                    endpointUrl = normalized,
                    method = "tools/call",
                    params = callParams,
                    bearerToken = bearerToken,
                    sessionId = activeSession,
                    extraHeaders = extraHeaders,
                    expectResponse = true
                )
            }
        }

        if (!resp.ok) {
            return RemoteMcpCallOutcome(
                ok = false,
                toolName = toolName,
                text = resp.errorMessage,
                isError = true,
                sessionId = activeSession
            )
        }

        val payload = resp.payload
        val resultObj = payload?.get("result") as? JsonObject
        val isToolError = resultObj?.get("isError")?.jsonPrimitive?.booleanOrNull == true
        val extracted = extractToolResultText(resultObj)
        return RemoteMcpCallOutcome(
            ok = !isToolError,
            toolName = toolName,
            text = extracted.ifBlank { resultObj?.toString().orEmpty().ifBlank { "Done." } },
            isError = isToolError,
            sessionId = resp.sessionId ?: activeSession,
            rawPayload = resultObj
        )
    }

    /**
     * Chooses the most suitable prompt/chat/task tool from a remote MCP tool list when a user
     * enters natural text like `ask muse <prompt>` or `/mcp <prompt>`.
     */
    fun pickBestPromptTool(tools: List<RemoteMcpTool>): Pair<RemoteMcpTool, String>? {
        if (tools.isEmpty()) return null
        val preferredToolKeywords = listOf("chat", "ask", "prompt", "task", "message", "run", "muse", "agent", "search")
        val preferredParamNames = listOf("prompt", "message", "task", "query", "text", "input", "instruction", "content")

        val ranked = tools.sortedBy { tool ->
            val hay = "${tool.name} ${tool.description}".lowercase(Locale.US)
            val idx = preferredToolKeywords.indexOfFirst { hay.contains(it) }
            if (idx >= 0) idx else Int.MAX_VALUE
        }
        for (tool in ranked) {
            val matchParam = preferredParamNames.firstOrNull { candidate ->
                tool.requiredParams.any { it.equals(candidate, ignoreCase = true) }
            } ?: preferredParamNames.firstOrNull { candidate ->
                tool.propertyNames.any { it.equals(candidate, ignoreCase = true) }
            } ?: tool.requiredParams.firstOrNull()
                ?: tool.propertyNames.firstOrNull()
            if (matchParam != null) return tool to matchParam
        }
        return ranked.first() to "prompt"
    }

    internal fun parseTools(payload: JsonObject?): List<RemoteMcpTool> {
        val resultObj = payload?.get("result") as? JsonObject ?: return emptyList()
        val toolsArr = resultObj["tools"] as? JsonArray ?: return emptyList()
        return toolsArr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val desc = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val schema = obj["inputSchema"] as? JsonObject ?: JsonObject(emptyMap())
            val required = (schema["required"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .orEmpty()
            val props = (schema["properties"] as? JsonObject)?.keys?.toList().orEmpty()
            RemoteMcpTool(
                name = name,
                description = desc,
                inputSchema = schema,
                requiredParams = required,
                propertyNames = props
            )
        }
    }

    internal fun extractToolResultText(resultObj: JsonObject?): String {
        if (resultObj == null) return ""
        val contentArr = resultObj["content"] as? JsonArray
        val parts = mutableListOf<String>()
        if (contentArr != null) {
            for (item in contentArr) {
                val obj = item as? JsonObject ?: continue
                val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim()
                if (!text.isNullOrEmpty()) {
                    parts.add(text)
                }
            }
        }
        if (parts.isNotEmpty()) return parts.joinToString("\n")
        val structured = resultObj["structuredContent"]
        if (structured != null) return structured.toString()
        return ""
    }

    private data class RpcHttpResult(
        val ok: Boolean,
        val httpCode: Int,
        val payload: JsonObject? = null,
        val sessionId: String? = null,
        val errorMessage: String = ""
    )

    private fun postJsonRpc(
        endpointUrl: String,
        method: String,
        params: JsonObject,
        bearerToken: String,
        sessionId: String?,
        extraHeaders: Map<String, String>,
        expectResponse: Boolean
    ): RpcHttpResult {
        val bodyJson = buildJsonObject {
            put("jsonrpc", "2.0")
            if (expectResponse) {
                put("id", rpcId.getAndIncrement())
            }
            put("method", method)
            put("params", params)
        }.toString()

        var conn: HttpURLConnection? = null
        return try {
            val opened = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json, text/event-stream")
                setRequestProperty("MCP-Protocol-Version", PROTOCOL_VERSION)
                setRequestProperty("User-Agent", "DeepX-Jarvis/4.8.0 (Android MCP Client)")
                val cleanToken = bearerToken.trim()
                if (cleanToken.isNotEmpty()) {
                    val authVal = if (cleanToken.startsWith("Bearer ", ignoreCase = true)) {
                        cleanToken
                    } else {
                        "Bearer $cleanToken"
                    }
                    setRequestProperty("Authorization", authVal)
                }
                if (!sessionId.isNullOrBlank()) {
                    setRequestProperty("Mcp-Session-Id", sessionId.trim())
                }
                for ((k, v) in extraHeaders) {
                    if (k.isNotBlank() && v.isNotBlank()) {
                        setRequestProperty(k.trim(), v.trim())
                    }
                }
            }
            conn = opened
            opened.outputStream.use { it.write(bodyJson.toByteArray(StandardCharsets.UTF_8)) }

            val code = opened.responseCode
            val respSession = opened.getHeaderField("Mcp-Session-Id")?.trim()?.takeIf { it.isNotEmpty() }
            val contentType = opened.contentType
            val rawBody = runCatching {
                val stream = if (code in 200..299) opened.inputStream else opened.errorStream
                stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            }.getOrDefault("")

            if (code == 202 || (!expectResponse && code in 200..299)) {
                return RpcHttpResult(ok = true, httpCode = code, payload = null, sessionId = respSession ?: sessionId)
            }

            if (code !in 200..299) {
                val errHint = when (code) {
                    401, 403 -> "Authentication failed (HTTP $code). Check your MCP Bearer token."
                    404 -> "MCP endpoint not found (HTTP 404). Check the server URL."
                    else -> "MCP server returned HTTP $code${rawBody.take(180).takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()}"
                }
                return RpcHttpResult(ok = false, httpCode = code, sessionId = respSession, errorMessage = errHint)
            }

            val parsed = parseJsonRpcPayload(rawBody, contentType)
                ?: return RpcHttpResult(
                    ok = false,
                    httpCode = code,
                    sessionId = respSession,
                    errorMessage = "MCP server returned an empty or non-JSON-RPC response."
                )

            val rpcErr = parsed["error"] as? JsonObject
            if (rpcErr != null) {
                val msg = rpcErr["message"]?.jsonPrimitive?.contentOrNull ?: rpcErr.toString()
                return RpcHttpResult(
                    ok = false,
                    httpCode = code,
                    payload = parsed,
                    sessionId = respSession ?: sessionId,
                    errorMessage = "MCP error: $msg"
                )
            }

            RpcHttpResult(
                ok = true,
                httpCode = code,
                payload = parsed,
                sessionId = respSession ?: sessionId
            )
        } catch (e: Exception) {
            RpcHttpResult(
                ok = false,
                httpCode = 0,
                errorMessage = "Could not reach MCP server (${e.javaClass.simpleName}: ${e.message ?: "network error"})."
            )
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
