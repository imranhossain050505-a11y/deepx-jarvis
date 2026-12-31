package ai.skydive.agent.call

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import ai.skydive.agent.accessibility.SkydiveAccessibilityService
import ai.skydive.agent.capabilities.ContactsAndCommsHub
import ai.skydive.agent.core.AgentPrefs
import ai.skydive.agent.core.JarvisPolicy
import ai.skydive.agent.service.McpState
import java.util.Locale

enum class VoipCallApp(
    val key: String,
    val displayName: String,
    val packages: List<String>,
    val aliases: List<String>
) {
    WHATSAPP(
        key = "whatsapp",
        displayName = "WhatsApp",
        packages = listOf("com.whatsapp", "com.whatsapp.w4b"),
        aliases = listOf("whatsapp", "whats app", "wa", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ", "হোয়াটস্যাপ")
    ),
    IMO(
        key = "imo",
        displayName = "imo",
        packages = listOf("com.imo.android.imoim", "com.imo.android.imoimbeta", "com.imo.android.imoimhd"),
        aliases = listOf("imo", "ইমো")
    ),
    MESSENGER(
        key = "messenger",
        displayName = "Messenger",
        packages = listOf("com.facebook.orca", "com.facebook.mlite"),
        aliases = listOf("messenger", "facebook messenger", "fb messenger", "মেসেঞ্জার", "ম্যাসেঞ্জার")
    ),
    TELEGRAM(
        key = "telegram",
        displayName = "Telegram",
        packages = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
        aliases = listOf("telegram", "tg", "টেলিগ্রাম")
    );

    fun installedPackage(context: Context): String? {
        val pm = context.packageManager
        for (pkg in packages) {
            if (runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)) {
                return pkg
            }
        }
        return null
    }

    companion object {
        fun fromPackage(pkg: String?): VoipCallApp? {
            val clean = pkg?.trim()?.lowercase(Locale.US).orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { app -> app.packages.any { it.equals(clean, ignoreCase = true) } }
        }

        fun fromQuery(raw: String?): VoipCallApp? {
            val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { app ->
                app.key == clean ||
                    app.displayName.equals(clean, ignoreCase = true) ||
                    app.aliases.any { clean == it || clean.contains(it) }
            }
        }
    }
}

data class OutgoingVoipCallRequest(
    val app: VoipCallApp,
    val contactQuery: String,
    val video: Boolean = false,
    val liveAiTalk: Boolean = true,
    val talkNote: String = ""
)

data class VoipCallActionResult(
    val ok: Boolean,
    val app: VoipCallApp,
    val contactName: String,
    val detail: String,
    val liveTalkStarted: Boolean = false
)

/**
 * Unified VoIP Calling & Live AI Talk Coordinator for WhatsApp, imo, Messenger, and Telegram.
 *
 * - Respects Settings master toggle (`isVoipCallLiveTalkEnabled`) AND individual per-app ON/OFF switches.
 * - **Incoming calls:** Detects ringing notifications from enabled apps via [ai.skydive.agent.service.SkydiveNotificationService],
 *   waits the configured answer delay, answers via the notification's Answer action (or Accessibility fallback),
 *   enables speakerphone, and launches [JarvisPhoneCallAssistant] live AI voice bridge.
 * - **Outgoing calls:** Places calls on WhatsApp, imo, Messenger, or Telegram (native WhatsApp VoIP MIME
 *   or Accessibility contact-open + Call button tap) and optionally activates the speakerphone live AI talk bridge.
 */
object VoipCallAssistant {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val lock = Any()

    private val ANSWER_ACTION_HINTS = listOf(
        "answer", "accept", "pick up", "receive", "audio", "voice", "উত্তর", "রিসিভ", "গ্রহণ"
    )
    private val REJECT_ACTION_HINTS = listOf(
        "decline", "reject", "hang up", "end", "dismiss", "cancel", "কাটুন", "বাতিল"
    )
    private val RINGING_TEXT_HINTS = listOf(
        "incoming", "calling", "voice call", "video call", "ringing", "audio call",
        "whatsapp call", "telegram call", "messenger call", "imo call",
        "কল আসছে", "ভয়েস কল", "ভিডিও কল", "কল করছে"
    )

    @Volatile private var pendingVoipKey: String? = null
    @Volatile private var pendingVoipApp: VoipCallApp? = null
    @Volatile private var pendingAnswerRunnable: Runnable? = null
    @Volatile private var activeVoipKey: String? = null
    @Volatile private var activeVoipApp: VoipCallApp? = null

