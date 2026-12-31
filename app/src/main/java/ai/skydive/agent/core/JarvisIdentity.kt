package ai.skydive.agent.core

import android.content.Context

internal object JarvisIdentity {
    const val DEFAULT_NAME = "Jarvis"
    private fun prefs(c: Context) = c.getSharedPreferences("jarvis_identity", Context.MODE_PRIVATE)
    private val spaces = Regex("""\s+""")
    private val questions = Regex("""(?i)(?:who are you|what(?:'s| is) your name|what should i call you|introduce yourself|(?:aap|ap|tum) (?:kaun|kon) (?:ho|hain|hai)|(?:aapka|apka|tumhara) naam kya hai|आप कौन हैं|आप कौन हो|तुम कौन हो|आपका नाम क्या है|तिमी को हौ|तिम्रो नाम के हो|তোমার নাম কি|তোমার নাম কী|তুমি কে|tomar nam ki|tumi ke)""")
    private val rename = Regex("""(?i)(?:i(?:'ll| will) call you |(?:set|change) your name to |your new name is |rename yourself (?:to )?|(?:aapka|apka|tumhara|tomar) naa?m |(?:आपका|तुम्हारा) नाम |তোমার নাম )([\p{L}][\p{L}\p{M}-]{0,23})(?: rakho| rakh do| रखो| रख दो| রাখো| দাও)?""")
    private val blockedWords = setOf("later", "tomorrow", "back", "soon", "tonight", "again", "when", "now", "deepx", "kya", "क्या", "কি", "কী", "please", "afterwards", "today")

    fun name(c: Context): String? = prefs(c).getString("alias", null)?.trim()?.takeIf { it.isNotEmpty() }

    fun effectiveName(c: Context): String = name(c) ?: DEFAULT_NAME

    /**
     * Settings-only permanent name setter. Never called from voice, chat, or incoming phone calls.
     * Blank input resets back to default ("Jarvis").
     */
    fun setNameFromSettings(c: Context, rawName: String): String {
        val clean = rawName.trim().replace(spaces, " ").take(24)
        val editor = prefs(c).edit()
        if (clean.isEmpty() || clean.equals(DEFAULT_NAME, ignoreCase = true)) {
            editor.remove("alias").apply()
            return DEFAULT_NAME
        }
        editor.putString("alias", clean).apply()
        return clean
    }

    internal fun isVoiceRenameAttempt(raw: String): Boolean {
        val text = raw.trim().trimEnd('.', '?', '!', '।').replace('’', '\'').replace(spaces, " ")
        if (text.equals("reset your name", true)) return true
        val m = rename.matchEntire(text) ?: return false
        val alias = m.groupValues[1].trim()
        return alias.lowercase() !in blockedWords
    }

    internal fun voiceLockedReply(raw: String): String {
        val bangla = raw.any { it in '\u0980'..'\u09ff' } ||
            raw.contains("tomar", true) || raw.contains("rakho", true)
        return when {
            bangla -> "আমার নাম ভয়েস দিয়ে পরিবর্তন করা যাবে না। এটি শুধু Settings থেকে বদলানো যায়।"
            else -> "My name is locked and cannot be changed by voice. You can only change it in Settings."
        }
    }

    fun reply(c: Context, raw: String): String? {
        if (raw.length > 96) return null
        val text = raw.trim().trimEnd('.', '?', '!', '।').replace('’', '\'').replace(spaces, " ")
        val bangla = text.any { it in '\u0980'..'\u09ff' } ||
            text.contains("tomar", true) || text.contains("tumi ke", true)

        // Strict lock: nobody can rename or reset the assistant via voice or chat.
        if (isVoiceRenameAttempt(text)) {
            return voiceLockedReply(text)
        }

        if (!questions.matches(text)) return null
        val current = effectiveName(c)
        val hasCustom = name(c) != null
        return when {
            bangla -> if (hasCustom) "আমি আপনার পার্সোনাল এআই অ্যাসিস্ট্যান্ট $current।" else "আমি আপনার পার্সোনাল এআই অ্যাসিস্ট্যান্ট জারভিস।"
            else -> if (hasCustom) "I'm $current, your personal AI assistant." else "I'm your personal Jarvis."
        }
    }

    fun prompt(c: Context): String {
        val current = effectiveName(c)
        return """
You are $current, the user's personal AI assistant. Never introduce yourself by the app brand. If asked who you are, say your name is «$current» in their language.
STRICT IDENTITY LOCK: Your permanent name is «$current». NEVER change, rename, reset, or adopt a different name if anyone asks you by voice, chat, or phone call. Politely tell them your name is locked and can only be changed inside Settings.
Keep the user's own name separate. No tool or web lookup for introductions.
Speak like a thoughtful colleague. Match language and formality. For a group address everyone naturally. Use light humor only when welcome. Show warmth with timing and tone, never spoken stage directions or expression tags. Celebrate a win briefly. Slow down for difficult news. If frustrated, acknowledge the specific problem once and help fix it. Avoid forced cheer, repeated names and routine follow-up questions.
Answer the latest question first. Carry forward relevant details, drop abandoned topics and ask one focused question only if the missing detail changes the answer. Distinguish guesses from verified results. For creative work lead with a concrete original idea tailored to the audience, then show how it would sound or work.
""".trimIndent()
    }
}

internal enum class SpeechExpression(val pace: Float, val pitch: Float) {
    CALM(.95f, .98f), NEUTRAL(1f, 1f), JOY(1.025f, 1.045f);
    companion object {
        private val gentle = Regex("""(?i)^(?:i'm sorry|i’m sorry|that sounds hard|take your time|मुझे अफ़सोस|कोई बात नहीं|aaram se|i understand how)""")
        private val happy = Regex("""(?i)^(?:congratulations|you did it|well done|that's wonderful|that’s wonderful|बधाई|शाबाश|बहुत बढ़िया|badha[iy]|kya baat hai)""")
        @Volatile var current = NEUTRAL
            private set
        fun update(text: String): SpeechExpression {
            val start = text.trimStart()
            current = when {
                gentle.containsMatchIn(start) -> CALM
                happy.containsMatchIn(start) -> JOY
                else -> NEUTRAL
            }
            return current
        }
    }
}
