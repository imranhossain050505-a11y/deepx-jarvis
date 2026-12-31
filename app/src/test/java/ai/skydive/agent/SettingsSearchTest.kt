package ai.skydive.agent
import ai.skydive.agent.ui.*
import org.junit.Test
import org.junit.Assert.*

class SettingsSearchTest {
    @Test fun findsRealSections() {
        assertEquals(PrefPage.CONTACT, searchPages("Telegram").first())
        assertEquals(PrefPage.PHONE, searchPages("Whats App").first())
        assertTrue(searchPages("auto scroll").contains(PrefPage.GUIDE))
        assertEquals(PrefPage.ACCESS, searchPages("permissions").first())
        assertEquals(PrefPage.PHONE, searchPages("facebook").first())
        assertEquals(PrefPage.AI, searchPages("gemini").first())
        assertEquals(PrefPage.OFFLINE, searchPages("ऑफलाइन").first())
        assertTrue(searchPages("Custom Connect MCP").isEmpty())
        assertTrue(searchPages("Skills").isEmpty())
    }
    @Test fun emptyAndUnknown() {
        assertEquals(mainPages,searchPages("  "))
        assertTrue(searchPages("unknownzz").isEmpty())
    }
}
