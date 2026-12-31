package ai.skydive.agent.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID

@Serializable
data class CustomSkill(
    val id: String = "skill_${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val category: String = "custom", // "education", "research", "video_editing", "custom"
    val triggers: List<String> = emptyList(),
    val instructions: String,
    val alwaysActive: Boolean = false,
    val enabled: Boolean = true,
    val builtIn: Boolean = false
)

@Serializable
data class KnowledgeEntry(
    val id: String = "know_${UUID.randomUUID().toString().take(8)}",
    val title: String,
    val topic: String = "",
    val content: String,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Universal On-Device Skills & Knowledge Base Engine for Deepx Jarvis.
 *
 * - Ships with 3 ready-to-use, toggleable starter skills + practical knowledge packs:
 *   1) Interactive Course & Language Tutor (teaches English, Arabic, Korean, Japanese, coding, or any course from Bangla)
 *   2) Live Online Information & Research Copilot (verified real-time web answers)
 *   3) Video Editing Copilot (CapCut, VN, InShot, KineMaster, YouTube Shorts/Reels workflow + hooks, audio, captions, export)
 * - Users can add unlimited custom Skills (instructions + trigger keywords + always-active flag)
 *   and unlimited custom Knowledge Packs (typed, pasted, or imported from .txt / .md / .json files).
 * - Automatically injects Always-Active + query-matched Skills & Knowledge into BOTH Gemini Live
 *   and Hybrid Brain prompts (Gemini Pro, FreeAI, OpenAI/ChatGPT, Groq, OpenRouter, Local) so Jarvis
 *   strictly follows whatever knowledge the user supplies.
 */
object SkillAndKnowledgeHub {

