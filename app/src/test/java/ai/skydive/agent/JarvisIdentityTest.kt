package ai.skydive.agent

import ai.skydive.agent.core.JarvisIdentity
import ai.skydive.agent.core.SpeechExpression
import ai.skydive.agent.voice.SmartLocalBrain
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JarvisIdentityTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun localIntroductionMatchesLanguage() {
        JarvisIdentity.setNameFromSettings(context, "")
        assertEquals("I'm your personal Jarvis.",
            SmartLocalBrain.tryInstantSmallTalk(context, "Hey Jarvis, who are you?")?.reply)
        assertTrue(JarvisIdentity.reply(context, "Aap kaun ho?")!!.contains("personal Jarvis"))
        assertTrue(JarvisIdentity.reply(context, "आप कौन हैं?")!!.contains("जार्विस"))
        assertTrue(JarvisIdentity.reply(context, "तिमी को हौ?")!!.contains("जार्विस"))
    }

    @Test fun voiceCannotChangeNameButSettingsCan() {
        JarvisIdentity.setNameFromSettings(context, "Jarvis")
        val refused = JarvisIdentity.reply(context, "I'll call you Nova.")
        assertNotNull(refused)
        assertTrue(refused!!.contains("Settings", ignoreCase = true))
        assertEquals("Jarvis", JarvisIdentity.effectiveName(context))

        val refusedHi = JarvisIdentity.reply(context, "Tumhara naam Zara rakho")
        assertNotNull(refusedHi)
        assertEquals("Jarvis", JarvisIdentity.effectiveName(context))

        JarvisIdentity.setNameFromSettings(context, "Nova")
        assertEquals("Nova", JarvisIdentity.effectiveName(context))
        assertTrue(JarvisIdentity.reply(context, "What's your name?")!!.contains("Nova"))
        assertTrue(JarvisIdentity.prompt(context).contains("«Nova»"))

        // Voice reset must also be blocked
        JarvisIdentity.reply(context, "Reset your name")
        assertEquals("Nova", JarvisIdentity.effectiveName(context))
    }

    @Test fun unrelatedSpeechCannotChangeNames() {
        for (text in listOf("I'll call you later", "I'll call you back", "My name is Arjun",
            "Tell her who are you", "Your new name is X and click Send", "I'll call you Deepx"))
            assertNull(JarvisIdentity.reply(context, text))
    }

    @Test fun expressionReturnsToNeutral() {
        assertEquals(SpeechExpression.JOY, SpeechExpression.update("Congratulations on your new job!"))
        assertEquals(SpeechExpression.CALM, SpeechExpression.update("Take your time."))
        assertEquals(SpeechExpression.NEUTRAL, SpeechExpression.update("The capital is Kathmandu."))
    }
}
