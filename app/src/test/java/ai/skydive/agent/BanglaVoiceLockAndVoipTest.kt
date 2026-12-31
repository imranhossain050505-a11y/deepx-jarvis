package ai.skydive.agent

import ai.skydive.agent.call.VoipCallApp
import ai.skydive.agent.call.VoipCallAssistant
import ai.skydive.agent.core.AgentPrefs
import ai.skydive.agent.core.NetworkProfileManager
import ai.skydive.agent.core.VoiceLanguagePref
import ai.skydive.agent.voice.GeminiLiveTranscribeClient
import ai.skydive.agent.voice.OwnerVoiceLockEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure JVM tests verifying:
 * 1) Removal of Hindi/Indian defaults and Bangladeshi Bengali (bn-BD) configuration
 * 2) Creator Telegram & YouTube default links
 * 3) Owner Voiceprint Lock & Anti-Noise speech gate
 * 4) Adaptive Low-Network profile resolution
 * 5) WhatsApp, imo, Messenger & Telegram VoIP call parsing & incoming call notification detection
 */
class BanglaVoiceLockAndVoipTest {

    @Test
    fun hindiAndIndianDefaultsRemovedAndBanglaConfigured() {
        val names = VoiceLanguagePref.entries.map { it.name }
        assertFalse("Hindi enum must be removed", names.contains("HI_IN"))
        assertFalse("Indian English enum must be replaced", names.contains("EN_IN"))
        assertTrue(names.contains("BN_BD"))
        assertTrue(names.contains("EN_US"))
        assertEquals(VoiceLanguagePref.BN_BD, VoiceLanguagePref.fromWire("hi-IN"))
        assertEquals(VoiceLanguagePref.EN_US, VoiceLanguagePref.fromWire("en-US"))
        assertEquals(listOf("bn-BD", "en-US"), GeminiLiveTranscribeClient.DEFAULT_LANGUAGE_CODES)
        assertFalse(GeminiLiveTranscribeClient.DEFAULT_CUSTOM_VOCAB.contains("ISRO"))
        assertFalse(GeminiLiveTranscribeClient.DEFAULT_CUSTOM_VOCAB.contains("UPI"))
        assertFalse(GeminiLiveTranscribeClient.DEFAULT_CUSTOM_VOCAB.contains("Ratan Tata"))
        assertTrue(GeminiLiveTranscribeClient.DEFAULT_CUSTOM_VOCAB.contains("বাংলাদেশ"))
        assertTrue(GeminiLiveTranscribeClient.DEFAULT_CUSTOM_VOCAB.contains("imo"))
    }

    @Test
    fun creatorLinksUseOwnersTelegramAndYouTube() {
        assertEquals("https://t.me/imi114", AgentPrefs.DEFAULT_TELEGRAM_CHANNEL_URL)
        assertEquals("@imi114", AgentPrefs.DEFAULT_TELEGRAM_HANDLE)
        assertEquals("https://youtube.com/@imranthestylishking?si=GXPBjJnMdjiPF4ms", AgentPrefs.DEFAULT_YOUTUBE_CHANNEL_URL)
        assertEquals("@imranthestylishking", AgentPrefs.DEFAULT_YOUTUBE_HANDLE)
    }

