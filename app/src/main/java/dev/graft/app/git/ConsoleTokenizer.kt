package dev.graft.app.git

/**
 * Splits a console line into arguments the way a shell would, which matters most for release notes:
 *
 *     tag -a v1.2.0 -m "v1.2.0" -m "## New
 *     - Add dark mode"
 *
 * - Whitespace (including newlines) separates tokens **except inside quotes**, so a multi-line quoted block
 *   stays one token.
 * - `'...'` is literal (no escapes) and may contain `"`; `"..."` honours `\"` and `\\` and may contain `'`.
 * - Adjacent pieces join (`--message="a b"` -> `--message=a b`).
 * - An empty quoted string is a real, empty token (`-m ""`), not nothing.
 * - An unclosed quote takes the rest of the line (lenient); [hasUnclosedQuote] tells the UI so Enter can
 *   insert a newline instead of sending half a command.
 */
object ConsoleTokenizer {

    fun tokenize(input: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var started = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c == '\'' -> {
                    started = true
                    i++
                    while (i < input.length && input[i] != '\'') { current.append(input[i]); i++ }
                }
                c == '"' -> {
                    started = true
                    i++
                    while (i < input.length && input[i] != '"') {
                        if (input[i] == '\\' && i + 1 < input.length && (input[i + 1] == '"' || input[i + 1] == '\\')) {
                            current.append(input[i + 1])
                            i += 2
                        } else {
                            current.append(input[i])
                            i++
                        }
                    }
                }
                c.isWhitespace() -> {
                    if (started) { tokens.add(current.toString()); current.clear(); started = false }
                }
                else -> { started = true; current.append(c) }
            }
            i++   // steps past the closing quote of a quoted piece, or onto the next character
        }
        if (started) tokens.add(current.toString())
        return tokens
    }

    /** True while the line ends inside an open `'` or `"` - i.e. the command isn't finished yet. */
    fun hasUnclosedQuote(input: String): Boolean {
        var quote: Char? = null
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (quote == null) {
                if (c == '\'' || c == '"') quote = c
            } else if (quote == '"' && c == '\\' && i + 1 < input.length && (input[i + 1] == '"' || input[i + 1] == '\\')) {
                i++   // escaped character: skip it
            } else if (c == quote) {
                quote = null
            }
            i++
        }
        return quote != null
    }

    /** Wraps [arg] so that [tokenize] reads it back as exactly one token, whatever it contains. */
    fun quote(arg: String): String = "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
