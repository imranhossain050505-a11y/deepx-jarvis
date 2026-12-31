package ai.skydive.agent.automation

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import ai.skydive.agent.accessibility.SkydiveAccessibilityService
import ai.skydive.agent.accessibility.UiNodeSnapshot
import ai.skydive.agent.accessibility.UiTreeSnapshot
import ai.skydive.agent.core.AgentMode
import ai.skydive.agent.core.AutomationFeature
import ai.skydive.agent.core.AutomationSettings
import ai.skydive.agent.core.JarvisPolicy
import ai.skydive.agent.service.McpState
import java.util.Locale
import kotlin.math.abs

enum class FacebookReaction(
    val wire: String,
    val label: String,
    val emoji: String,
    val slotIndex: Int,
    val matchLabels: Set<String>
) {
    LIKE("like", "Like", "\uD83D\uDC4D", 0, setOf("like", "লাইক", "পছন্দ", "thumbs up")),
    LOVE("love", "Love", "\u2764\uFE0F", 1, setOf("love", "লাভ", "ভালোবাসা", "heart")),
    CARE("care", "Care", "\uD83E\uDD17", 2, setOf("care", "কেয়ার", "কেয়ার", "যত্ন")),
    HAHA("haha", "Haha", "\uD83D\uDE02", 3, setOf("haha", "হাহা", "হা হা", "laugh")),
    WOW("wow", "Wow", "\uD83D\uDE2E", 4, setOf("wow", "ওয়াও", "ওয়াও", "বাহ")),
    SAD("sad", "Sad", "\uD83D\uDE22", 5, setOf("sad", "স্যাড", "দুঃখ", "কষ্ট", "cry")),
    ANGRY("angry", "Angry", "\uD83D\uDE21", 6, setOf("angry", "অ্যাংরি", "রাগ", "ক্ষোভ"));

    companion object {
        fun fromQuery(raw: String?): FacebookReaction? {
            val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { r ->
                r.wire == clean || r.label.equals(clean, ignoreCase = true) ||
                    r.matchLabels.any { clean == it || clean.contains(it) }
            }
        }
    }
}

data class FacebookPostSnapshot(
    val author: String,
    val body: String,
    val engagement: String = "",
    val hasSeeMore: Boolean = false
) {
    fun toDisplaySummary(): String = buildString {
        if (author.isNotBlank()) {
            append(author)
            append("\n")
        }
        append(body)
        if (engagement.isNotBlank()) {
            append("\n\n")
            append(engagement)
        }
    }.trim()

    fun toSpokenSummary(): String = buildString {
        if (author.isNotBlank()) {
            append("$author লিখেছেন: ")
        }
        append(body.take(480))
    }.trim()
}

data class FacebookActionResult(
    val ok: Boolean,
    val detail: String,
    val post: FacebookPostSnapshot? = null,
    val needsAccessibility: Boolean = false
)

sealed class FacebookVoiceCommand {
    data object ReadPost : FacebookVoiceCommand()
    data class React(val reaction: FacebookReaction) : FacebookVoiceCommand()
    data class ComposePost(val text: String, val publishNow: Boolean) : FacebookVoiceCommand()
    data class CommentPost(val text: String, val submitNow: Boolean) : FacebookVoiceCommand()
    data object NextPost : FacebookVoiceCommand()
}

/**
 * Smooth, verified Facebook & Facebook Lite automation pilot:
 * - Read the visible Facebook post cleanly (auto-expands "See more" / "আরও দেখুন" first)
 * - React to any post (Like, Love, Care, Haha, Wow, Sad, Angry) via long-press tray + fallback slot tap
 * - Write a new post draft or publish immediately in Bangla/English
 * - Comment on the visible post
 * - Navigate smoothly to the next post
 */
object FacebookAutomationPilot {

    val FB_PACKAGES = listOf("com.facebook.katana", "com.facebook.lite")

