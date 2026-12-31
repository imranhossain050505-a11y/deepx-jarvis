package ai.skydive.agent.ui

import ai.skydive.agent.BuildConfig
import ai.skydive.agent.accessibility.SkydiveAccessibilityService
import ai.skydive.agent.automation.FacebookAutomationPilot
import ai.skydive.agent.automation.FacebookPostSnapshot
import ai.skydive.agent.automation.FacebookReaction
import ai.skydive.agent.capabilities.ContactsAndCommsHub
import ai.skydive.agent.capabilities.SystemSettingsHub
import ai.skydive.agent.core.AgentMode
import ai.skydive.agent.core.AutomationFeature
import ai.skydive.agent.core.AutomationSettings
import ai.skydive.agent.core.PendingConfirmation
import ai.skydive.agent.overlay.OverlayService
import ai.skydive.agent.permissions.PermissionChecker
import ai.skydive.agent.service.McpState
import ai.skydive.agent.service.NotificationSnapshot
import ai.skydive.agent.service.SkydiveNotificationService
import ai.skydive.agent.ui.theme.SoftCoral
import ai.skydive.agent.ui.theme.SoftGreen
import ai.skydive.agent.ui.theme.WarmAmber
import ai.skydive.agent.ui.theme.pressBounce
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwipeVertical
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private enum class AutomationSection(val label: String) {
    FACEBOOK("Facebook"),
    REELS("Reels & Scroll"),
    SOCIAL("Messages & Calls"),
    CONTROLS("Controls")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationStudioSheet(
    onOpenPermissions: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiScope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isFullBuild = BuildConfig.ENABLE_SCREEN_CONTROL

    val revision by McpState.automationRevision.collectAsState()
    val autoScrollRunning by McpState.autoScrollRunning.collectAsState()
    val reelsRunning by McpState.reelsAutoScrollRunning.collectAsState()
    val adsSkippedCount by McpState.adsSkippedCount.collectAsState()
    val accessibilityConnected by McpState.accessibilityConnected.collectAsState()
    val agentMode by McpState.mode.collectAsState()

    var localTick by remember { mutableIntStateOf(0) }
    var activeSection by remember { mutableStateOf(AutomationSection.FACEBOOK) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var liveStatus by remember { mutableStateOf<String?>(null) }

    val toggleStates = remember(revision, localTick) { AutomationSettings.snapshotMap(context) }
    val overlayReady = remember(localTick) { isFullBuild && Settings.canDrawOverlays(context) }
    val a11yReady = remember(accessibilityConnected, localTick) {
        isFullBuild && (accessibilityConnected || SkydiveAccessibilityService.instance != null)
    }

    // Facebook Post Studio state
    var fbPostDraft by remember { mutableStateOf("") }
    var fbCommentDraft by remember { mutableStateOf("") }
    var lastReadPost by remember { mutableStateOf<FacebookPostSnapshot?>(null) }
    var fbAutoReadNext by remember { mutableStateOf(true) }

    // Scroll & Reels state
    var scrollIntervalMs by remember(revision, localTick) {
        mutableLongStateOf(AutomationSettings.getAutoScrollIntervalMs(context))
    }
    var scrollDirection by remember(revision, localTick) {
        mutableStateOf(AutomationSettings.getAutoScrollDirection(context))
    }
    var selectedReelApp by remember { mutableStateOf("facebook") }

    // Friend Call controls
    var callTarget by remember { mutableStateOf("") }
    var speakerDefault by remember(revision, localTick) {
        mutableStateOf(AutomationSettings.isCallSpeakerphoneDefault(context))
    }

    // Messaging controls
    var selectedMsgApp by remember { mutableStateOf("whatsapp") }
    var msgRecipient by remember { mutableStateOf("") }
    var msgBody by remember { mutableStateOf("") }

    // Alias manager
    var aliasName by remember { mutableStateOf("") }
    var aliasContact by remember { mutableStateOf("") }
    var aliasPhone by remember { mutableStateOf("") }
    var aliases by remember(localTick) { mutableStateOf(ContactsAndCommsHub.listAliases(context)) }
    var showRestrictedWizard by remember { mutableStateOf(false) }

    // Notifications preview & inline reply
    var notifList by remember { mutableStateOf<List<NotificationSnapshot>>(emptyList()) }
    var replyTargetSender by remember { mutableStateOf("") }
    var replyTargetApp by remember { mutableStateOf("") }
    var replyBody by remember { mutableStateOf("") }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                localTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun toast(msg: String) {
        liveStatus = msg
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun refreshState() {
        localTick += 1
        McpState.bumpAutomationRevision()
    }

    fun runSmoothAsync(label: String, block: suspend () -> String) {
        if (busyMessage != null) return
        busyMessage = label
        uiScope.launch {
            val resultMsg = runCatching {
                withContext(Dispatchers.IO) { block() }
            }.getOrElse { it.message ?: "Action failed." }
            busyMessage = null
            refreshState()
            toast(resultMsg)
        }
    }

    fun featureIcon(feature: AutomationFeature): ImageVector = when (feature) {
        AutomationFeature.SCREEN_CONTROL -> Icons.Rounded.TouchApp
        AutomationFeature.AUTO_SCROLL -> Icons.Rounded.SwipeVertical
        AutomationFeature.REELS_AUTOMATION -> Icons.Rounded.PlayArrow
        AutomationFeature.MESSENGER_AUTOMATION -> Icons.AutoMirrored.Rounded.Chat
        AutomationFeature.NOTIFICATION_REPLIES -> Icons.Rounded.NotificationsActive
        AutomationFeature.FLOATING_OVERLAY_HUD -> Icons.Rounded.Layers
        AutomationFeature.DIRECT_CALLS_SMS -> Icons.Rounded.Call
        AutomationFeature.AUTO_SKIP_ADS -> Icons.Rounded.FastForward
    }

    fun needsPermissionHint(feature: AutomationFeature): String? {
        if (!isFullBuild) return null
        return when (feature) {
            AutomationFeature.SCREEN_CONTROL,
            AutomationFeature.AUTO_SCROLL,
            AutomationFeature.REELS_AUTOMATION,
            AutomationFeature.MESSENGER_AUTOMATION,
            AutomationFeature.AUTO_SKIP_ADS ->
                if (!a11yReady && !PermissionChecker.isAccessibilityEnabled(context)) "Needs Screen Control" else null
            AutomationFeature.NOTIFICATION_REPLIES -> null
            AutomationFeature.FLOATING_OVERLAY_HUD ->
                if (!overlayReady) "Needs Overlay Permission" else null
            AutomationFeature.DIRECT_CALLS_SMS -> null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Crisp Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Automation Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Facebook posts, Reels, auto-scroll, messaging & phone controls",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close")
                }
            }

            // 2. Live Readiness Strip (Accessibility + Overlay + Act Mode + Stop All)
            if (isFullBuild) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (a11yReady) SoftGreen.copy(alpha = 0.14f) else WarmAmber.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, if (a11yReady) SoftGreen.copy(alpha = 0.45f) else WarmAmber.copy(alpha = 0.5f)),
                            modifier = Modifier.clickable {
                                if (!a11yReady) PermissionChecker.openAccessibilitySettings(context)
                                else toast("Accessibility Screen Control is ON")
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (a11yReady) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = if (a11yReady) SoftGreen else WarmAmber,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (a11yReady) "Accessibility ON" else "Enable Accessibility",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (a11yReady) SoftGreen else WarmAmber
                                )
                            }
                        }
                    }
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (overlayReady) SoftGreen.copy(alpha = 0.14f) else WarmAmber.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, if (overlayReady) SoftGreen.copy(alpha = 0.45f) else WarmAmber.copy(alpha = 0.5f)),
                            modifier = Modifier.clickable {
                                if (!overlayReady) PermissionChecker.openOverlaySettings(context)
                                else {
                                    OverlayService.start(context)
                                    toast("Floating HUD ready")
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (overlayReady) Icons.Rounded.CheckCircle else Icons.Rounded.Layers,
                                    contentDescription = null,
                                    tint = if (overlayReady) SoftGreen else WarmAmber,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (overlayReady) "Overlay ON" else "Enable Overlay",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (overlayReady) SoftGreen else WarmAmber
                                )
                            }
                        }
                    }
                    item {
                        val isAct = agentMode == AgentMode.ACT
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isAct) MaterialTheme.colorScheme.primaryContainer else SoftCoral.copy(alpha = 0.16f),
                            modifier = Modifier.clickable {
                                val next = if (isAct) AgentMode.PAUSE else AgentMode.ACT
                                McpState.setMode(next)
                                toast(if (next == AgentMode.ACT) "Act mode ON" else "Paused automation")
                            }
                        ) {
                            Text(
                                text = if (isAct) "Mode: Act" else "Paused (Tap to Act)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isAct) MaterialTheme.colorScheme.onPrimaryContainer else SoftCoral,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (reelsRunning || autoScrollRunning) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SoftCoral.copy(alpha = 0.18f),
                                modifier = Modifier.clickable {
                                    runSmoothAsync("Stopping active automations...") {
                                        SkydiveAccessibilityService.instance?.toggleReelsAutoScroll(false)
                                        SkydiveAccessibilityService.instance?.toggleAutoScroll(false)
                                        "Stopped all running automations."
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.Stop, null, tint = SoftCoral, modifier = Modifier.size(14.dp))
                                    Text("Stop All", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = SoftCoral)
                                }
                            }
                        }
                    }
                }
            }

            // 3. Smooth Section Switcher Tabs
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(AutomationSection.entries) { section ->
                    FilterChip(
                        selected = activeSection == section,
                        onClick = { activeSection = section },
                        label = { Text(section.label) }
                    )
                }
            }

            // Live busy progress & status banner
            busyMessage?.let { msg ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            liveStatus?.takeIf { busyMessage == null }?.let { status ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            // =========================================================================
            // SECTION 1: FACEBOOK POST STUDIO (Read · React · Write · Publish · Comment)
            // =========================================================================
            if (activeSection == AutomationSection.FACEBOOK) {
                // Card A: Read & Navigate Posts
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.MenuBook, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Read Facebook Posts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            }
                            FilterChip(
                                selected = fbAutoReadNext,
                                onClick = { fbAutoReadNext = !fbAutoReadNext },
                                label = { Text("Auto-Read Next") }
                            )
                        }
                        Text(
                            text = "Auto-expands 'See more' / 'আরও দেখুন', removes button noise, and reads posts aloud in Bangla or English.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    runSmoothAsync("Opening Facebook...") {
                                        FacebookAutomationPilot.openFacebookApp(context).detail
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                Text("Open FB", maxLines = 1)
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .weight(1.25f)
                                    .pressBounce {
                                        runSmoothAsync("Reading Facebook post...") {
                                            val res = FacebookAutomationPilot.readVisiblePost(context)
                                            if (res.post != null) {
                                                lastReadPost = res.post
                                                McpState.speakFastOnly(res.post.toSpokenSummary())
                                                "Read post from ${res.post.author.ifBlank { "Facebook" }}."
                                            } else {
                                                res.detail
                                            }
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                                    Text("Read Post", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    runSmoothAsync("Scrolling to next post...") {
                                        val res = FacebookAutomationPilot.scrollToNextPost(context, readAfter = fbAutoReadNext)
                                        if (res.post != null) {
                                            lastReadPost = res.post
                                            McpState.speakFastOnly(res.post.toSpokenSummary())
                                            "Next post: ${res.post.author.ifBlank { "Facebook" }}"
                                        } else {
                                            res.detail
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1.1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Rounded.SkipNext, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(2.dp))
                                Text("Next", maxLines = 1)
                            }
                        }

                        // Extracted post preview card with Speak Again button
                        lastReadPost?.let { post ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = post.author.ifBlank { "Facebook Post" },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        IconButton(
                                            onClick = { McpState.speakFastOnly(post.toSpokenSummary()) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.VolumeUp,
                                                contentDescription = "Read post aloud",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = post.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (post.engagement.isNotBlank()) {
                                        Text(
                                            text = post.engagement,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Card B: 1-Tap Reactions on Current Facebook Post
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.ThumbUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("React to Facebook Post", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            text = "Tap any reaction to apply it directly to the visible Facebook post (supports Like, Love, Care, Haha, Wow, Sad, Angry).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(FacebookReaction.entries) { reaction ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
                                    modifier = Modifier.pressBounce {
                                        runSmoothAsync("Adding ${reaction.label} reaction...") {
                                            FacebookAutomationPilot.reactToVisiblePost(context, reaction).detail
                                        }
                                    }
                                ) {
                                    Text(
                                        text = "${reaction.emoji} ${reaction.label}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Card C: Write & Publish Facebook Post
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Write & Publish Facebook Post", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val quickTemplates = listOf(
                                "Shuvo Sokal" to "আসসালামু আলাইকুম, শুভ সকাল সবাইকে! আজকের দিনটা সবার অনেক সুন্দর কাটুক।",
                                "Jumma" to "জুম্মা মোবারক! আল্লাহ আমাদের সবার দোয়া কবুল করুন।",
                                "New Video" to "নতুন ভিডিও আপলোড হয়েছে! সবাই দেখে জানাবেন কেমন লাগলো।"
                            )
                            items(quickTemplates) { (chipLabel, templateText) ->
                                FilterChip(
                                    selected = fbPostDraft == templateText,
                                    onClick = { fbPostDraft = templateText },
                                    label = { Text(chipLabel) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = fbPostDraft,
                            onValueChange = { fbPostDraft = it },
                            label = { Text("Write your Facebook post (Bangla / English)") },
                            minLines = 2,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                enabled = fbPostDraft.isNotBlank() && busyMessage == null,
                                onClick = {
                                    val text = fbPostDraft.trim()
                                    runSmoothAsync("Opening Facebook post composer...") {
                                        FacebookAutomationPilot.composeFacebookPost(context, text, publishNow = false).detail
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Write Draft")
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (fbPostDraft.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                modifier = Modifier
                                    .weight(1f)
                                    .pressBounce {
                                        val text = fbPostDraft.trim()
                                        if (text.isEmpty()) {
                                            toast("Write your post text first.")
                                        } else {
                                            runSmoothAsync("Publishing post to Facebook...") {
                                                val res = FacebookAutomationPilot.composeFacebookPost(context, text, publishNow = true)
                                                if (res.ok) fbPostDraft = ""
                                                res.detail
                                            }
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Post Now", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                // Card D: Quick Comment on Current Facebook Post
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Comment on Current Post", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = fbCommentDraft,
                            onValueChange = { fbCommentDraft = it },
                            label = { Text("Comment text (Bangla / English)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                enabled = fbCommentDraft.isNotBlank() && busyMessage == null,
                                onClick = {
                                    val c = fbCommentDraft.trim()
                                    runSmoothAsync("Writing comment draft...") {
                                        FacebookAutomationPilot.commentOnVisiblePost(context, c, submitNow = false).detail
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Draft Comment") }
                            OutlinedButton(
                                enabled = fbCommentDraft.isNotBlank() && busyMessage == null,
                                onClick = {
                                    val c = fbCommentDraft.trim()
                                    runSmoothAsync("Posting comment...") {
                                        val r = FacebookAutomationPilot.commentOnVisiblePost(context, c, submitNow = true)
                                        if (r.ok) fbCommentDraft = ""
                                        r.detail
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Send Comment") }
                        }
                    }
                }
            }

            // =========================================================================
            // SECTION 2: REELS & AUTO-SCROLL PILOT
            // =========================================================================
            if (activeSection == AutomationSection.REELS) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.SwipeVertical, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Reels & Auto-Scroll", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            }
                            if (reelsRunning || autoScrollRunning) {
                                Text(
                                    text = if (reelsRunning) "Reels Active" else "Scrolling",
                                    color = SoftGreen,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(
                                listOf(
                                    "facebook" to "FB Reels",
                                    "instagram" to "Instagram",
                                    "instagram lite" to "Insta Lite",
                                    "tiktok" to "TikTok",
                                    "youtube" to "Shorts"
                                )
                            ) { (key, label) ->
                                FilterChip(
                                    selected = selectedReelApp == key,
                                    onClick = { selectedReelApp = key },
                                    label = { Text(label) }
                                )
                            }
                        }
                        Text(
                            "Keep a reel open and tap Start Reels. Deepx auto-switches to Act mode, advances when each reel ends, and stops when you say 'stop scrolling'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val pkg = when (selectedReelApp) {
                                        "instagram lite" -> "com.instagram.lite"
                                        "tiktok" -> "com.zhiliaoapp.musically"
                                        "youtube" -> "com.google.android.youtube"
                                        "facebook" -> "com.facebook.katana"
                                        else -> "com.instagram.android"
                                    }
                                    if (reelsRunning) {
                                        runSmoothAsync("Stopping Reels Pilot...") {
                                            SkydiveAccessibilityService.instance?.toggleReelsAutoScroll(false, selectedReelApp)
                                            "Reels Pilot stopped"
                                        }
                                    } else if (isFullBuild && SkydiveAccessibilityService.instance != null) {
                                        AutomationSettings.setEnabled(context, AutomationFeature.REELS_AUTOMATION, true)
                                        McpState.setMode(AgentMode.ACT)
                                        runSmoothAsync("Starting Reels Pilot...") {
                                            val result = SkydiveAccessibilityService.instance?.toggleReelsAutoScroll(true, selectedReelApp, autoLoop = true)
                                            val detail = result?.get("detail")?.toString()?.trim('"').orEmpty()
                                            detail.ifBlank { "Reels Pilot started for $selectedReelApp" }
                                        }
                                    } else {
                                        val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        if (launch != null) {
                                            runCatching { context.startActivity(launch) }
                                            toast("Opened $selectedReelApp. Enable Accessibility for auto-advance.")
                                        } else {
                                            toast("$selectedReelApp isn't installed")
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(if (reelsRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (reelsRunning) "Stop Reels" else "Start Reels")
                            }
                            if (isFullBuild) {
                                OutlinedButton(
                                    onClick = {
                                        runSmoothAsync("Previous reel...") {
                                            val ok = SkydiveAccessibilityService.instance?.stepReel("prev")?.ok == true
                                            if (ok) "Moved to previous reel" else "Enable Screen Control first"
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp)
                                ) { Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous Reel") }
                                OutlinedButton(
                                    onClick = {
                                        runSmoothAsync("Next reel...") {
                                            val ok = SkydiveAccessibilityService.instance?.stepReel("next")?.ok == true
                                            if (ok) "Moved to next reel" else "Enable Screen Control first"
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp)
                                ) { Icon(Icons.Rounded.SkipNext, contentDescription = "Next Reel") }
                            }
                        }

                        if (isFullBuild) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                            Text("Smooth Page Scrolling", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("down" to "Down", "up" to "Up", "left" to "Left", "right" to "Right").forEach { (dir, lbl) ->
                                    FilterChip(
                                        selected = scrollDirection == dir,
                                        onClick = {
                                            scrollDirection = dir
                                            AutomationSettings.setAutoScrollDirection(context, dir)
                                        },
                                        label = { Text(lbl) }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1500L to "Fast 1.5s", 2600L to "Normal 2.6s", 5000L to "Slow 5s").forEach { (ms, lbl) ->
                                    FilterChip(
                                        selected = scrollIntervalMs == ms,
                                        onClick = {
                                            scrollIntervalMs = ms
                                            AutomationSettings.setAutoScrollIntervalMs(context, ms)
                                        },
                                        label = { Text(lbl) }
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val svc = SkydiveAccessibilityService.instance
                                    if (autoScrollRunning) {
                                        runSmoothAsync("Stopping Auto-Scroll...") {
                                            svc?.toggleAutoScroll(false)
                                            "Auto-scroll stopped"
                                        }
                                    } else if (svc != null) {
                                        AutomationSettings.setEnabled(context, AutomationFeature.AUTO_SCROLL, true)
                                        McpState.setMode(AgentMode.ACT)
                                        runSmoothAsync("Starting Auto-Scroll...") {
                                            svc.toggleAutoScroll(true, scrollDirection, scrollIntervalMs)
                                            "Auto-scroll started ($scrollDirection)"
                                        }
                                    } else {
                                        toast("Enable Accessibility Screen Control first")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(if (autoScrollRunning) Icons.Rounded.Stop else Icons.Rounded.SwipeVertical, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (autoScrollRunning) "Stop Auto-Scroll" else "Start Auto-Scroll ($scrollDirection)")
                            }
                        }
                    }
                }
            }

            // =========================================================================
            // SECTION 3: MESSAGES, CALLS, ALIASES & NOTIFICATIONS
            // =========================================================================
            if (activeSection == AutomationSection.SOCIAL) {
                // Message a Friend
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Chat, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Message a Friend", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(
                                listOf(
                                    "whatsapp" to "WhatsApp",
                                    "messenger" to "Messenger",
                                    "instagram" to "Instagram",
                                    "telegram" to "Telegram",
                                    "sms" to "SMS"
                                )
                            ) { (key, label) ->
                                FilterChip(
                                    selected = selectedMsgApp == key,
                                    onClick = { selectedMsgApp = key },
                                    label = { Text(label) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = msgRecipient,
                            onValueChange = { msgRecipient = it },
                            label = { Text("Recipient name, alias, or number") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = msgBody,
                            onValueChange = { msgBody = it },
                            label = { Text("Message text") },
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.pressBounce {
                                    val r = msgRecipient.trim()
                                    val m = msgBody.trim()
                                    if (r.isEmpty() || m.isEmpty()) {
                                        toast("Enter both recipient and message")
                                    } else if (selectedMsgApp == "sms") {
                                        val sms = ContactsAndCommsHub.sendSms(context, r, m, confirmed = false)
                                        if (sms.needsConfirmation) {
                                            McpState.requestConfirmation(
                                                PendingConfirmation(
                                                    title = "Send SMS to ${sms.phoneNumber}?",
                                                    detail = "\"${sms.message}\"",
                                                    confirmLabel = "Send SMS",
                                                    isDestructive = false,
                                                    toolName = "send_sms",
                                                    confirmedArgs = buildJsonObject {
                                                        put("number", sms.phoneNumber)
                                                        put("message", sms.message)
                                                        put("confirmed", true)
                                                    },
                                                    spokenPrompt = "Send this SMS?"
                                                )
                                            )
                                        }
                                        toast(sms.detail)
                                    } else {
                                        val order = ai.skydive.agent.automation.SmartTaskPilot
                                            .buildMessageOrder(selectedMsgApp, r, m)
                                        if (order != null && isFullBuild && SkydiveAccessibilityService.instance != null) {
                                            AutomationSettings.setEnabled(context, AutomationFeature.MESSENGER_AUTOMATION, true)
                                            McpState.setMode(AgentMode.ACT)
                                            runSmoothAsync("Opening ${order.appLabel} for ${order.recipient}...") {
                                                ai.skydive.agent.automation.SmartTaskPilot
                                                    .executeMessageOrder(context, order, autoSend = false).detail
                                            }
                                        } else {
                                            val draft = ContactsAndCommsHub.openSocialMessageDraft(context, selectedMsgApp, r, m)
                                            toast(draft.detail)
                                        }
                                    }
                                }
                            ) {
                                Text(
                                    text = "Compose & Confirm",
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                }

                // Call a Friend
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Call, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Call a Friend", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedTextField(
                            value = callTarget,
                            onValueChange = { callTarget = it },
                            label = { Text("Friend name, alias (Abbu/Rahim), or number") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (aliases.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(aliases) { entry ->
                                    FilterChip(
                                        selected = callTarget.equals(entry.alias, ignoreCase = true),
                                        onClick = { callTarget = entry.alias },
                                        label = { Text("${entry.alias} · ${entry.contactName}") }
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = speakerDefault,
                                onClick = {
                                    speakerDefault = !speakerDefault
                                    AutomationSettings.setCallSpeakerphoneDefault(context, speakerDefault)
                                    refreshState()
                                },
                                label = { Text("Speaker") }
                            )
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.pressBounce {
                                    val target = callTarget.trim()
                                    if (target.isEmpty()) {
                                        toast("Enter a name, alias, or number")
                                    } else {
                                        val res = ContactsAndCommsHub.callContact(
                                            context, target, confirmed = false, speakerphone = speakerDefault
                                        )
                                        if (res.needsConfirmation && res.phoneNumber.isNotBlank()) {
                                            McpState.requestConfirmation(
                                                PendingConfirmation(
                                                    title = "Call ${res.contactName}?",
                                                    detail = res.phoneNumber,
                                                    confirmLabel = "Call Now",
                                                    isDestructive = false,
                                                    toolName = "call_contact",
                                                    confirmedArgs = buildJsonObject {
                                                        put("query_or_number", res.phoneNumber)
                                                        put("confirmed", true)
                                                        put("speakerphone", speakerDefault)
                                                    },
                                                    spokenPrompt = "Call ${res.contactName}?"
                                                )
                                            )
                                        }
                                        toast(res.detail)
                                    }
                                }
                            ) {
                                Text(
                                    text = "Call / Dial",
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                }

                // Live Notifications & Inline Reply
                if (isFullBuild) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Quick Notification Reply", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = {
                                    notifList = SkydiveNotificationService.getActiveSnapshots(context, limit = 10)
                                    if (notifList.isEmpty()) toast("No unread chat notifications found.")
                                }) {
                                    Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Load (${notifList.size})")
                                }
                            }
                            notifList.forEach { n ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "${n.appLabel} · ${n.title}",
                                                style = MaterialTheme.typography.labelLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                n.text,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (n.canDirectReply) {
                                            TextButton(onClick = {
                                                replyTargetApp = n.appLabel
                                                replyTargetSender = n.title
                                            }) { Text("Reply") }
                                        }
                                    }
                                }
                            }
                            if (replyTargetSender.isNotBlank()) {
                                OutlinedTextField(
                                    value = replyBody,
                                    onValueChange = { replyBody = it },
                                    label = { Text("Inline reply to $replyTargetSender ($replyTargetApp)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(onClick = { replyTargetSender = ""; replyBody = "" }) { Text("Cancel") }
                                    TextButton(
                                        enabled = replyBody.isNotBlank(),
                                        onClick = {
                                            val app = replyTargetApp
                                            val sender = replyTargetSender
                                            val body = replyBody
                                            runSmoothAsync("Sending reply...") {
                                                val r = SkydiveNotificationService.replyToNotification(app, sender, body)
                                                if (r.ok) {
                                                    replyTargetSender = ""
                                                    replyBody = ""
                                                }
                                                r.detail
                                            }
                                        }
                                    ) { Text("Send Reply") }
                                }
                            }
                        }
                    }
                }

                // Quick Friend Aliases
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Saved Friend Aliases", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = aliasName,
                                onValueChange = { aliasName = it },
                                label = { Text("Alias (e.g. abbu)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = aliasContact,
                                onValueChange = { aliasContact = it },
                                label = { Text("Name") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = aliasPhone,
                                onValueChange = { aliasPhone = it },
                                label = { Text("Phone number") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(onClick = {
                                runCatching {
                                    ContactsAndCommsHub.saveAlias(context, aliasName, aliasContact, aliasPhone)
                                    aliases = ContactsAndCommsHub.listAliases(context)
                                    aliasName = ""
                                    aliasContact = ""
                                    aliasPhone = ""
                                    toast("Alias saved locally")
                                }.onFailure { err -> toast(err.message ?: "Invalid alias") }
                            }) { Text("Save") }
                        }
                        aliases.forEach { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${entry.alias} -> ${entry.contactName} (${entry.phoneNumber})",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                IconButton(
                                    onClick = {
                                        ContactsAndCommsHub.deleteAlias(context, entry.alias)
                                        aliases = ContactsAndCommsHub.listAliases(context)
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete alias", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            // =========================================================================
            // SECTION 4: QUICK PHONE TOOLS & ALL MODULE TOGGLES
            // =========================================================================
            if (activeSection == AutomationSection.CONTROLS) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Quick Hardware & HUD Tools", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    val r = SystemSettingsHub.setFlashlight(context, null)
                                    toast(r.detail)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.FlashlightOn, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Torch")
                            }
                            OutlinedButton(
                                onClick = {
                                    if (!isFullBuild) {
                                        toast("Ad-skip requires Sideload Edition")
                                    } else {
                                        runSmoothAsync("Skipping ad...") {
                                            SkydiveAccessibilityService.instance?.trySkipVisibleAd(forceManual = true)?.detail
                                                ?: "Turn on Screen Control to skip ads"
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.FastForward, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Skip Ad ($adsSkippedCount)")
                            }
                        }
                        if (isFullBuild) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = {
                                        if (!overlayReady) {
                                            PermissionChecker.openOverlaySettings(context)
                                        } else {
                                            AutomationSettings.setEnabled(context, AutomationFeature.FLOATING_OVERLAY_HUD, true)
                                            OverlayService.start(context)
                                            refreshState()
                                            toast("Floating HUD opened")
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Layers, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Show HUD")
                                }
                                OutlinedButton(
                                    onClick = {
                                        AutomationFeature.entries.forEach { f ->
                                            if (f != AutomationFeature.DIRECT_CALLS_SMS) {
                                                AutomationSettings.setEnabled(context, f, true)
                                            }
                                        }
                                        SkydiveAccessibilityService.autoSkipAdsEnabled = true
                                        McpState.setMode(AgentMode.ACT)
                                        refreshState()
                                        toast("Enabled core automations")
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Enable Core")
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    runCatching { context.startActivity(intent) }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Public, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open Device Settings")
                            }
                        }
                    }
                }

                Text("Feature Controls (8 Modules)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                AutomationFeature.entries.forEach { feature ->
                    val enabled = toggleStates[feature] == true
                    val hint = needsPermissionHint(feature)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(
                            1.dp,
                            if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = featureIcon(feature),
                                contentDescription = null,
                                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(feature.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = if (isFullBuild) feature.subtitle else feature.playSafeFallback,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (hint != null && enabled) {
                                    TextButton(
                                        onClick = {
                                            val isRestrictedTarget =
                                                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                                    (feature == AutomationFeature.SCREEN_CONTROL ||
                                                        feature == AutomationFeature.AUTO_SCROLL ||
                                                        feature == AutomationFeature.REELS_AUTOMATION ||
                                                        feature == AutomationFeature.MESSENGER_AUTOMATION ||
                                                        feature == AutomationFeature.AUTO_SKIP_ADS)
                                            if (isRestrictedTarget) {
                                                showRestrictedWizard = true
                                            } else {
                                                onOpenPermissions()
                                            }
                                        },
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        Text(hint, style = MaterialTheme.typography.labelSmall, color = WarmAmber)
                                    }
                                }
                            }
                            Switch(
                                checked = enabled,
                                enabled = isFullBuild,
                                onCheckedChange = { next ->
                                    val ok = AutomationSettings.setEnabled(context, feature, next)
                                    if (ok) {
                                        when (feature) {
                                            AutomationFeature.AUTO_SKIP_ADS ->
                                                SkydiveAccessibilityService.autoSkipAdsEnabled = next
                                            AutomationFeature.FLOATING_OVERLAY_HUD -> {
                                                if (!next) OverlayService.stop(context)
                                                else if (Settings.canDrawOverlays(context)) OverlayService.start(context)
                                            }
                                            AutomationFeature.AUTO_SCROLL ->
                                                if (!next) SkydiveAccessibilityService.instance?.toggleAutoScroll(false)
                                            AutomationFeature.REELS_AUTOMATION ->
                                                if (!next) SkydiveAccessibilityService.instance?.toggleReelsAutoScroll(false)
                                            else -> Unit
                                        }
                                        refreshState()
                                        toast("${feature.shortLabel}: ${if (next) "ON" else "OFF"}")
                                    }
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }

    if (showRestrictedWizard) {
        RestrictedSettingsGuideDialog(
            onOpenAppInfo = { PermissionChecker.openAppInfoSettings(context) },
            onOpenTargetSettings = { PermissionChecker.openAccessibilitySettings(context) },
            onDismiss = { showRestrictedWizard = false }
        )
    }
}