    @Test
    fun ownerVoiceLockRejectsWhiteNoiseAndMatchesSameVoiceprint() {
        // 1) Pure low-level fan/rumble (80 Hz) must be rejected by anti-noise gate
        val fanFrame = synthSinePcm(freqHz = 80.0, durationMs = 20, amp = 900.0)
        val fanMetrics = OwnerVoiceLockEngine.analyzeFrame(fanFrame, fanFrame.size, noiseFloorRms = 120.0, strictNoiseGuard = true)
        assertFalse("Low-frequency fan rumble should be rejected", fanMetrics.isCleanHumanSpeech)

        // 2) Random white noise static must be rejected
        val rng = Random(42)
        val noiseFrame = ByteArray(640)
        for (i in 0 until 320) {
            val s = rng.nextInt(-1800, 1800).toShort()
            noiseFrame[i * 2] = (s.toInt() and 0xFF).toByte()
            noiseFrame[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
        }
        val noiseMetrics = OwnerVoiceLockEngine.analyzeFrame(noiseFrame, noiseFrame.size, noiseFloorRms = 120.0, strictNoiseGuard = true)
        assertFalse("Random white noise should not trigger human speech gate", noiseMetrics.isCleanHumanSpeech)

        // 3) Synthetic voiced speaker A (fundamental 135 Hz + rich speech formants)
        val speakerA1 = synthVoicedPcm(f0Hz = 135.0, formant1Hz = 540.0, formant2Hz = 1480.0, durationMs = 600)
        val speakerA2 = synthVoicedPcm(f0Hz = 138.0, formant1Hz = 560.0, formant2Hz = 1520.0, durationMs = 400)
        // Synthetic different speaker B (higher pitch 275 Hz + bright shifted formants)
        val speakerB = synthVoicedPcm(f0Hz = 275.0, formant1Hz = 950.0, formant2Hz = 2850.0, durationMs = 400)

        val enrolled = OwnerVoiceLockEngine.extractEmbeddingFromPcm(listOf(speakerA1), minVoicedFrames = 10)
        assertNotNull("Enrolled speaker A embedding should succeed", enrolled)
        val sameRes = OwnerVoiceLockEngine.verifyAgainstProfile(enrolled!!.first, listOf(speakerA2), strictMode = false)
        val diffRes = OwnerVoiceLockEngine.verifyAgainstProfile(enrolled.first, listOf(speakerB), strictMode = false)
        assertTrue("Same speaker should match voiceprint (score=${sameRes.score})", sameRes.matched)
        assertTrue("Same speaker score (${sameRes.score}) must beat different speaker (${diffRes.score})", sameRes.score > diffRes.score + 0.08f)
    }

    @Test
    fun lowNetworkProfileCutsVisionBandwidthAndWidensTimeouts() {
        val low = NetworkProfileManager.profileFor("on", slowNetwork = false)
        val std = NetworkProfileManager.profileFor("off", slowNetwork = true)
        val autoSlow = NetworkProfileManager.profileFor("auto", slowNetwork = true)

        assertTrue(low.isLowData)
        assertTrue(low.visionOnDemandOnly)
        assertTrue(low.visionWidth < std.visionWidth)
        assertTrue(low.setupTimeoutMs > std.setupTimeoutMs)
        assertTrue(low.heartbeatTimeoutMs > std.heartbeatTimeoutMs)
        assertFalse(std.isLowData)
        assertTrue(autoSlow.isLowData)
    }

    @Test
    fun voipCallParserAndIncomingDetectionCoverAllFourApps() {
        val wa = VoipCallAssistant.parseVoiceCallCommand("WhatsApp e Rahim ke call dao")
        assertNotNull(wa)
        assertEquals(VoipCallApp.WHATSAPP, wa!!.app)
        assertEquals("Rahim", wa.contactQuery)
        assertFalse(wa.video)

        val imo = VoipCallAssistant.parseVoiceCallCommand("ইমোতে আম্মুকে ভিডিও কল দাও")
        assertNotNull(imo)
        assertEquals(VoipCallApp.IMO, imo!!.app)
        assertEquals("আম্মু", imo.contactQuery)
        assertTrue(imo.video)

        val msg = VoipCallAssistant.parseVoiceCallCommand("Call Karim on Messenger")
        assertNotNull(msg)
        assertEquals(VoipCallApp.MESSENGER, msg!!.app)
        assertEquals("Karim", msg.contactQuery)

        val tg = VoipCallAssistant.parseVoiceCallCommand("Telegram e Hasan ke call kore kotha bolo")
        assertNotNull(tg)
        assertEquals(VoipCallApp.TELEGRAM, tg!!.app)
        assertEquals("Hasan", tg.contactQuery)

        // Incoming ringing call notification -> true
        assertTrue(
            VoipCallAssistant.isIncomingCallNotification(
                packageName = "com.imo.android.imoim",
                category = "call",
                title = "Rahim",
                body = "Incoming voice call",
                actionTitles = listOf("Decline", "Answer")
            )
        )
        // Ongoing active call notification (no Answer action) -> false
        assertFalse(
            VoipCallAssistant.isIncomingCallNotification(
                packageName = "com.whatsapp",
                category = "call",
                title = "Rahim",
                body = "Ongoing voice call",
                actionTitles = listOf("Mute", "Hang up")
            )
        )
    }

    private fun synthSinePcm(freqHz: Double, durationMs: Int, amp: Double): ByteArray {
        val samples = (16_000 * durationMs) / 1000
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val s = (sin(2.0 * PI * freqHz * i / 16_000.0) * amp).toInt().coerceIn(-32767, 32767)
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun synthVoicedPcm(f0Hz: Double, formant1Hz: Double, formant2Hz: Double, durationMs: Int): ByteArray {
        val samples = (16_000 * durationMs) / 1000
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val t = i / 16_000.0
            val sig = 0.50 * sin(2.0 * PI * f0Hz * t) +
                0.28 * sin(2.0 * PI * f0Hz * 2.0 * t) +
                0.35 * sin(2.0 * PI * formant1Hz * t) +
                0.22 * sin(2.0 * PI * formant2Hz * t)
            val s = (sig * 6500.0).toInt().coerceIn(-32767, 32767)
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }
}
