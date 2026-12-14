package dev.graft.app.ai.data

/** A quick "+12 −3" for an edited file: lines that are new vs lines that went away (order-insensitive). */
object DiffStat {
    fun summarize(old: String?, new: String): String {
        val newLines = lines(new)
        if (old == null) return "+${newLines.size}"
        val remaining = lines(old).groupingBy { it }.eachCount().toMutableMap()
        var added = 0
        for (line in newLines) {
            val left = remaining[line] ?: 0
            if (left > 0) remaining[line] = left - 1 else added++
        }
        val removed = remaining.values.sum()
        return if (added == 0 && removed == 0) "no changes" else "+$added −$removed"
    }

    private fun lines(s: String): List<String> = s.replace("\r\n", "\n").trimEnd('\n').split('\n').map { it.trimEnd() }
}