    fun isAppEnabled(context: Context, app: VoipCallApp): Boolean =
        AgentPrefs.isVoipCallLiveTalkEnabled(context) && AgentPrefs.isVoipAppEnabled(context, app.key)

    fun isIncomingEnabledFor(context: Context, app: VoipCallApp): Boolean =
        isAppEnabled(context, app) && AgentPrefs.isVoipIncomingAutoAnswerEnabled(context)

    fun isOutgoingEnabledFor(context: Context, app: VoipCallApp): Boolean =
        isAppEnabled(context, app) && AgentPrefs.isVoipOutgoingLiveTalkEnabled(context)

    internal fun isIncomingCallNotification(
        packageName: String?,
        category: String?,
        title: String,
        body: String,
        actionTitles: List<String>
    ): Boolean {
        if (VoipCallApp.fromPackage(packageName) == null) return false
        val lowActions = actionTitles.map { it.trim().lowercase(Locale.US) }
        val hasAnswerAction = lowActions.any { act ->
            ANSWER_ACTION_HINTS.any { hint -> act.contains(hint) } &&
                REJECT_ACTION_HINTS.none { rej -> act.contains(rej) }
        }
        val combinedText = "${title.lowercase(Locale.US)} ${body.lowercase(Locale.US)}"
        val looksRingingText = RINGING_TEXT_HINTS.any { combinedText.contains(it) }
        val isOngoingOnly = combinedText.contains("ongoing") ||
            combinedText.contains("in call") ||
            (lowActions.isNotEmpty() && !hasAnswerAction && lowActions.any { it.contains("end") || it.contains("hang up") })
        if (isOngoingOnly) return false
        return hasAnswerAction && (category == Notification.CATEGORY_CALL || looksRingingText)
    }

    /**
     * Parses natural Bangla, Banglish, or English outgoing VoIP call commands.
     */
    fun parseVoiceCallCommand(raw: String): OutgoingVoipCallRequest? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val lower = text.lowercase(Locale.US)
        val hasCallWord = lower.contains("call") || text.contains("কল") || lower.contains("ring") || lower.contains("dial")
        if (!hasCallWord) return null
        val app = VoipCallApp.fromQuery(text) ?: return null
        val video = lower.contains("video") || text.contains("ভিডিও")