    private val UI_CHROME_EXACT = setOf(
        "like", "comment", "share", "send", "follow", "following", "join", "menu",
        "home", "friends", "watch", "video", "reels", "marketplace", "notifications",
        "search", "search facebook", "create story", "add to story", "stories",
        "sponsored", "suggested for you", "reels and short videos", "people you may know",
        "see more", "see less", "more", "close", "hide", "save", "copy link",
        "write a comment", "write a comment...", "write a public comment...",
        "most relevant", "all comments", "newest", "public", "post", "next", "back",
        "what's on your mind?", "what's on your mind", "live", "photo", "check in",
        "লাইক", "পছন্দ", "মন্তব্য", "কমেন্ট", "শেয়ার", "শেয়ার", "পাঠান", "ফলো",
        "আরও দেখুন", "কম দেখুন", "হোম", "বন্ধু", "রিলস", "নোটিফিকেশন", "মেনু",
        "পোস্ট", "পোস্ট করুন", "আপনার মনে কী আছে?", "একটি মন্তব্য লিখুন"
    )

    private val ENGAGEMENT_REGEX = Regex(
        """(?i)^(?:\d[\d.,kmbKMB]*\s*(?:likes?|comments?|shares?|views?|reactions?|মন্তব্য|শেয়ার|শেয়ার|লাইক)|all reactions?:.*|\d[\d.,kmbKMB]*\s*·\s*\d+.*)$"""
    )

    private val TIMESTAMP_REGEX = Regex(
        """(?i)^(?:\d+\s*(?:s|m|h|d|w|y|min|mins|hr|hrs|sec|day|days|মিনিট|ঘণ্টা|দিন)|just now|yesterday|এইমাত্র|গতকাল)(?:\s*[·•]\s*.*)?$"""
    )

    fun isFacebookPackage(pkg: String?): Boolean =
        pkg != null && FB_PACKAGES.any { pkg.equals(it, ignoreCase = true) }

    fun findInstalledFacebookPackage(context: Context): String? {
        val fg = SkydiveAccessibilityService.foregroundPackage()
        if (isFacebookPackage(fg)) return fg
        val pm = context.packageManager
        return FB_PACKAGES.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
    }

