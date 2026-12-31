package ai.skydive.agent.brain

import ai.skydive.agent.control.OneTaskModelOverride
import ai.skydive.agent.core.AgentPrefs
import ai.skydive.agent.core.BrainProviderType
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

internal object FastRoute {
    fun attemptOrder(size: Int, preferred: Int) =
        (0 until size).sortedBy { if (it == preferred) 0 else 1 }

    fun offlineTurn(mode: OneTaskModelOverride, connected: Boolean) =
        mode == OneTaskModelOverride.QWEN_LOCAL || (mode == OneTaskModelOverride.AUTO && !connected)

    fun responseBudget(query: String) = IntelligenceDirector.onDeviceTokenBudget(query)

    fun online(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)

    fun preferNetwork(mode: OneTaskModelOverride, provider: BrainProviderType, hasKey: Boolean, connected: Boolean) =
        hasKey && provider != BrainProviderType.LOCAL_OPENAI &&
            (mode == OneTaskModelOverride.CLOUD || (mode == OneTaskModelOverride.AUTO && connected))

    fun preferNetwork(context: Context, mode: OneTaskModelOverride): Boolean {
        val provider = AgentPrefs.getBrainProvider(context)
        val key = when (provider) {
            BrainProviderType.GEMINI_FREE -> AgentPrefs.getEffectiveGeminiApiKey(context)
            BrainProviderType.META_MUSE -> AgentPrefs.getEffectiveMetaMuseApiKey(context)
            BrainProviderType.MUSE_MCP -> AgentPrefs.getMuseMcpUrl(context)
            else -> AgentPrefs.getBrainApiKey(context)
        }
        return preferNetwork(mode,provider,key.isNotBlank(),key.isNotBlank() && online(context))
    }

    private val current = Regex("""(?i)\b(?:weather|temperature|forecast|price|prices|exchange rate|score|scores|stock price|right now|latest|today|current|live|ajker|ekhon)\b|আবহাওয়া|আবহাওয়া|আজকের|এখন|দাম|খবর|তাপমাত্রা|স্কোর|ডলার""")
    private val privateOrAction = Regex("""(?i)\b(?:i|we|my|me at|our|your|here|near me|open|click|tap|scroll|send|call|set|remind|alarm|schedule|play|turn on|turn off|make|create|generate|render|animate|draw|video|image|photo|poster|clip|battery|time now|date today|time is it|messages?|contact|location|address|password|email|otp|screen|device|phone|clipboard)\b|আমার|খোলো|পাঠাও|কল|স্ক্রিন|পাসওয়ার্ড|অ্যালার্ম|@|https?://""")
    fun liveFact(text: String) = current.containsMatchIn(text) && !privateOrAction.containsMatchIn(text) &&
        Regex("""(?i)\b(?:weather|forecast|temperature|price|prices|rate|score|scores|match|news|market|bitcoin|gold|stock|dollar|election|president|prime minister|ceo|population)\b|আবহাওয়া|আবহাওয়া|তাপমাত্রা|দাম|স্কোর|খবর|ম্যাচ|ডলার|বাজার|সোনা""").containsMatchIn(text)
}
