package dev.graft.app.ai.data.core

/** Small text heuristics the agent loop relies on. Pure, so they are unit-tested. */
object Heuristics {
    private val ANNOUNCES_WORK = Regex("(?i)\\b(let me (?!know)|i'll |i will |i'm going to|i am going to|going to (?:update|create|write|add|implement|build)|now i'll|next,? i)")
    private val REPORTS_DONE = Regex("(?i)\\b(i've|i have|has been|have been|updated|created|added|done|complete|finished)\\b")

    /**
     * True for a short message that promises changes without making them ("Now I'll update the files:"),
     * as opposed to a real final summary or a question to the user.
     */
    fun looksLikeUnfinishedWork(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 500 || t.endsWith("?")) return false
        if (t.contains("let me know", ignoreCase = true) || REPORTS_DONE.containsMatchIn(t)) return false
        return t.endsWith(":") || ANNOUNCES_WORK.containsMatchIn(t.takeLast(160))
    }

    /** Hidden "go ahead" messages the app adds itself carry this prefix so retry/edit never mistake them for the user's. */
    const val NUDGE_PREFIX = "[auto] "

    /**
     * Whether a tool call's streamed arguments form a complete JSON object. A reply cut off by the output limit
     * leaves a half-written call that must NOT run (it would write a truncated file).
     */
    fun argumentsComplete(args: String): Boolean {
        val t = args.trim()
        if (t.isEmpty()) return true
        if (!t.startsWith("{") || !t.endsWith("}")) return false
        var depth = 0
        var inStr = false
        var esc = false
        for (c in t) {
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '{', '[' -> depth++
                '}', ']' -> depth--
            }
            if (depth < 0) return false
        }
        return depth == 0 && !inStr
    }

    /** Rough token estimate (about 4 characters each) for the context meter. */
    fun approxTokens(chars: Int): Int = (chars + 3) / 4

    fun humanTokens(tokens: Int): String = if (tokens >= 1000) "%.1fk".format(tokens / 1000f) else tokens.toString()
}
