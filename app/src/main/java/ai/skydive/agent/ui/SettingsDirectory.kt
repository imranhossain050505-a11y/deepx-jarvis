package ai.skydive.agent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal enum class PrefPage(val group:String, val title:String, val hint:String, val icon:ImageVector, val tags:String="") {
    GUIDE("Help","Quick guide","Try a voice command or check access.",Icons.Rounded.HelpOutline,"reels auto scroll notifications phone screen messages permissions facebook"),
    AI("Voice & AI","Online AI","Connect Google AI Studio (Gemini) for live Bangla & English voice.",Icons.Rounded.AutoAwesome,"google studio gemini api key voice"),
    OFFLINE("Voice & AI","On-device AI","Download a model for offline conversations.",Icons.Rounded.CloudDownload,"qwen gemma speed cpu gpu ollama"),
    PHONE("Phone & privacy","Phone controls","Choose what Deepx can tap, read or do in other apps.",Icons.Rounded.TouchApp,"automation studio facebook post react write publish whatsapp messages notifications reply reels scroll ads routines macros floating visual robot"),
    ACCESS("Phone & privacy","Permissions",if (ai.skydive.agent.BuildConfig.ENABLE_SCREEN_CONTROL) "Screen Control, Overlay, Microphone & Notifications." else "Microphone & Notifications.",Icons.Rounded.Lock,"microphone accessibility screen control notifications overlay privacy permissions update"),
    TASKS("Personal","History","Review recent requests and phone actions.",Icons.Rounded.History,"logs history pause actions"),
    VOICE("Voice & AI","Voice & Network","Bangla voice, Owner Voice Lock, noise filter & low-data mode.",Icons.Rounded.Mic,"bangla bengali english voice lock voiceprint noise guard filter low network data smooth deepx jarvis"),
    PROFILE("Personalize","About you","Tell Deepx what to call you and how you prefer answers.",Icons.Rounded.Person,"name instructions profile"),
    MEMORY("Personalize","Memory","Review saved details or turn off memory and chat history.",Icons.Rounded.Psychology,"remember forget delete"),
    LOOK("Personalize","Appearance","Change the theme, colors and font.",Icons.Rounded.Palette,"light dark mode colour"),
    LOCAL("More","Custom voice server","Optional. Use your own speech server instead of a hosted voice.",Icons.Rounded.Dns,"kokoro piper tts chatterbox"),
    CONTACT("Personal","Contacts","Save important numbers, Telegram channel & YouTube.",Icons.Rounded.Forum,"youtube telegram imranthestylishking imi114 join subscribe mom family contact call")
    ;

}

internal fun mcpLabel(running:Boolean, listening:Boolean, paired:Boolean, error:String?) = when {
    !running && !error.isNullOrBlank() -> "Couldn’t start"
    !running -> "Off"
    listening -> "Listening"
    paired -> "Active"
    else -> "Ready on phone"
}

internal fun searchWords(q:String) = q.lowercase().replace(Regex("""[^\p{L}\p{M}\p{N}]+""")," ").trim()
    .replace("anti gem","antigem").replace("whats app","whatsapp")
    .replace("वाट्सऐप","whatsapp").replace("व्हाट्सएप","whatsapp").replace("व्हाट्सऐप","whatsapp")
    .replace("आवाज","voice").replace("ऑफलाइन","offline").replace("replies","reply")

internal val mainPages = listOf(
    PrefPage.AI,
    PrefPage.ACCESS,
    PrefPage.PHONE,
    PrefPage.VOICE,
    PrefPage.OFFLINE,
    PrefPage.LOCAL,
    PrefPage.PROFILE,
    PrefPage.MEMORY,
    PrefPage.LOOK,
    PrefPage.CONTACT,
    PrefPage.TASKS,
    PrefPage.GUIDE
)

