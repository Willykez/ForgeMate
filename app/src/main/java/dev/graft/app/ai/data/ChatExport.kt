package dev.graft.app.ai.data

/** Turns a conversation into readable Markdown: what you asked, what the agent said, and the code it wrote. */
object ChatExport {

    fun toMarkdown(messages: List<UiChatMessage>, projectName: String?): String = buildString {
        val title = messages.firstOrNull { it.role == "user" }?.text?.lineSequence()?.firstOrNull()?.trim()?.take(70).orEmpty().ifBlank { "Conversation" }
        appendLine("# $title")
        if (!projectName.isNullOrBlank()) appendLine("_Project: ${projectName}_")
        appendLine()
        for (m in messages) {
            if (m.role == "user") {
                appendLine("**You**").appendLine()
                appendLine(m.text.trim()).appendLine()
                continue
            }
            if (m.text.isBlank() && m.toolChips.isEmpty()) continue
            appendLine("**ForgeMate**").appendLine()
            if (m.text.isNotBlank()) appendLine(m.text.trim()).appendLine()
            for (c in m.toolChips) {
                when (c.toolName) {
                    ToolRegistry.WRITE_FILE -> {
                        val path = c.path.orEmpty()
                        appendLine("`${path}` — ${if (c.isNewFile == false) "edited" else "created"}${c.detail?.let { " ($it)" }.orEmpty()}").appendLine()
                        val code = c.content.orEmpty()
                        if (code.isNotBlank()) {
                            val fence = if (code.contains("```")) "~~~~" else "```"
                            appendLine(fence + path.substringAfterLast('.', ""))
                            appendLine(code.trimEnd('\n'))
                            appendLine(fence).appendLine()
                        }
                    }
                    ToolRegistry.PATCH_FILE -> {
                        val path = c.path.orEmpty()
                        appendLine("`${path}` — patched${c.detail?.let { " ($it)" }.orEmpty()}").appendLine()
                        val rows = dev.graft.app.ai.data.core.LineDiff.diff(c.before, c.content.orEmpty(), 2)
                        if (rows.isNotEmpty()) {
                            appendLine("```diff")
                            for (r in rows) appendLine(when (r.kind) {
                                dev.graft.app.ai.data.core.DiffLine.Kind.ADD -> "+ ${r.text}"
                                dev.graft.app.ai.data.core.DiffLine.Kind.DEL -> "- ${r.text}"
                                dev.graft.app.ai.data.core.DiffLine.Kind.SKIP -> "  … ${r.text}"
                                else -> "  ${r.text}"
                            })
                            appendLine("```").appendLine()
                        }
                    }
                    ToolRegistry.READ_FILE -> appendLine("- Read `${c.path.orEmpty()}`")
                    ToolRegistry.MOVE_FILE -> appendLine("- Moved `${c.path.orEmpty()}` → `${c.content.orEmpty()}`")
                    ToolRegistry.DELETE_FILE -> appendLine("- Deleted `${c.path.orEmpty()}`")
                    ToolRegistry.ASK_USER, ToolRegistry.PROPOSE_PLAN ->
                        appendLine("> ${c.content.orEmpty()}${c.detail?.let { " → **$it**" }.orEmpty()}").appendLine()
                    else -> appendLine("- ${c.toolName} ${c.path.orEmpty()}".trimEnd())
                }
            }
            appendLine()
        }
    }.trimEnd() + "\n"
}