        // Extract contact name by stripping app names, Bangla/English call verbs, and helper fillers
        var cleaned = text
        val stripPatterns = listOf(
            Regex("""(?i)\b(please|can you|could you|jarvis|deepx|on|in|via|using|through|with|to|and|talk|live|speak|voice|audio|video|call|ring|dial|make|place|start|a)\b"""),
            Regex("""(?i)\b(whatsapp|whats app|imo|messenger|facebook messenger|telegram)\b"""),
            Regex("""(?i)\b(e|te|ke|k|er|kore|koro|dao|de|dite|kotha|bolo|bolbe|live|talk)\b"""),
            Regex("""(হোয়াটসঅ্যাপে?|হোয়াটসঅ্যাপে?|ইমোতে?|মেসেঞ্জারে?|টেলিগ্রামে?|কল|দাও|করো|করে|কথা|বলো|ভয়েস|ভিডিও|কে|এ|তে|দিয়ে|দিয়ে)""")
        )
        for (p in stripPatterns) cleaned = cleaned.replace(p, " ")
        val contact = cleaned.replace(Regex("""[,.?!।]+"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (contact.isBlank()) return null

        return OutgoingVoipCallRequest(
            app = app,
            contactQuery = contact,
            video = video,
            liveAiTalk = true
        )
    }

    fun onNotificationPosted(context: Context, sbn: StatusBarNotification) {
        val appCtx = context.applicationContext
        if (JarvisPolicy.asleep(appCtx)) return
        val app = VoipCallApp.fromPackage(sbn.packageName) ?: return
        if (!isIncomingEnabledFor(appCtx, app)) return

        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val actions = notif.actions.orEmpty()
        val actionTitles = actions.map { it.title?.toString().orEmpty() }

        if (!isIncomingCallNotification(sbn.packageName, notif.category, title, body, actionTitles)) return

        val callerName = title.ifBlank { "${app.displayName} caller" }
        val isKnownContact = ContactsAndCommsHub.findContacts(appCtx, callerName, limit = 1).isNotEmpty()
        val filterMode = AgentPrefs.getCallFilterMode(appCtx)
        if (!JarvisPhoneCallAssistant.shouldAnswerCaller(filterMode, isKnownContact)) {
            McpState.appendLog("${app.displayName} Call AI skipped $callerName (filter=$filterMode)")
            return
        }

        val answerAction = actions.firstOrNull { a ->
            val t = a.title?.toString()?.trim()?.lowercase(Locale.US).orEmpty()
            ANSWER_ACTION_HINTS.any { t.contains(it) } && REJECT_ACTION_HINTS.none { t.contains(it) }
        }
        val key = sbn.key ?: "${sbn.packageName}_${sbn.postTime}"

        synchronized(lock) {
            if (pendingVoipKey == key || activeVoipKey == key) return
            cancelPendingLocked()
            pendingVoipKey = key
            pendingVoipApp = app

            val delaySec = AgentPrefs.getCallAnswerDelaySec(appCtx)
            McpState.appendLog("Incoming ${app.displayName} call from $callerName. Answering in ${delaySec}s...")

            val task = Runnable {
                synchronized(lock) {
                    if (pendingVoipKey != key) return@Runnable
                    pendingAnswerRunnable = null
                    pendingVoipKey = null
                    activeVoipKey = key
                    activeVoipApp = app
                }
                answerIncomingVoipCall(appCtx, app, callerName, answerAction?.actionIntent)
            }
            pendingAnswerRunnable = task
            mainHandler.postDelayed(task, delaySec * 1000L)
        }
    }

    fun onNotificationRemoved(context: Context, sbn: StatusBarNotification) {
        val appCtx = context.applicationContext
        val key = sbn.key ?: return
        val wasActive: Boolean
        synchronized(lock) {
            if (pendingVoipKey == key) {
                cancelPendingLocked()
                return
            }
            wasActive = (activeVoipKey == key)
            if (wasActive) {
                activeVoipKey = null
                activeVoipApp = null
            }
        }
        if (wasActive) {
            JarvisPhoneCallAssistant.stopVoipLiveCallSession(appCtx)
        }
    }

    private fun answerIncomingVoipCall(
        context: Context,
        app: VoipCallApp,
        callerName: String,
        answerPendingIntent: PendingIntent?
    ) {
        var answered = false
        if (answerPendingIntent != null) {
            answered = runCatching {
                answerPendingIntent.send()
                true
            }.getOrDefault(false)
        }
        if (!answered) {
            val svc = SkydiveAccessibilityService.instance
            if (svc != null) {
                for (label in listOf("Answer", "Accept", "Audio", "উত্তর", "রিসিভ")) {
                    if (svc.tapByText(label).ok) {
                        answered = true
                        break
                    }
                }
            }
        }
        if (!answered) {
            synchronized(lock) {
                activeVoipKey = null
                activeVoipApp = null
            }
            McpState.appendLog("Could not auto-answer ${app.displayName} call from $callerName.")
            return
        }

        // Wait ~1.2s for VoIP audio path to connect, then start live speakerphone bridge
        mainHandler.postDelayed({
            val stillActive = synchronized(lock) { activeVoipApp == app }
            if (!stillActive) return@postDelayed
            JarvisPhoneCallAssistant.startVoipLiveCallSession(
                context = context,
                appName = app.displayName,
                callerName = callerName,
                isOutgoing = false
            )
        }, 1200L)
    }

    /**
     * Places an outgoing call on WhatsApp, imo, Messenger, or Telegram and optionally starts
     * Jarvis's live two-way voice bridge on loudspeaker once connected.
     */
    fun placeOutgoingVoipCall(
        context: Context,
        app: VoipCallApp,
        contactQuery: String,
        video: Boolean = false,
        liveAiTalk: Boolean = true,
        purposeNote: String = ""
    ): VoipCallActionResult {
        val appCtx = context.applicationContext
        if (!AgentPrefs.isVoipCallLiveTalkEnabled(appCtx)) {
            return VoipCallActionResult(
                ok = false,
                app = app,
                contactName = contactQuery,
                detail = "VoIP calling is turned off. Turn it on in Settings -> AI Call Assistant."
            )
        }
        if (!AgentPrefs.isVoipAppEnabled(appCtx, app.key)) {
            return VoipCallActionResult(
                ok = false,
                app = app,
                contactName = contactQuery,
                detail = "${app.displayName} calling is turned off in Settings -> AI Call Assistant."
            )
        }
        if (!AgentPrefs.isVoipOutgoingLiveTalkEnabled(appCtx)) {
            return VoipCallActionResult(
                ok = false,
                app = app,
                contactName = contactQuery,
                detail = "Outgoing VoIP calls are turned off in Settings -> AI Call Assistant."
            )
        }
        val pkg = app.installedPackage(appCtx)
            ?: return VoipCallActionResult(
                ok = false,
                app = app,
                contactName = contactQuery,
                detail = "${app.displayName} is not installed on this phone."
            )

        val resolved = ContactsAndCommsHub.findContacts(appCtx, contactQuery, limit = 1).firstOrNull()
        val displayName = resolved?.name?.ifBlank { contactQuery } ?: contactQuery
        val number = resolved?.number.orEmpty()

        var launched = false

        // 1) Fast native WhatsApp VoIP Intent via ContactsContract MIME when available
        if (app == VoipCallApp.WHATSAPP && number.isNotBlank()) {
            launched = tryLaunchWhatsAppNativeCall(appCtx, number, video)
        }

        // 2) Fallback: open the target app directly and automate search + Call tap if Accessibility is active
        if (!launched) {
            launched = launchAppAndTapCall(appCtx, app, pkg, displayName, number, video)
        }

        if (!launched) {
            return VoipCallActionResult(
                ok = false,
                app = app,
                contactName = displayName,
                detail = "Could not start the ${app.displayName} call to $displayName."
            )
        }

        val startBridge = liveAiTalk && AgentPrefs.isVoipOutgoingLiveTalkEnabled(appCtx)
        if (startBridge) {
            synchronized(lock) {
                activeVoipApp = app
                activeVoipKey = "outgoing_${app.key}_${System.currentTimeMillis()}"
            }
            mainHandler.postDelayed({
                JarvisPhoneCallAssistant.startVoipLiveCallSession(
                    context = appCtx,
                    appName = app.displayName,
                    callerName = displayName,
                    isOutgoing = true,
                    purposeNote = purposeNote
                )
            }, 2200L)
        }

        return VoipCallActionResult(
            ok = true,
            app = app,
            contactName = displayName,
            detail = if (startBridge) {
                "Calling $displayName on ${app.displayName} with live AI talk ready on speakerphone."
            } else {
                "Started ${app.displayName} call to $displayName."
            },
            liveTalkStarted = startBridge
        )
    }

    private fun tryLaunchWhatsAppNativeCall(context: Context, phoneNumber: String, video: Boolean): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val digits = phoneNumber.filter { it.isDigit() }
        if (digits.length < 7) return false
        val targetMime = if (video) {
            "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
        } else {
            "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        }
        return runCatching {
            val tail = digits.takeLast(10)
            val dataId = context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DATA1, ContactsContract.Data.DATA3),
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(targetMime),
                null
            )?.use { cursor ->
                var found: Long? = null
                while (cursor.moveToNext()) {
                    val d1 = cursor.getString(1).orEmpty().filter { it.isDigit() }
                    if (d1.endsWith(tail)) {
                        found = cursor.getLong(0)
                        break
                    }
                }
                found
            } ?: return@runCatching false

            val uri = Uri.withAppendedPath(ContactsContract.Data.CONTENT_URI, dataId.toString())
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            SkydiveAccessibilityService.markExpectedTransition("com.whatsapp", 4000L)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun launchAppAndTapCall(
        context: Context,
        app: VoipCallApp,
        pkg: String,
        contactName: String,
        phoneNumber: String,
        video: Boolean
    ): Boolean {
        // Launch app or direct chat deep-link
        val opened = runCatching {
            val intent = when {
                app == VoipCallApp.WHATSAPP && phoneNumber.filter { it.isDigit() }.length >= 7 -> {
                    val cleanDigits = phoneNumber.filter { it.isDigit() }
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$cleanDigits")).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                app == VoipCallApp.TELEGRAM && contactName.startsWith("@") -> {
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/${contactName.removePrefix("@")}")).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                else -> context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } ?: return@runCatching false
            SkydiveAccessibilityService.markExpectedTransition(pkg, 4500L)
            context.startActivity(intent)
            true
        }.getOrDefault(false)

        if (!opened) return false

        // Best-effort Accessibility tap on Call button inside the opened chat
        val svc = SkydiveAccessibilityService.instance
        if (svc != null) {
            mainHandler.postDelayed({
                val callTargets = if (video) {
                    listOf("Video call", "Start video call", "ভিডিও কল", "Video")
                } else {
                    listOf("Voice call", "Audio call", "Start audio call", "Call", "ভয়েস কল", "কল")
                }
                for (label in callTargets) {
                    if (svc.tapByText(label).ok) break
                }
            }, 1300L)
        }
        return true
    }

    private fun cancelPendingLocked() {
        pendingAnswerRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAnswerRunnable = null
        pendingVoipKey = null
        pendingVoipApp = null
    }
}
