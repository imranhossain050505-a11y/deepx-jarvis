package ai.skydive.agent.brain

import ai.skydive.agent.core.AgentPrefs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

data class MetaMuseVerification(
    val ok: Boolean,
    val models: List<String> = emptyList(),
    val preferredModel: String = AgentPrefs.DEFAULT_META_MUSE_MODEL,
    val message: String
)

/**
 * Meta Model API (Muse AI by Meta) client helper.
 *
 * Connects to Meta's OpenAI-compatible Model API (`https://api.meta.ai/v1`) using a Bearer API key
 * obtained from the user's Meta Muse developer account (`https://dev.meta.ai`).
 */
object MetaMuseClient {

    private val json = Json { ignoreUnknownKeys = true }

    val DEFAULT_MODELS: List<String> = listOf(
        "muse-spark-1.3",
        "muse-spark-1.2",
        "muse-spark-1.1",
        "muse-wonder-1.0",
        "muse-ember-1.1",
        "muse-ember-1.0"
    )

    private val CHAT_MODEL_RANK: List<String> = listOf(
        "muse-spark-1.3",
        "muse-spark-1.2",
        "muse-spark-1.1",
        "muse-wonder-1.0",
        "muse-ember-1.1",
        "muse-ember-1.0"
    )

    private val SPECIALIZED_MODEL_REGEX = Regex(
        "(?i)(image|transcribe|asr|tts|audio|embedding|moderation|video)"
    )

    fun normalizeBaseUrl(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty().trimEnd('/')
        if (trimmed.isEmpty()) return AgentPrefs.DEFAULT_META_MUSE_BASE_URL
        val withScheme = if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val parsed = runCatching { URI(withScheme) }.getOrNull() ?: return AgentPrefs.DEFAULT_META_MUSE_BASE_URL
        val scheme = parsed.scheme?.lowercase(Locale.US).orEmpty()
        val host = parsed.host?.lowercase(Locale.US).orEmpty()
        val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1"
        if (scheme != "https" && !(scheme == "http" && isLoopback)) {
            return AgentPrefs.DEFAULT_META_MUSE_BASE_URL
        }
        val cleaned = withScheme
            .removeSuffix("/chat/completions")
            .removeSuffix("/models")
            .trimEnd('/')
        return cleaned.ifEmpty { AgentPrefs.DEFAULT_META_MUSE_BASE_URL }
    }

    fun chatCompletionsUrl(baseUrl: String?): String =
        "${normalizeBaseUrl(baseUrl)}/chat/completions"

    fun modelsUrl(baseUrl: String?): String =
        "${normalizeBaseUrl(baseUrl)}/models"

    internal fun parseModelIds(rawBody: String): List<String> {
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return emptyList()
        val entries = (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: return emptyList()
        val rawIds = entries.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull
                ?: (obj["name"] as? JsonPrimitive)?.contentOrNull?.removePrefix("models/")
            id?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()

        val chatModels = rawIds.filterNot { SPECIALIZED_MODEL_REGEX.containsMatchIn(it) }
        val pool = chatModels.ifEmpty { rawIds }
        return pool.sortedWith(
            compareBy<String> { id ->
                val idx = CHAT_MODEL_RANK.indexOfFirst { it.equals(id, ignoreCase = true) }
                if (idx >= 0) idx else Int.MAX_VALUE
            }.thenBy { !it.contains("muse", ignoreCase = true) }
                .thenBy { it.lowercase(Locale.US) }
        )
    }

    fun candidateModels(preferredModel: String): List<String> {
        val clean = preferredModel.trim().ifBlank { AgentPrefs.DEFAULT_META_MUSE_MODEL }
        return (listOf(clean) + DEFAULT_MODELS).distinct()
    }

    fun verifyAndDiscoverModels(
        apiKey: String,
        baseUrl: String = AgentPrefs.DEFAULT_META_MUSE_BASE_URL
    ): MetaMuseVerification {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return MetaMuseVerification(
                ok = false,
                message = "Paste your Meta Muse API key from dev.meta.ai first."
            )
        }
        val endpoint = modelsUrl(baseUrl)
        var conn: HttpURLConnection? = null
        return try {
            val opened = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("Authorization", "Bearer $cleanKey")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "DeepX-Jarvis/${ai.skydive.agent.BuildConfig.VERSION_NAME} (Android)")
            }
            conn = opened
            val code = opened.responseCode
            val body = runCatching {
                val stream = if (code in 200..299) opened.inputStream else opened.errorStream
                stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            }.getOrDefault("")

            when {
                code in 200..299 -> {
                    val discovered = parseModelIds(body)
                    val models = discovered.ifEmpty { DEFAULT_MODELS }
                    val best = models.first()
                    MetaMuseVerification(
                        ok = true,
                        models = models,
                        preferredModel = best,
                        message = "Meta Muse AI connected! Active model: $best (${models.size} models available)."
                    )
                }
                code == 401 || code == 403 -> MetaMuseVerification(
                    ok = false,
                    message = "Meta Muse API key rejected (HTTP $code). Check your key at dev.meta.ai."
                )
                code == 404 -> MetaMuseVerification(
                    ok = true,
                    models = DEFAULT_MODELS,
                    preferredModel = AgentPrefs.DEFAULT_META_MUSE_MODEL,
                    message = "Meta Muse key saved (model list endpoint unavailable; using ${AgentPrefs.DEFAULT_META_MUSE_MODEL})."
                )
                else -> MetaMuseVerification(
                    ok = false,
                    message = "Meta Muse API returned HTTP $code. Check your connection and try again."
                )
            }
        } catch (e: Exception) {
            MetaMuseVerification(
                ok = false,
                message = "Couldn't reach Meta Muse API (${e.javaClass.simpleName}). Check internet and try again."
            )
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