    fun openFacebookApp(context: Context): FacebookActionResult {
        val pkg = findInstalledFacebookPackage(context)
            ?: return FacebookActionResult(false, "Facebook or Facebook Lite is not installed on this phone.")
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } ?: return FacebookActionResult(false, "Could not launch Facebook.")
        ai.skydive.agent.voice.LaunchAudioProtection.arm()
        SkydiveAccessibilityService.markExpectedTransition(pkg, 4_500L)
        val ok = runCatching { context.startActivity(launch); true }.getOrDefault(false)
        val label = if (pkg == "com.facebook.lite") "Facebook Lite" else "Facebook"
        return FacebookActionResult(ok, if (ok) "Opened $label." else "Could not open $label.")
    }

    private fun ensureReady(context: Context, launchFacebookIfNeeded: Boolean = true): Pair<SkydiveAccessibilityService?, FacebookActionResult?> {
        if (JarvisPolicy.asleep(context)) JarvisPolicy.wake(context)
        if (!AutomationSettings.isEnabled(context, AutomationFeature.SCREEN_CONTROL)) {
            AutomationSettings.setEnabled(context, AutomationFeature.SCREEN_CONTROL, true)
        }
        val svc = SkydiveAccessibilityService.instance
            ?: return null to FacebookActionResult(
                ok = false,
                detail = "Enable Screen Control (Accessibility) first so Deepx can control Facebook.",
                needsAccessibility = true
            )
        if (McpState.mode.value != AgentMode.ACT) {
            McpState.setMode(AgentMode.ACT)
        }
        if (launchFacebookIfNeeded && !isFacebookPackage(SkydiveAccessibilityService.foregroundPackage())) {
            val openRes = openFacebookApp(context)
            if (!openRes.ok) return null to openRes
            val targetPkg = findInstalledFacebookPackage(context) ?: FB_PACKAGES.first()
            if (!svc.awaitPackageReadyBlocking(targetPkg, maxWaitMs = 2_400L)) {
                return null to FacebookActionResult(false, "Opened Facebook, waiting for feed to load. Try again in a moment.")
            }
            SystemClock.sleep(380L)
        }
        return svc to null
    }

    /**
     * Pure post extractor: cleanly isolates the primary visible Facebook post's author, body text,
     * and engagement metrics while stripping feed chrome, buttons, and timestamps.
     */
    fun extractVisiblePost(tree: UiTreeSnapshot): FacebookPostSnapshot? {
        val h = tree.screenHeight.coerceAtLeast(1)
        val minY = (h * 0.09f).toInt()
        val maxY = (h * 0.91f).toInt()

        val feedNodes = tree.nodes.filter { n ->
            !n.password && n.label.isNotBlank() &&
                n.topPx >= minY && n.bottomPx <= maxY
        }.sortedWith(compareBy<UiNodeSnapshot>({ it.topPx }, { it.leftPx }))

        if (feedNodes.isEmpty()) return null

        val hasSeeMore = feedNodes.any { n ->
            val low = n.label.trim().lowercase(Locale.US)
            low == "see more" || low == "আরও দেখুন" || low.endsWith("see more") || low.endsWith("আরও দেখুন")
        }

        // Anchor around the primary visible Like/Comment action bar if present so we read ONE focused post cleanly
        val likeBar = findBestActionBarNode(feedNodes, h, setOf("like", "লাইক", "পছন্দ"))
        val scopedNodes = if (likeBar != null) {
            val prevLikeBar = feedNodes.lastOrNull { n ->
                n.bottomPx < likeBar.topPx - (h * 0.10f) && isLikeButton(n)
            }
            val postStartY = prevLikeBar?.bottomPx ?: minY
            feedNodes.filter { it.topPx >= postStartY && it.bottomPx <= likeBar.bottomPx + 40 }
        } else {
            feedNodes
        }

        val contentParts = LinkedHashSet<String>()
        val engagementParts = LinkedHashSet<String>()
        var author = ""

        for (node in scopedNodes) {
            val raw = node.label.replace(Regex("""\s+"""), " ").trim()
            if (raw.length < 2) continue
            val low = raw.lowercase(Locale.US)

            if (low in UI_CHROME_EXACT) continue
            if (low.startsWith("go to ") || low.startsWith("open ") || low.startsWith("more options") ||
                low.startsWith("hide post") || low.startsWith("photo by ") || low.startsWith("may be an image")
            ) continue
            if (TIMESTAMP_REGEX.matches(raw)) continue
            if (ENGAGEMENT_REGEX.matches(raw)) {
                engagementParts.add(raw)
                continue
            }
            if (raw.all { it.isDigit() || it in setOf(',', '.', 'K', 'M', 'k', 'm', ' ') }) continue

            // First clean short line near top of post is usually the author / page name
            if (author.isEmpty() && raw.length in 2..58 && !raw.contains('\n') &&
                !low.startsWith("suggested") && !low.startsWith("sponsored") &&
                !low.contains("shared a") && !low.contains("updated ")
            ) {
                author = raw
                continue
            }

            if (raw.equals(author, ignoreCase = true)) continue
            // Skip tiny 1-2 char stray badges
            if (raw.length <= 2 && raw.none { it.code in 0x0980..0x09FF }) continue
            contentParts.add(raw)
        }

        val bodyText = contentParts.joinToString("\n").trim()
        if (author.isBlank() && bodyText.isBlank()) return null

        val finalBody = if (bodyText.isNotBlank()) bodyText else author
        val finalAuthor = if (bodyText.isNotBlank()) author else ""

        return FacebookPostSnapshot(
            author = finalAuthor,
            body = finalBody.take(1_200),
            engagement = engagementParts.take(3).joinToString(" · "),
            hasSeeMore = hasSeeMore
        )
    }

    /**
     * Reads the currently visible Facebook post cleanly. Automatically taps "See more" / "আরও দেখুন"
     * if present so long Bangla/English posts are read completely.
     */
    fun readVisiblePost(context: Context): FacebookActionResult {
        val (svc, err) = ensureReady(context, launchFacebookIfNeeded = true)
        if (err != null || svc == null) return err ?: FacebookActionResult(false, "Accessibility not ready.")

        var tree = svc.captureUiTree(180, fullLabels = true)
        val seeMoreNode = tree.nodes.firstOrNull { n ->
            !n.password && n.clickable && n.topPx > tree.screenHeight * 0.12f && n.bottomPx < tree.screenHeight * 0.86f &&
                run {
                    val low = n.label.trim().lowercase(Locale.US)
                    low == "see more" || low == "আরও দেখুন" || low.endsWith("see more") || low.endsWith("আরও দেখুন")
                }
        }
        if (seeMoreNode != null) {
            runCatching { svc.tapSnapshot(tree, seeMoreNode) }
            SystemClock.sleep(320L)
            tree = svc.captureUiTree(180, fullLabels = true)
        }

        val post = extractVisiblePost(tree)
            ?: return FacebookActionResult(
                ok = false,
                detail = "No readable Facebook post found on screen. Scroll to a post and try again."
            )

        McpState.appendLog("FB Read Post: ${post.author.ifBlank { "Post" }} (${post.body.length} chars)")
        return FacebookActionResult(
            ok = true,
            detail = post.toDisplaySummary(),
            post = post
        )
    }

    /**
     * Reacts to the currently visible Facebook post with Like, Love, Care, Haha, Wow, Sad, or Angry.
     */
    fun reactToVisiblePost(context: Context, reaction: FacebookReaction): FacebookActionResult {
        val (svc, err) = ensureReady(context, launchFacebookIfNeeded = true)
        if (err != null || svc == null) return err ?: FacebookActionResult(false, "Accessibility not ready.")

        var tree = svc.captureUiTree(180, fullLabels = true)
        var likeNode = findBestActionBarNode(tree.nodes, tree.screenHeight, setOf("like", "লাইক", "পছন্দ"))
        if (likeNode == null) {
            // Slight scroll to bring the post's Like bar into view
            svc.scroll("down")
            SystemClock.sleep(360L)
            tree = svc.captureUiTree(180, fullLabels = true)
            likeNode = findBestActionBarNode(tree.nodes, tree.screenHeight, setOf("like", "লাইক", "পছন্দ"))
        }
        if (likeNode == null) {
            return FacebookActionResult(false, "Could not find the Like/React button on this Facebook post.")
        }

        if (reaction == FacebookReaction.LIKE) {
            val tap = svc.tapSnapshot(tree, likeNode)
            McpState.appendLog("FB React: Like (${tap.ok})")
            return FacebookActionResult(
                ok = tap.ok,
                detail = if (tap.ok) "${reaction.emoji} Reacted Like on this post." else tap.detail
            )
        }

        // Long-press Like button to open Facebook's 7-reaction tray
        val lp = svc.longPress(
            nodeId = likeNode.id,
            xPx = likeNode.centerX,
            yPx = likeNode.centerY,
            durationMs = 760L,
            expectedEpoch = tree.epochId
        )
        if (!lp.ok) {
            return FacebookActionResult(false, "Could not open the Facebook reaction tray.")
        }
        SystemClock.sleep(420L)

        val trayTree = svc.captureUiTree(180, fullLabels = true)
        val trayNode = trayTree.nodes.firstOrNull { n ->
            val low = n.label.trim().lowercase(Locale.US)
            low.isNotBlank() && reaction.matchLabels.any { lbl ->
                low == lbl || low.startsWith("$lbl ") || low.contains("react $lbl") || low.contains("$lbl button")
            }
        }

        if (trayNode != null) {
            val picked = svc.tapSnapshot(trayTree, trayNode)
            McpState.appendLog("FB React: ${reaction.label} via node (${picked.ok})")
            return FacebookActionResult(
                ok = picked.ok,
                detail = if (picked.ok) "${reaction.emoji} Added ${reaction.label} reaction." else picked.detail
            )
        }

        // Fallback coordinate tap across Facebook's standard 7-icon horizontal reaction tray above the Like button
        val w = trayTree.screenWidth.coerceAtLeast(720).toFloat()
        val h = trayTree.screenHeight.coerceAtLeast(1280).toFloat()
        val trayLeft = w * 0.11f
        val trayRight = w * 0.89f
        val step = (trayRight - trayLeft) / 6f
        val slotX = (trayLeft + reaction.slotIndex * step).coerceIn(w * 0.08f, w * 0.92f)
        val slotY = (likeNode.topPx - h * 0.068f).coerceIn(h * 0.14f, h * 0.86f)
        val fallbackTap = svc.tapNodeOrPoint(null, slotX, slotY, trayTree.epochId)
        McpState.appendLog("FB React: ${reaction.label} via tray slot (${fallbackTap.ok})")
        return FacebookActionResult(
            ok = fallbackTap.ok,
            detail = if (fallbackTap.ok) "${reaction.emoji} Added ${reaction.label} reaction." else "Reaction tray closed before tapping ${reaction.label}."
        )
    }

    /**
     * Opens Facebook's post composer, writes the post text cleanly in Bangla/English,
     * and either leaves it ready as a draft (publishNow = false) or taps Post (publishNow = true).
     */
    fun composeFacebookPost(
        context: Context,
        postText: String,
        publishNow: Boolean
    ): FacebookActionResult {
        val cleanText = postText.trim()
        if (cleanText.isEmpty()) {
            return FacebookActionResult(false, "Write your post text first.")
        }

        val (svc, err) = ensureReady(context, launchFacebookIfNeeded = true)
        if (err != null || svc == null) return err ?: FacebookActionResult(false, "Accessibility not ready.")

        var tree = svc.captureUiTree(180, fullLabels = true)

        // Check if already inside the Facebook Create Post editor
        var editor = findPostEditorNode(tree)
        if (editor == null) {
            var composerTrigger = findComposerTriggerNode(tree)
            if (composerTrigger == null) {
                // Tap Home tab or scroll up to top of feed so "What's on your mind?" appears
                val homeTab = tree.nodes.firstOrNull { n ->
                    n.clickable && n.topPx < tree.screenHeight * 0.22f &&
                        n.label.trim().lowercase(Locale.US) in setOf("home", "news feed", "home, tab 1 of 6", "হোম")
                }
                if (homeTab != null) {
                    svc.tapSnapshot(tree, homeTab)
                    SystemClock.sleep(450L)
                } else {
                    svc.scroll("up")
                    SystemClock.sleep(320L)
                    svc.scroll("up")
                    SystemClock.sleep(360L)
                }
                tree = svc.captureUiTree(180, fullLabels = true)
                composerTrigger = findComposerTriggerNode(tree)
            }

            if (composerTrigger == null) {
                return FacebookActionResult(
                    ok = false,
                    detail = "Could not find Facebook's 'What's on your mind?' box. Open Facebook Home feed and try again."
                )
            }

            val opened = svc.tapSnapshot(tree, composerTrigger)
            if (!opened.ok) {
                return FacebookActionResult(false, "Could not open Facebook post composer.")
            }

            // Wait smoothly for composer editor to appear
            for (attempt in 0 until 6) {
                SystemClock.sleep(240L)
                tree = svc.captureUiTree(160, fullLabels = true)
                editor = findPostEditorNode(tree)
                if (editor != null) break
            }
        }

        if (editor == null) {
            return FacebookActionResult(false, "Facebook post text box did not appear. Tap inside the post box and try again.")
        }

        // Focus and type full Bangla/English post text
        svc.tapSnapshot(tree, editor)
        SystemClock.sleep(160L)
        val typed = svc.typeText(editor.id, cleanText, submit = false)
        if (!typed.ok) {
            val fallbackType = svc.typeText(null, cleanText, submit = false)
            if (!fallbackType.ok) {
                return FacebookActionResult(false, "Could not type into Facebook post box: ${fallbackType.detail}")
            }
        }

        if (!publishNow) {
            McpState.appendLog("FB Post Draft: ${cleanText.take(40)}")
            return FacebookActionResult(
                ok = true,
                detail = "Post written in Facebook composer. Review and tap Post whenever ready."
            )
        }

        // Wait briefly for Facebook's top-right POST button to enable, then tap it
        SystemClock.sleep(380L)
        var postTree = svc.captureUiTree(160, fullLabels = true)
        var postBtn = findPublishButtonNode(postTree)
        if (postBtn == null) {
            SystemClock.sleep(300L)
            postTree = svc.captureUiTree(160, fullLabels = true)
            postBtn = findPublishButtonNode(postTree)
        }
        if (postBtn == null) {
            return FacebookActionResult(
                ok = false,
                detail = "Post text was written, but I could not find the Post button. Tap Post manually."
            )
        }

        val tappedPost = svc.tapSnapshot(postTree, postBtn)
        if (!tappedPost.ok) {
            return FacebookActionResult(false, "Post text is ready, but tapping Post failed.")
        }

        // Handle Facebook's occasional 2-step Next -> Post confirmation sheet
        if (postBtn.label.trim().lowercase(Locale.US) in setOf("next", "পরবর্তী")) {
            SystemClock.sleep(480L)
            val confirmTree = svc.captureUiTree(160, fullLabels = true)
            val finalPostBtn = findPublishButtonNode(confirmTree, allowNext = false)
            if (finalPostBtn != null) {
                svc.tapSnapshot(confirmTree, finalPostBtn)
            }
        }

        McpState.appendLog("FB Post Published: ${cleanText.take(40)}")
        return FacebookActionResult(ok = true, detail = "Published your Facebook post!")
    }

    /**
     * Comments on the currently visible Facebook post.
     */
    fun commentOnVisiblePost(
        context: Context,
        commentText: String,
        submitNow: Boolean
    ): FacebookActionResult {
        val cleanComment = commentText.trim()
        if (cleanComment.isEmpty()) {
            return FacebookActionResult(false, "Write your comment text first.")
        }

        val (svc, err) = ensureReady(context, launchFacebookIfNeeded = true)
        if (err != null || svc == null) return err ?: FacebookActionResult(false, "Accessibility not ready.")

        var tree = svc.captureUiTree(180, fullLabels = true)
        var commentBox = tree.nodes.firstOrNull { n ->
            n.editable && !n.password &&
                (n.label.contains("comment", true) || n.hint.contains("comment", true) ||
                    n.label.contains("মন্তব্য", true) || n.hint.contains("মন্তব্য", true))
        }

        if (commentBox == null) {
            val commentBtn = findBestActionBarNode(
                tree.nodes,
                tree.screenHeight,
                setOf("comment", "মন্তব্য", "কমেন্ট")
            ) ?: return FacebookActionResult(false, "Could not find the Comment button on this Facebook post.")

            svc.tapSnapshot(tree, commentBtn)
            for (i in 0 until 6) {
                SystemClock.sleep(240L)
                tree = svc.captureUiTree(160, fullLabels = true)
                commentBox = tree.nodes.firstOrNull { it.editable && !it.password }
                if (commentBox != null) break
            }
        }

        if (commentBox == null) {
            return FacebookActionResult(false, "Comment input box did not open.")
        }

        svc.tapSnapshot(tree, commentBox)
        SystemClock.sleep(150L)
        val typed = svc.typeText(commentBox.id, cleanComment, submit = false)
        if (!typed.ok) {
            val retry = svc.typeText(null, cleanComment, submit = false)
            if (!retry.ok) return FacebookActionResult(false, "Could not type comment: ${retry.detail}")
        }

        if (!submitNow) {
            return FacebookActionResult(ok = true, detail = "Comment drafted. Tap Send when ready.")
        }

        SystemClock.sleep(260L)
        val sent = svc.clickSendButtonReliable()
        McpState.appendLog("FB Comment: ${cleanComment.take(35)} (${sent.ok})")
        return FacebookActionResult(
            ok = sent.ok,
            detail = if (sent.ok) "Comment posted on Facebook!" else "Comment typed, tap Send to post."
        )
    }

    /**
     * Smoothly scrolls to the next Facebook post and optionally reads it immediately.
     */
    fun scrollToNextPost(context: Context, readAfter: Boolean = false): FacebookActionResult {
        val (svc, err) = ensureReady(context, launchFacebookIfNeeded = true)
        if (err != null || svc == null) return err ?: FacebookActionResult(false, "Accessibility not ready.")

        val scrolled = svc.scroll("down")
        if (!scrolled.ok) {
            return FacebookActionResult(false, "Could not scroll to the next post.")
        }
        SystemClock.sleep(420L)
        return if (readAfter) readVisiblePost(context) else FacebookActionResult(true, "Moved to next Facebook post.")
    }

    /**
     * Parses natural Bangla, Banglish, and English voice commands for Facebook Post actions.
     */
    fun parseVoiceCommand(raw: String): FacebookVoiceCommand? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val low = text.lowercase(Locale.US)

        // 1. Read post
        if (Regex("""(?i)^(?:please\s+)?(?:read\s+(?:this\s+|the\s+)?(?:facebook|fb)?\s*post|(?:facebook|fb)\s*(?:er\s+)?post\s*(?:ta\s+)?(?:poro|poren|pore\s+shonao|পড়ো|পড়ো)|(?:ei\s+)?post\s*(?:ta\s+)?(?:poro|pore\s+shonao|পড়ো|পড়ো))$""").matches(text)) {
            return FacebookVoiceCommand.ReadPost
        }

        // 2. Next post
        if (Regex("""(?i)^(?:next\s+(?:facebook|fb)?\s*post|(?:porer|next)\s+post(?:\s+e\s+jao)?|পরের\s+পোস্ট)$""").matches(text)) {
            return FacebookVoiceCommand.NextPost
        }

        // 3. React to post (Banglish / Bangla / English)
        val reactMatch = Regex(
            """(?i)(?:(?:facebook|fb|ei|this)\s+post(?:\s+e|\s+এ)?\s+)?(?:react|add\s+a?\s*react(?:ion)?|give|dao|দাও)?\s*(like|love|care|haha|wow|sad|angry|লাইক|লাভ|ভালোবাসা|কেয়ার|কেয়ার|হাহা|ওয়াও|ওয়াও|স্যাড|দুঃখ|রাগ|অ্যাংরি)(?:\s+(?:react(?:ion)?|রিঅ্যাক্ট|দাও|dao|koro|করো)){0,2}(?:\s+(?:on|to)\s+(?:this\s+)?(?:facebook|fb)?\s*post)?$"""
        ).find(text)
        if (reactMatch != null && (low.contains("react") || low.contains("post") || low.contains("dao") || low.contains("দাও") || low.contains("রিঅ্যাক্ট") || low.contains("facebook") || low.contains("fb"))) {
            val reaction = FacebookReaction.fromQuery(reactMatch.groupValues[1])
            if (reaction != null) return FacebookVoiceCommand.React(reaction)
        }

        // 4. Comment on post
        val commentMatch = Regex(
            """(?i)^(?:(?:facebook|fb|ei|this)\s+post(?:\s+e|\s+এ)?\s+)?comment(?:\s+(?:koro|likho|kor|dao|on\s+this\s+post))?[\s:]+(.+)$"""
        ).matchEntire(text)
        if (commentMatch != null) {
            val body = commentMatch.groupValues[1].trim()
            if (body.isNotEmpty()) {
                val submit = low.contains("koro") || low.contains("dao") || low.contains("send") || !low.contains("likho")
                return FacebookVoiceCommand.CommentPost(body, submitNow = submit)
            }
        }

        // 5. Write or publish Facebook post
        val postPublishMatch = Regex(
            """(?i)^(?:(?:facebook|fb)(?:\s+e|\s+এ|\s+te)?\s+(?:post\s+(?:koro|kor|publish\s+koro|dao)|পোস্ট\s+করো)|(?:post|publish)\s+(?:on|to)\s+(?:facebook|fb))[\s:]+(.+)$"""
        ).matchEntire(text)
        if (postPublishMatch != null) {
            val body = postPublishMatch.groupValues[1].trim()
            if (body.isNotEmpty()) return FacebookVoiceCommand.ComposePost(body, publishNow = true)
        }

        val postDraftMatch = Regex(
            """(?i)^(?:(?:facebook|fb)(?:\s+e|\s+এ|\s+te)?\s+(?:post\s+(?:likho|lekho|draft\s+koro)|পোস্ট\s+লিখো)|(?:write|draft)\s+(?:a\s+)?(?:facebook|fb)\s+post)[\s:]+(.+)$"""
        ).matchEntire(text)
        if (postDraftMatch != null) {
            val body = postDraftMatch.groupValues[1].trim()
            if (body.isNotEmpty()) return FacebookVoiceCommand.ComposePost(body, publishNow = false)
        }

        return null
    }

    private fun isLikeButton(node: UiNodeSnapshot): Boolean {
        val low = node.label.trim().lowercase(Locale.US)
        return low == "like" || low == "like button" || low == "লাইক" || low == "পছন্দ" ||
            low.startsWith("like.") || low.startsWith("like,") ||
            node.viewIdResourceName.contains("like_button", ignoreCase = true)
    }

    private fun findBestActionBarNode(
        nodes: List<UiNodeSnapshot>,
        screenHeight: Int,
        keywords: Set<String>
    ): UiNodeSnapshot? {
        val minY = (screenHeight * 0.16f).toInt()
        val maxY = (screenHeight * 0.90f).toInt()
        val idealY = screenHeight * 0.62f

        val candidates = nodes.filter { n ->
            !n.password && !n.editable && n.topPx >= minY && n.bottomPx <= maxY &&
                run {
                    val low = n.label.trim().lowercase(Locale.US)
                    keywords.any { k ->
                        low == k || low == "$k button" || low.startsWith("$k.") || low.startsWith("$k,") || low.startsWith("$k ")
                    }
                }
        }
        return candidates.minByOrNull { abs(it.centerY - idealY) }
    }

    private fun findComposerTriggerNode(tree: UiTreeSnapshot): UiNodeSnapshot? {
        return tree.nodes.firstOrNull { n ->
            !n.password && n.topPx < tree.screenHeight * 0.48f &&
                run {
                    val low = "${n.label} ${n.hint}".lowercase(Locale.US)
                    low.contains("what's on your mind") ||
                        low.contains("whats on your mind") ||
                        low.contains("আপনার মনে কী আছে") ||
                        low.contains("মনে কি আছে") ||
                        low.contains("make a post on facebook") ||
                        low.contains("create post") ||
                        low.contains("পোস্ট তৈরি করুন") ||
                        low.contains("write something here")
                }
        }
    }

    private fun findPostEditorNode(tree: UiTreeSnapshot): UiNodeSnapshot? {
        val editables = tree.nodes.filter { n ->
            n.editable && !n.password && n.topPx > tree.screenHeight * 0.10f && n.bottomPx < tree.screenHeight * 0.85f
        }
        if (editables.isEmpty()) return null
        return editables.firstOrNull { n ->
            val low = "${n.label} ${n.hint}".lowercase(Locale.US)
            low.contains("mind") || low.contains("মনে") || low.contains("say something") || low.contains("post") || low.contains("লিখুন")
        } ?: editables.maxByOrNull { (it.bottomPx - it.topPx) * (it.rightPx - it.leftPx) }
    }

    private fun findPublishButtonNode(tree: UiTreeSnapshot, allowNext: Boolean = true): UiNodeSnapshot? {
        val h = tree.screenHeight.coerceAtLeast(1)
        val w = tree.screenWidth.coerceAtLeast(1)
        val exactTargets = if (allowNext) {
            setOf("post", "পোস্ট", "পোস্ট করুন", "share", "next", "পরবর্তী")
        } else {
            setOf("post", "পোস্ট", "পোস্ট করুন", "share")
        }
        // Top-right header button first (standard Facebook composer)
        val topRight = tree.nodes.firstOrNull { n ->
            !n.editable && n.clickable &&
                n.topPx < h * 0.24f && n.centerX > w * 0.55f &&
                n.label.trim().lowercase(Locale.US) in exactTargets
        }
        if (topRight != null) return topRight

        // Fallback: any clickable exact Post / পোস্ট button
        return tree.nodes.firstOrNull { n ->
            !n.editable && n.clickable &&
                n.label.trim().lowercase(Locale.US) in setOf("post", "পোস্ট", "পোস্ট করুন")
        }
    }
}
