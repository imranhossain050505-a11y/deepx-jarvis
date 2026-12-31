package ai.skydive.agent

import ai.skydive.agent.accessibility.UiNodeSnapshot
import ai.skydive.agent.accessibility.UiTreeSnapshot
import ai.skydive.agent.automation.FacebookAutomationPilot
import ai.skydive.agent.automation.FacebookReaction
import ai.skydive.agent.automation.FacebookVoiceCommand
import ai.skydive.agent.ui.HomeTab
import ai.skydive.agent.ui.PrefPage
import ai.skydive.agent.ui.mainPages
import ai.skydive.agent.ui.searchPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests verifying:
 * 1) Removed UI screens (Muse tab, Skills & Knowledge, AI Call Assistant, Custom Connect MCP)
 * 2) Facebook Post extractor (clean author + body + engagement without feed chrome)
 * 3) All 7 Facebook reactions (English, Bangla, Banglish)
 * 4) Bangla / Banglish / English Facebook voice command parsing
 */
class SkillsKnowledgeAndProvidersTest {

    private fun fakeNode(
        id: String,
        label: String,
        top: Int,
        bottom: Int,
        clickable: Boolean = false
    ) = UiNodeSnapshot(
        id = id,
        label = label,
        hint = "",
        className = "android.widget.TextView",
        viewIdResourceName = "",
        leftPx = 40,
        topPx = top,
        rightPx = 1000,
        bottomPx = bottom,
        normCenterX = 0.5f,
        normCenterY = (top + bottom) / 2f / 2400f,
        clickable = clickable,
        editable = false,
        scrollable = false,
        checked = false,
        focused = false,
        password = false
    )

    @Test
    fun removedScreensAndMuseTabAreExcluded() {
        assertFalse(HomeTab.entries.any { it.name == "MUSE" })
        assertTrue(searchPages("muse").isEmpty())
        assertTrue(searchPages("Custom Connect").isEmpty())
        assertTrue(searchPages("Skills").isEmpty())
        assertTrue(searchPages("AI Call Assistant").isEmpty())
        assertTrue(mainPages.contains(PrefPage.PHONE))
        assertTrue(searchPages("facebook").contains(PrefPage.PHONE))
    }

    @Test
    fun facebookPostExtractorReadsCleanAuthorAndBodyWithoutChrome() {
        val tree = UiTreeSnapshot(
            epochId = 1L,
            foregroundPackage = "com.facebook.katana",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 1000L,
            nodes = listOf(
                fakeNode("nav1", "Home", 80, 160, clickable = true),
                fakeNode("nav2", "Notifications", 80, 160, clickable = true),
                fakeNode("a1", "Imran Stylish", 360, 420),
                fakeNode("t1", "2h · Public", 425, 465),
                fakeNode("b1", "আজকের আবহাওয়া দারুণ সুন্দর, নতুন ভিডিও আসছে সন্ধ্যা ৭টায়!", 500, 620),
                fakeNode("sm", "See more", 630, 670, clickable = true),
                fakeNode("e1", "245 likes", 1200, 1240),
                fakeNode("e2", "18 comments", 1200, 1240),
                fakeNode("l1", "Like", 1300, 1380, clickable = true),
                fakeNode("c1", "Comment", 1300, 1380, clickable = true),
                fakeNode("s1", "Share", 1300, 1380, clickable = true)
            )
        )

        val post = FacebookAutomationPilot.extractVisiblePost(tree)
        assertNotNull(post)
        assertEquals("Imran Stylish", post!!.author)
        assertTrue(post.body.contains("নতুন ভিডিও আসছে"))
        assertFalse(post.body.contains("Like"))
        assertFalse(post.body.contains("Comment"))
        assertFalse(post.body.contains("2h"))
        assertTrue(post.hasSeeMore)
        assertTrue(post.engagement.contains("245 likes"))
    }

    @Test
    fun facebookReactionsMatchEnglishBanglaAndBanglish() {
        assertEquals(FacebookReaction.LIKE, FacebookReaction.fromQuery("লাইক"))
        assertEquals(FacebookReaction.LOVE, FacebookReaction.fromQuery("লাভ"))
        assertEquals(FacebookReaction.CARE, FacebookReaction.fromQuery("care"))
        assertEquals(FacebookReaction.HAHA, FacebookReaction.fromQuery("হাহা"))
        assertEquals(FacebookReaction.WOW, FacebookReaction.fromQuery("wow"))
        assertEquals(FacebookReaction.SAD, FacebookReaction.fromQuery("দুঃখ"))
        assertEquals(FacebookReaction.ANGRY, FacebookReaction.fromQuery("রাগ"))
    }

    @Test
    fun facebookVoiceCommandsParseReadReactWritePublishAndComment() {
        assertEquals(FacebookVoiceCommand.ReadPost, FacebookAutomationPilot.parseVoiceCommand("facebook post poro"))
        assertEquals(FacebookVoiceCommand.ReadPost, FacebookAutomationPilot.parseVoiceCommand("read this facebook post"))
        assertEquals(FacebookVoiceCommand.NextPost, FacebookAutomationPilot.parseVoiceCommand("porer post"))

        val loveCmd = FacebookAutomationPilot.parseVoiceCommand("ei post e love react dao")
        assertEquals(FacebookVoiceCommand.React(FacebookReaction.LOVE), loveCmd)

        val hahaCmd = FacebookAutomationPilot.parseVoiceCommand("facebook post e হাহা react দাও")
        assertEquals(FacebookVoiceCommand.React(FacebookReaction.HAHA), hahaCmd)

        val draftCmd = FacebookAutomationPilot.parseVoiceCommand("facebook e post likho আজকের দিনটা দারুণ")
        assertEquals(FacebookVoiceCommand.ComposePost("আজকের দিনটা দারুণ", publishNow = false), draftCmd)

        val publishCmd = FacebookAutomationPilot.parseVoiceCommand("facebook e post koro শুভ সকাল সবাইকে")
        assertEquals(FacebookVoiceCommand.ComposePost("শুভ সকাল সবাইকে", publishNow = true), publishCmd)

        val commentCmd = FacebookAutomationPilot.parseVoiceCommand("ei post e comment koro দারুণ হয়েছে!")
        assertEquals(FacebookVoiceCommand.CommentPost("দারুণ হয়েছে!", submitNow = true), commentCmd)
    }
}
