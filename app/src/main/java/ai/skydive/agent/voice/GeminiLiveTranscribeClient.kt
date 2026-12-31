package ai.skydive.agent.voice

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dedicated Google AI Studio Live Transcription client using `gemini-3.5-transcribe-live`
 * over `BidiGenerateContent` WebSocket.
 *
 * Delivers:
 *  - Accurate Bangladeshi Bengali (bn-BD) and English speech recognition
 *  - Custom vocabulary biasing for common Bangladeshi words, apps, and voice commands
 *  - Real-time `interimInputTranscription` partial captions + finalized `inputTranscription` events
 *  - Seamless coexistence with `gemini-3.8-live` (screen + voice + actions) in the same Live API stack
 */
class GeminiLiveTranscribeClient(
    private val onInterim: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onClosed: (String) -> Unit = {}
) {
    companion object {
        const val MODEL = "gemini-3.5-transcribe-live"
        const val SAMPLE_RATE = 16_000

        val DEFAULT_LANGUAGE_CODES = listOf("bn-BD", "en-US")

        val DEFAULT_CUSTOM_VOCAB = listOf(
            "Jarvis", "Deepx", "বাংলাদেশ", "ঢাকা", "বিকাশ", "নগদ", "রকেট",
            "হোয়াটসঅ্যাপ", "ইমো", "মেসেঞ্জার", "টেলিগ্রাম", "ইউটিউব",
            "WhatsApp", "imo", "Messenger", "Telegram", "YouTube",
            "bKash", "Nagad", "Settings", "Wi-Fi", "Google AI Studio", "Gemini"
        )

        internal fun buildSetupJson(
            languageCodes: List<String> = DEFAULT_LANGUAGE_CODES,
            customVocabulary: List<String> = DEFAULT_CUSTOM_VOCAB
        ): String = buildJsonObject {
            put("setup", buildJsonObject {
                put("model", "models/$MODEL")
                put("generationConfig", buildJsonObject {
                    put("responseModalities", buildJsonArray { add(JsonPrimitive("TEXT")) })
                })
                put("inputAudioTranscription", buildJsonObject {
                    val langs = languageCodes.ifEmpty { DEFAULT_LANGUAGE_CODES }
                    put("languageCodes", buildJsonArray {
                        langs.forEach { add(JsonPrimitive(it)) }
                    })
                    val vocab = customVocabulary.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(1_000)
                    if (vocab.isNotEmpty()) {
                        put("customVocabulary", buildJsonArray {
                            vocab.forEach { add(JsonPrimitive(it)) }
                        })
                    }
                })
            })
        }.toString()

        internal fun buildAudioPacket(pcm16: ByteArray, length: Int = pcm16.size): String = buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("audio", buildJsonObject {
                    put("mimeType", "audio/pcm;rate=$SAMPLE_RATE")
                    put("data", Base64.encodeToString(pcm16, 0, length, Base64.NO_WRAP))
                })
            })
        }.toString()

        internal fun buildEndPacket(): String = buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("audioStreamEnd", true)
            })
        }.toString()
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val connected = AtomicBoolean(false)
    @Volatile private var ws: LightweightTlsWebSocket? = null
    @Volatile private var setupLatch: CountDownLatch? = null

    fun isConnected(): Boolean = connected.get() && ws?.isOpen() == true

    fun connect(
        apiKey: String,
        languageCodes: List<String> = emptyList(),
        customVocabulary: List<String> = DEFAULT_CUSTOM_VOCAB
    ): Boolean {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return false
        close()
        val latch = CountDownLatch(1)
        setupLatch = latch
        val uri = URI("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent")
        val socket = LightweightTlsWebSocket(
            uri = uri,
            extraHeaders = mapOf("x-goog-api-key" to cleanKey),
            connectTimeoutMs = 3_000,
            readTimeoutMs = 45_000,
            onTextFrame = { frame -> handleFrame(frame) },
            onClosed = { reason ->
                connected.set(false)
                setupLatch?.countDown()
                onClosed(reason)
            }
        )
        if (!socket.connect() || !socket.sendText(buildSetupJson(languageCodes, customVocabulary))) {
            socket.abortNow()
            return false
        }
        val ready = latch.await(3_000L, TimeUnit.MILLISECONDS) && socket.isOpen()
        if (!ready) {
            socket.abortNow()
            return false
        }
        ws = socket
        connected.set(true)
        return true
    }

    fun sendPcmChunk(pcm16: ByteArray, length: Int = pcm16.size): Boolean =
        isConnected() && ws?.sendText(buildAudioPacket(pcm16, length)) == true

    fun endUtterance(): Boolean =
        isConnected() && ws?.sendText(buildEndPacket()) == true

    private fun handleFrame(raw: String) {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        if (root.containsKey("setupComplete")) {
            setupLatch?.countDown()
            return
        }
        val sc = root["serverContent"]?.jsonObject ?: return
        sc["interimInputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }?.let(onInterim)
        sc["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }?.let(onFinal)
    }

    fun close() {
        connected.set(false)
        setupLatch?.countDown()
        val old = ws
        ws = null
        old?.abortNow()
    }
}
