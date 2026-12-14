package dev.graft.app.ui.screens.actions

internal data class LogLine(val number: Int, val text: String, val isError: Boolean)

/** Cleans a raw GitHub Actions log and finds the lines that explain a failure. */
internal object LogAnalysis {
    private val ansi = Regex("\u001B\\[[0-9;]*[A-Za-z]")
    private val timestamp = Regex("^\\uFEFF?\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z ?")
    private val errorLine = Regex(
        "##\\[error\\]|^e: |\\berror:|^Error:|\\bFAILED\\b|FAILURE:|BUILD FAILED|\\bException\\b|" +
            "exit code [1-9]|Unresolved reference|Cannot find symbol|\\bfatal:",
    )

    fun lines(raw: String): List<LogLine> =
        raw.lineSequence().mapIndexed { i, line ->
            val text = timestamp.replace(ansi.replace(line, ""), "")
            LogLine(i + 1, text, errorLine.containsMatchIn(text))
        }.toList()

    /** The error lines, without GitHub's markers or repeats, ready to paste into a message. */
    fun errors(lines: List<LogLine>): List<String> =
        lines.filter { it.isError }.map { it.text.removePrefix("##[error]").trim() }
            .filter { it.isNotEmpty() }.distinct().take(60)
}
