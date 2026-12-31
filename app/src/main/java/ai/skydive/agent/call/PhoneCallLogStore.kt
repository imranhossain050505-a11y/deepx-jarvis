package ai.skydive.agent.call

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class CallTranscriptEntry(
    val speaker: String,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
data class HandledCallRecord(
    val id: String = UUID.randomUUID().toString(),
    val callerName: String,
    val callerNumber: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val engineUsed: String,
    val simulated: Boolean = false,
    val transcript: List<CallTranscriptEntry> = emptyList()
) {
    val durationSec: Long
        get() = ((endedAtMs - startedAtMs).coerceAtLeast(0L) / 1000L)

    val summaryText: String
        get() {
            val callerLines = transcript.filter { it.speaker.equals("Caller", ignoreCase = true) }
                .map { it.text.trim() }
                .filter { it.isNotEmpty() }
            if (callerLines.isNotEmpty()) {
                return callerLines.joinToString(" | ").take(260)
            }
            val jarvisLines = transcript.filter { it.speaker.equals("Jarvis", ignoreCase = true) }
                .map { it.text.trim() }
                .filter { it.isNotEmpty() }
            return if (jarvisLines.isNotEmpty()) {
                "Jarvis greeted caller: ${jarvisLines.first().take(180)}"
            } else {
                "Call answered by Jarvis."
            }
        }
}

/**
 * Local JSON store persisting AI-handled incoming phone calls & transcripts on-device.
 */
object PhoneCallLogStore {
    private const val FILE_NAME = "jarvis_handled_calls.json"
    private const val MAX_RECORDS = 30
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val _records = MutableStateFlow<List<HandledCallRecord>>(emptyList())
    val records: StateFlow<List<HandledCallRecord>> = _records.asStateFlow()

    @Volatile
    private var loaded = false

    private fun storeFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    fun load(context: Context): List<HandledCallRecord> = synchronized(lock) {
        val file = storeFile(context)
        val parsed = if (file.exists()) {
            runCatching {
                json.decodeFromString<List<HandledCallRecord>>(file.readText())
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        loaded = true
        _records.value = parsed
        parsed
    }

    fun list(context: Context): List<HandledCallRecord> {
        if (!loaded) return load(context)
        return _records.value
    }

    fun record(context: Context, entry: HandledCallRecord) = synchronized(lock) {
        if (!loaded) load(context)
        val updated = (listOf(entry) + _records.value).take(MAX_RECORDS)
        _records.value = updated
        runCatching {
            storeFile(context).writeText(json.encodeToString(updated))
        }
    }

    fun clear(context: Context) = synchronized(lock) {
        _records.value = emptyList()
        loaded = true
        runCatching { storeFile(context).delete() }
    }
}