    private const val DIR_NAME = "jarvis_skills_knowledge"
    private const val SKILLS_FILE = "skills_v1.json"
    private const val KNOWLEDGE_FILE = "knowledge_v1.json"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }
    private val lock = Any()

    private val _skills = MutableStateFlow<List<CustomSkill>>(emptyList())
    val skills: StateFlow<List<CustomSkill>> = _skills.asStateFlow()

    private val _knowledge = MutableStateFlow<List<KnowledgeEntry>>(emptyList())
    val knowledge: StateFlow<List<KnowledgeEntry>> = _knowledge.asStateFlow()

    @Volatile private var hydrated = false

    internal fun defaultStarterSkills(): List<CustomSkill> = listOf(
        CustomSkill(
            id = "builtin_course_language_tutor",
            name = "Course & Language Tutor (কোর্স ও ভাষা শিক্ষক)",
            category = "education",
            triggers = listOf(
                "course", "learn", "teach", "lesson", "quiz", "practice", "english", "arabic",
                "korean", "japanese", "grammar", "vocabulary", "pronunciation", "spoken",
                "কোর্স", "ভাষা", "শেখাও", "শিখতে", "ইংরেজি", "আরবি", "কোরিয়ান", "জাপানি",
                "ব্যাকরণ", "উচ্চারণ", "প্র্যাকটিস", "পড়াও", "কুইজ", "লেসন"
            ),
            instructions = "Act as a warm, structured personal teacher and language coach. " +
                "1) First check or recall the user's level and topic. " +
                "2) Teach step-by-step in short digestible lessons: Core rule -> 2 everyday Bangladeshi examples -> Pronunciation tip in Bengali script -> 1 quick interactive practice question. " +
                "3) Wait for their spoken/typed answer, praise progress, correct mistakes gently, and advance to the next step. " +
                "4) Use show_visual_lesson for vocabulary flashcards or drills when helpful, and save their course progress with save_meaningful_memory.",
            alwaysActive = true,
            enabled = true,
            builtIn = true
        ),
        CustomSkill(
            id = "builtin_online_research",
            name = "Online Info & Research (অনলাইন তথ্য ও রিসার্চ)",
            category = "research",
            triggers = listOf(
                "news", "price", "weather", "today", "latest", "online", "search", "google",
                "fact", "update", "dollar", "gold", "cricket", "football", "tutorial", "how to",
                "খবর", "দাম", "আবহাওয়া", "আবহাওয়া", "আজকের", "অনলাইন", "সার্চ", "তথ্য", "ডলার", "সোনা", "কীভাবে"
            ),
            instructions = "For ANY real-time, current, or factual question, immediately use search_realtime_web (or show_visual_explanation for visual breakdowns) before answering. " +
                "Summarize live verified facts clearly in natural Bangladeshi Bengali (or English if asked), keep answers crisp and practical, and never invent unverified numbers, dates, or prices.",
            alwaysActive = true,
            enabled = true,
            builtIn = true
        ),
        CustomSkill(
            id = "builtin_video_editing_copilot",
            name = "Video Editing Copilot (ভিডিও এডিটিং গাইড)",
            category = "video_editing",
            triggers = listOf(
                "video edit", "editing", "capcut", "vn", "inshot", "kinemaster", "premiere",
                "ffmpeg", "reels", "shorts", "youtube", "subtitle", "caption", "color grade",
                "transition", "hook", "thumbnail", "audio", "bgm", "export", "cut",
                "ভিডিও এডিট", "এডিটিং", "ক্যাপকাট", "সাবটাইটেল", "ক্যাপশন", "রিলস", "শর্টস", "থাম্বনেইল"
            ),
            instructions = "Act as a hands-on mobile and YouTube video editor. " +
                "Give exact actionable steps for CapCut, VN, InShot, KineMaster, or FFmpeg: " +
                "1) Strong 3-second visual/spoken hook. " +
                "2) Tighten pacing with jump cuts (remove dead pauses >0.4s) and J/L audio cuts. " +
                "3) Audio balance: normalize voice to -6dB..-3dB, duck background music to -18dB..-22dB, enable noise reduction. " +
                "4) Clean high-contrast Bangla/English captions centered in the safe zone (above Shorts/Reels UI). " +
                "5) Export at 1080p 30/60fps high bitrate (H.264) for crisp YouTube/Reels uploads. " +
                "When Screen Control is active and the user asks, open CapCut/VN and guide or tap tools directly.",
            alwaysActive = true,
            enabled = true,
            builtIn = true
        )
    )

    internal fun defaultStarterKnowledge(): List<KnowledgeEntry> = listOf(
        KnowledgeEntry(
            id = "builtin_know_video_workflow",
            title = "Mobile Video Editing Workflow (CapCut / VN / YouTube)",
            topic = "video editing, capcut, vn, reels, shorts, youtube, subtitles, audio, export",
            content = """
Mobile Video Editing Checklist (YouTube, Reels, TikTok):
- Aspect Ratio: 9:16 for Reels/Shorts/TikTok; 16:9 for YouTube long videos.
- First 3 Seconds Hook: Start mid-action or with the main payoff question; cut long intros.
- Clean Cuts: Split and remove silences, breaths, and filler pauses so viewer retention stays high.
- Audio Mixing: Keep spoken voice loud and crisp (100% volume + Reduce Noise ON), keep BGM at 10-18% so voice never gets buried.
- Captions & Subtitles: Use Auto Captions or clean bold Bangla/English text with dark outline/shadow; avoid bottom 20% where Reels/Shorts buttons sit.
- Color Polish: Slight Contrast +8, Saturation +10, Sharpen +15; keep skin tones natural.
- Export Settings: 1080p, 30fps or 60fps (matching source), Recommended/High bitrate; avoid re-exporting compressed clips twice.
            """.trimIndent(),
            enabled = true,
            builtIn = true
        ),
        KnowledgeEntry(
            id = "builtin_know_language_course_blueprint",
            title = "Daily 10-Minute Language Learning Blueprint",
            topic = "language course, spoken english, arabic, korean, japanese, bangla to english, study plan",
            content = """
Daily 10-Minute Spoken Language Lesson Structure:
- Minute 1-2 (Warmup): Review 3 words/phrases from the previous lesson.
- Minute 3-5 (Core Pattern): Learn 1 high-frequency sentence structure (e.g. 'Could you please...', 'I would like to...', 'How much is...').
- Minute 6-8 (Real-Life Roleplay): Practice a 4-turn conversation (ordering food, job interview, travel, client call) with immediate gentle pronunciation & grammar feedback.
- Minute 9-10 (Mini Quiz): Translate 3 short Bangla sentences into the target language aloud.
            """.trimIndent(),
            enabled = true,
            builtIn = true
        )
    )

    private fun storeDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    fun ensureLoaded(context: Context) {
        if (hydrated) return
        synchronized(lock) {
            if (hydrated) return
            val dir = storeDir(context)
            val skillsFile = File(dir, SKILLS_FILE)
            val knowledgeFile = File(dir, KNOWLEDGE_FILE)

            val loadedSkills = if (skillsFile.isFile) {
                runCatching { json.decodeFromString<List<CustomSkill>>(skillsFile.readText()) }.getOrNull()
            } else null

            val mergedSkills = if (loadedSkills == null) {
                defaultStarterSkills().also { saveSkillsLocked(context, it) }
            } else {
                // Ensure any new starter skills are present without duplicating or overwriting user edits
                val existingIds = loadedSkills.map { it.id }.toSet()
                val missing = defaultStarterSkills().filter { it.id !in existingIds }
                if (missing.isEmpty()) loadedSkills else (loadedSkills + missing).also { saveSkillsLocked(context, it) }
            }

            val loadedKnowledge = if (knowledgeFile.isFile) {
                runCatching { json.decodeFromString<List<KnowledgeEntry>>(knowledgeFile.readText()) }.getOrNull()
            } else null

            val mergedKnowledge = if (loadedKnowledge == null) {
                defaultStarterKnowledge().also { saveKnowledgeLocked(context, it) }
            } else {
                val existingIds = loadedKnowledge.map { it.id }.toSet()
                val missing = defaultStarterKnowledge().filter { it.id !in existingIds }
                if (missing.isEmpty()) loadedKnowledge else (loadedKnowledge + missing).also { saveKnowledgeLocked(context, it) }
            }

            _skills.value = mergedSkills
            _knowledge.value = mergedKnowledge
            hydrated = true
        }
    }

    fun listSkills(context: Context): List<CustomSkill> {
        ensureLoaded(context)
        return _skills.value
    }

    fun listKnowledge(context: Context): List<KnowledgeEntry> {
        ensureLoaded(context)
        return _knowledge.value
    }

    fun addOrUpdateSkill(
        context: Context,
        name: String,
        instructions: String,
        triggersCsv: String = "",
        category: String = "custom",
        alwaysActive: Boolean = false,
        id: String? = null
    ): CustomSkill {
        ensureLoaded(context)
        val triggers = triggersCsv.split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val entry = CustomSkill(
            id = id?.takeIf { it.isNotBlank() } ?: "skill_${UUID.randomUUID().toString().take(8)}",
            name = name.trim().take(80),
            category = category.trim().ifEmpty { "custom" },
            triggers = triggers,
            instructions = instructions.trim().take(2400),
            alwaysActive = alwaysActive,
            enabled = true,
            builtIn = false
        )
        synchronized(lock) {
            val next = _skills.value.filterNot { it.id == entry.id } + entry
            _skills.value = next
            saveSkillsLocked(context, next)
        }
        return entry
    }

    fun toggleSkill(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        synchronized(lock) {
            val next = _skills.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
            _skills.value = next
            saveSkillsLocked(context, next)
        }
    }

    fun deleteSkill(context: Context, id: String) {
        ensureLoaded(context)
        synchronized(lock) {
            val next = _skills.value.filterNot { it.id == id }
            _skills.value = next
            saveSkillsLocked(context, next)
        }
    }

    fun addOrUpdateKnowledge(
        context: Context,
        title: String,
        topic: String,
        content: String,
        id: String? = null
    ): KnowledgeEntry {
        ensureLoaded(context)
        val entry = KnowledgeEntry(
            id = id?.takeIf { it.isNotBlank() } ?: "know_${UUID.randomUUID().toString().take(8)}",
            title = title.trim().take(100),
            topic = topic.trim().take(220),
            content = content.trim().take(12_000),
            enabled = true,
            builtIn = false,
            updatedAtMs = System.currentTimeMillis()
        )
        synchronized(lock) {
            val next = listOf(entry) + _knowledge.value.filterNot { it.id == entry.id }
            _knowledge.value = next
            saveKnowledgeLocked(context, next)
        }
        return entry
    }

    fun toggleKnowledge(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        synchronized(lock) {
            val next = _knowledge.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
            _knowledge.value = next
            saveKnowledgeLocked(context, next)
        }
    }

    fun deleteKnowledge(context: Context, id: String) {
        ensureLoaded(context)
        synchronized(lock) {
            val next = _knowledge.value.filterNot { it.id == id }
            _knowledge.value = next
            saveKnowledgeLocked(context, next)
        }
    }

    /**
     * Ranks enabled custom knowledge packs against a spoken/typed query (100% offline, <2ms).
     */
    fun searchKnowledge(
        context: Context,
        query: String,
        limit: Int = 4
    ): List<KnowledgeEntry> {
        ensureLoaded(context)
        return searchKnowledgeInMemory(_knowledge.value, query, limit)
    }

    internal fun searchKnowledgeInMemory(
        entries: List<KnowledgeEntry>,
        query: String,
        limit: Int = 4
    ): List<KnowledgeEntry> {
        val enabled = entries.filter { it.enabled && it.content.isNotBlank() }
        if (enabled.isEmpty()) return emptyList()
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return enabled.take(limit)

        return enabled.map { item ->
            val titleLow = item.title.lowercase(Locale.US)
            val topicLow = item.topic.lowercase(Locale.US)
            val bodyLow = item.content.lowercase(Locale.US)
            var score = 0
            for (tok in tokens) {
                if (titleLow.contains(tok)) score += 6
                if (topicLow.contains(tok)) score += 4
                if (bodyLow.contains(tok)) score += 2
            }
            // User-supplied custom knowledge takes priority over built-in starter packs when relevant
            if (!item.builtIn && score > 0) score += 10
            item to score
        }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    internal fun matchSkillsInMemory(
        allSkills: List<CustomSkill>,
        query: String,
        maxSkills: Int = 6
    ): List<CustomSkill> {
        val enabled = allSkills.filter { it.enabled && it.instructions.isNotBlank() }
        if (enabled.isEmpty()) return emptyList()
        val always = enabled.filter { it.alwaysActive }
        val qLow = query.trim().lowercase(Locale.US)
        val qTokens = tokenize(query)
        val dynamic = enabled.filter { !it.alwaysActive }.mapNotNull { skill ->
            var score = 0
            if (qLow.isNotEmpty()) {
                for (trig in skill.triggers) {
                    val t = trig.lowercase(Locale.US)
                    if (t.isNotEmpty() && qLow.contains(t)) score += 5
                }
                for (tok in qTokens) {
                    if (skill.name.lowercase(Locale.US).contains(tok)) score += 3
                    if (skill.instructions.lowercase(Locale.US).contains(tok)) score += 1
                }
            }
            if (score > 0) skill to score else null
        }.sortedByDescending { it.second }.map { it.first }

        return (always + dynamic).distinctBy { it.id }.take(maxSkills)
    }

    /**
     * Builds the compact, authoritative Skills & Custom Knowledge prompt block injected into
     * BOTH Gemini Live and Hybrid Brain (Gemini Pro, FreeAI, OpenAI/ChatGPT, Groq, Local).
     */
    fun buildPromptBlock(
        context: Context,
        userQuery: String = "",
        maxChars: Int = 2_400
    ): String {
        ensureLoaded(context)
        return buildPromptBlockFromData(_skills.value, _knowledge.value, userQuery, maxChars)
    }

    internal fun buildPromptBlockFromData(
        allSkills: List<CustomSkill>,
        allKnowledge: List<KnowledgeEntry>,
        userQuery: String,
        maxChars: Int = 2_400
    ): String {
        val activeSkills = matchSkillsInMemory(allSkills, userQuery, maxSkills = 6)
        val matchedKnowledge = if (userQuery.isBlank()) {
            // In persistent Live sessions (no single query yet), include custom user-added knowledge summaries + top starter pack
            val customFirst = allKnowledge.filter { it.enabled && !it.builtIn }
            val builtIn = allKnowledge.filter { it.enabled && it.builtIn }
            (customFirst + builtIn).take(4)
        } else {
            val hits = searchKnowledgeInMemory(allKnowledge, userQuery, limit = 3)
            if (hits.isNotEmpty()) hits else allKnowledge.filter { it.enabled && !it.builtIn }.take(2)
        }

        if (activeSkills.isEmpty() && matchedKnowledge.isEmpty()) return ""

        val sb = StringBuilder()
        sb.append("ACTIVE USER SKILLS & KNOWLEDGE BASE (Follow these skills & user-supplied knowledge strictly whenever relevant; call search_custom_knowledge if more detail is needed):\n")
        if (activeSkills.isNotEmpty()) {
            sb.append("SKILLS:\n")
            for (s in activeSkills) {
                val line = "- [${s.name}]: ${s.instructions.replace('\n', ' ').take(420)}\n"
                if (sb.length + line.length > maxChars) break
                sb.append(line)
            }
        }
        if (matchedKnowledge.isNotEmpty() && sb.length < maxChars - 120) {
            sb.append("KNOWLEDGE PACKS:\n")
            for (k in matchedKnowledge) {
                val budget = (maxChars - sb.length - 40).coerceIn(140, 650)
                val snippet = k.content.replace(Regex("\\s+"), " ").take(budget)
                val line = "- [${k.title}]: $snippet\n"
                if (sb.length + line.length > maxChars) break
                sb.append(line)
            }
        }
        return sb.toString().trim()
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase(Locale.US)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()

    private fun saveSkillsLocked(context: Context, list: List<CustomSkill>) {
        runCatching {
            File(storeDir(context), SKILLS_FILE).writeText(json.encodeToString(list))
        }
    }

    private fun saveKnowledgeLocked(context: Context, list: List<KnowledgeEntry>) {
        runCatching {
            File(storeDir(context), KNOWLEDGE_FILE).writeText(json.encodeToString(list))
        }
    }
}
