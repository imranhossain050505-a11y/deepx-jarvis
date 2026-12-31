package ai.skydive.agent.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

data class AdaptiveNetworkProfile(
    val isLowData: Boolean,
    val label: String,
    val visionOnDemandOnly: Boolean,
    val visionWidth: Int,
    val visionHeight: Int,
    val visionJpegQuality: Int,
    val visionIntervalMs: Long,
    val connectTimeoutMs: Int,
    val setupTimeoutMs: Long,
    val heartbeatTimeoutMs: Int,
    val reconnectBaseDelayMs: Long
)

/**
 * Adaptive Low-Network Profile Resolver so Deepx runs smoothly even on weak 3G / slow 4G connections:
 * - In **Low-Data mode** (manual "on" or auto-detected metered/low-bandwidth cellular):
 *   * Switches continuous 1080p screen JPEG streaming to on-demand 480p @ quality 45 (>90% less data!)
 *   * Batches mic uplink into 100ms frames (5x fewer WebSocket JSON packets)
 *   * Widens connect/setup/heartbeat timeouts & jitter buffer to avoid dropped calls
 */
object NetworkProfileManager {

    private val STANDARD_PROFILE = AdaptiveNetworkProfile(
        isLowData = false,
        label = "Standard",
        visionOnDemandOnly = false,
        visionWidth = 720,
        visionHeight = 1280,
        visionJpegQuality = 68,
        visionIntervalMs = 900L,
        connectTimeoutMs = 6_000,
        setupTimeoutMs = 7_000L,
        heartbeatTimeoutMs = 20_000,
        reconnectBaseDelayMs = 1_000L
    )

    private val LOW_DATA_PROFILE = AdaptiveNetworkProfile(
        isLowData = true,
        label = "Low-Data",
        visionOnDemandOnly = true,
        visionWidth = 480,
        visionHeight = 854,
        visionJpegQuality = 45,
        visionIntervalMs = 2_400L,
        connectTimeoutMs = 10_000,
        setupTimeoutMs = 12_000L,
        heartbeatTimeoutMs = 30_000,
        reconnectBaseDelayMs = 1_500L
    )

    fun resolve(context: Context): AdaptiveNetworkProfile {
        return when (AgentPrefs.getLowNetworkMode(context)) {
            "on" -> LOW_DATA_PROFILE
            "off" -> STANDARD_PROFILE
            else -> if (isSlowOrMeteredNetwork(context)) LOW_DATA_PROFILE else STANDARD_PROFILE
        }
    }

    internal fun profileFor(mode: String, slowNetwork: Boolean): AdaptiveNetworkProfile = when (mode.trim().lowercase()) {
        "on" -> LOW_DATA_PROFILE
        "off" -> STANDARD_PROFILE
        else -> if (slowNetwork) LOW_DATA_PROFILE else STANDARD_PROFILE
    }

    fun isSlowOrMeteredNetwork(context: Context): Boolean = runCatching {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(active) ?: return true
        val isWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val downKbps = caps.linkDownstreamBandwidthKbps
        val upKbps = caps.linkUpstreamBandwidthKbps
        val lowBandwidth = (downKbps in 1..4_500) || (upKbps in 1..1_500)
        val isMeteredCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        lowBandwidth || (!isWifiOrEth && isMeteredCellular && (downKbps <= 0 || downKbps < 12_000))
    }.getOrDefault(false)
}
