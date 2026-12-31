package ai.skydive.agent.core

import kotlinx.serialization.json.JsonObject
import java.util.UUID

/**
 * Preferred speech/recognition language selection exposed in Settings.
 */
enum class VoiceLanguagePref(val label: String, val sttTag: String, val wireValue: String) {
    BN_BD("বাংলা BD", "bn-BD", "bn-BD"),
    AUTO("Auto", "bn-BD", "auto"),
    EN_US("English", "en-US", "en-US");

    companion object {
        fun fromWire(raw: String?): VoiceLanguagePref = when (raw?.trim()?.lowercase()) {
            "bn-bd", "bn_bd", "bn", "bangla", "bengali" -> BN_BD
            "en-us", "en_us", "en-in", "en" -> EN_US
            "auto" -> AUTO
            else -> BN_BD
        }
    }
}

/**
 * Represents a sensitive action (placing a phone call, sending WhatsApp/SMS, deleting a file,
 * publishing/uploading) waiting for explicit 1-tap user confirmation inside the calm bottom sheet.
 */
data class PendingConfirmation(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val detail: String,
    val confirmLabel: String = "Confirm",
    val isDestructive: Boolean = false,
    val toolName: String,
    val confirmedArgs: JsonObject,
    val spokenPrompt: String = title
)