internal fun searchPages(input:String):List<PrefPage> {
    val q=searchWords(input)
    if(q.isEmpty()) return mainPages
    return mainPages.filter { p ->
        val haystack=searchWords("${p.title} ${p.tags} ${p.hint} ${p.group}")
        q.split(' ').all { it in haystack }
    }.sortedWith(
        compareBy<PrefPage> { p ->
            val title = searchWords(p.title)
            when {
                title.startsWith(q) -> 0
                q in title -> 1
                q in p.tags -> 2
                else -> 3
            }
        }.thenBy { p ->
            val idx = searchWords(p.tags).indexOf(q)
            if (idx < 0) Int.MAX_VALUE else idx
        }
    )
}

@Composable
internal fun SearchSettingsField(query:String, change:(String)->Unit) {
    val c=MaterialTheme.colorScheme
    val focus=LocalFocusManager.current
    TextField(value=query,onValueChange=change,modifier=Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=6.dp),
        singleLine=true,shape=CircleShape,placeholder={Text("Search settings")},
        leadingIcon={Icon(Icons.Rounded.Search,"Search settings")},
        trailingIcon={if(query.isNotEmpty()) IconButton({change("")}) { Icon(Icons.Rounded.Close,"Clear search") }},
        keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
        keyboardActions=KeyboardActions(onSearch={focus.clearFocus()}),
        colors=TextFieldDefaults.colors(focusedContainerColor=c.surfaceContainerHigh,
            unfocusedContainerColor=c.surfaceContainerLow,focusedIndicatorColor=Color.Transparent,
            unfocusedIndicatorColor=Color.Transparent,focusedLeadingIconColor=c.primary))
}

@Composable
internal fun SettingsIndex(query:String, change:(String)->Unit, status:String, open:(PrefPage)->Unit) {
    val colors=MaterialTheme.colorScheme
    val pages=remember(query){searchPages(query)}
    if (pages.isEmpty()) {
        Text("No matching settings", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = { change("") }) { Text("Clear search") }
        return
    }
    val focus = LocalFocusManager.current
    pages.groupBy { it.group }.forEach { (group, entries) ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(group, style = MaterialTheme.typography.labelLarge, color = colors.primary,
                modifier = Modifier.padding(start = 4.dp))
            Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerLow) {
                Column {
                    entries.forEachIndexed { i, page ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 52.dp),
                            color = colors.outlineVariant.copy(alpha = .45f))
                        Row(Modifier.fillMaxWidth().clickable {
                            focus.clearFocus()
                            open(page)
                        }.padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(page.icon, null, Modifier.size(22.dp), tint = colors.primary)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(page.title, style = MaterialTheme.typography.titleSmall)
                                Text(page.hint,
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun JarvisQuickGuide(link:()->Unit,access:()->Unit,memory:()->Unit) {
    val colors=MaterialTheme.colorScheme
    listOf(
        "Talk while you work" to "Start a call and tap Float. Say “Stop” to interrupt scrolling, or “Good night Deepx” to end the session and disconnect.",
        "Read and reply" to "Say “Read messages from Sandeep on WhatsApp”, then “What should I reply?” Check the chat before saying “Send that reply”.",
        "Watch a reel" to "Open Reels and say “Auto scroll after each reel”. Deepx waits for playback timing. If the app hides it, say “Next reel”.",
        "Call someone" to "Add Mom in Contacts. Say “Call Mom” and check the number before you confirm.",
        "Facebook Post Studio" to "Open Automation Studio to read Facebook posts clearly, react (Like, Love, Care, Haha, Wow, Sad, Angry), write or publish posts, and comment hands-free.",
        "Get current answers" to "Ask “What’s trending today?” with internet access or connect your Gemini API key."
    ).forEach { (title,body) ->
        Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
        Text(body,Modifier.padding(top=3.dp,bottom=16.dp),style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
    }
    TextButton(onClick=access) { Text("Permissions and privacy") }
    TextButton(onClick=memory) { Text("Review saved memories") }
}
