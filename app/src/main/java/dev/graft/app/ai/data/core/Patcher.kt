package dev.graft.app.ai.data.core

/**
 * The text-editing brain of the `patch_file` tool. Models rarely reproduce a snippet byte-for-byte
 * (indentation drifts, trailing spaces vanish, CRLF vs LF), and a patch tool that rejects those makes the
 * agent fall back to rewriting whole files. So: exact match first; if that fails, retry ignoring
 * leading/trailing whitespace on each line; either way the match must be UNIQUE.
 */
object Patcher {

    sealed interface Result {
        data class Ok(val text: String, val fuzzy: Boolean, val line: Int) : Result
        data class Fail(val message: String) : Result
    }

    fun apply(original: String, search: String, replace: String): Result {
        if (search.isEmpty()) return Result.Fail("The search block is empty. Pass the exact text to replace.")
        val crlf = original.contains("\r\n")
        val text = original.replace("\r\n", "\n")
        val find = search.replace("\r\n", "\n")
        val with = replace.replace("\r\n", "\n")

        val first = text.indexOf(find)
        if (first >= 0) {
            if (text.indexOf(find, first + 1) >= 0) {
                return Result.Fail("The search block matches more than one place. Include more surrounding lines so it is unique.")
            }
            val out = text.substring(0, first) + with + text.substring(first + find.length)
            return Result.Ok(restore(out, crlf), false, lineOf(text, first))
        }

        // Fuzzy: compare line by line ignoring surrounding whitespace.
        val tl = text.split('\n')
        val sl = find.trim('\n').split('\n')
        val key = sl.map { it.trim() }
        if (key.all { it.isEmpty() }) return Result.Fail("The search block is only whitespace.")
        val hits = ArrayList<Int>()
        var i = 0
        while (i + sl.size <= tl.size) {
            var ok = true
            for (k in sl.indices) if (tl[i + k].trim() != key[k]) { ok = false; break }
            if (ok) hits += i
            i++
        }
        if (hits.size > 1) return Result.Fail("The search block matches ${hits.size} places (ignoring whitespace). Include more surrounding lines.")
        if (hits.size == 1) {
            val at = hits[0]
            val rl = with.trim('\n').split('\n')
            // Re-indent the replacement by the difference between the file's indent and the search's indent.
            val fileIndent = leading(tl[at])
            val searchIndent = leading(sl.first { it.isNotBlank() })
            val adj = rl.map { line ->
                if (line.isBlank()) line
                else if (searchIndent.isEmpty()) fileIndent + line
                else if (line.startsWith(searchIndent)) fileIndent + line.removePrefix(searchIndent)
                else line
            }
            val merged = tl.subList(0, at) + adj + tl.subList(at + sl.size, tl.size)
            return Result.Ok(restore(merged.joinToString("\n"), crlf), true, at + 1)
        }
        return Result.Fail("The search block was not found. Read the file again and copy the lines exactly" + hint(tl, key))
    }

    private fun leading(s: String) = s.takeWhile { it == ' ' || it == '\t' }
    private fun restore(s: String, crlf: Boolean) = if (crlf) s.replace("\n", "\r\n") else s
    private fun lineOf(text: String, index: Int) = text.substring(0, index).count { it == '\n' } + 1

    /** Points at the nearest line so the model can correct itself instead of guessing. */
    private fun hint(lines: List<String>, key: List<String>): String {
        val probe = key.firstOrNull { it.length >= 6 } ?: return "."
        val token = probe.split(' ', '(', '.', '=').firstOrNull { it.length >= 4 }
        val at = lines.indexOfFirst { it.trim().contains(probe) }.takeIf { it >= 0 }
            ?: token?.let { t -> lines.indexOfFirst { it.contains(t) } } ?: -1
        return if (at >= 0) ". The first line of your block looks like line ${at + 1}: \"${lines[at].trim().take(100)}\"." else "."
    }
}
