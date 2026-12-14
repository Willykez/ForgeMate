package dev.graft.app.ai.data.core

/**
 * Decides whether to send `reasoning_effort`, and with what value. Sending it to a provider that doesn't
 * know the parameter is a hard 400, so it is only ever sent where it is understood:
 * Gemini 3+/4+ (thinking level) and OpenAI reasoning models. Everyone else gets null.
 */
object ReasoningPolicy {
    /** User-facing levels, in order. "auto" lets the app pick a sensible default per model. */
    val LEVELS = listOf("auto", "low", "medium", "high")

    private fun bare(model: String) = model.trim().lowercase().removePrefix("models/")

    fun isGeminiThinking(baseUrl: String, model: String): Boolean {
        val m = bare(model)
        return baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true) &&
            (m.startsWith("gemini-3") || m.startsWith("gemini-4"))
    }

    fun isOpenAiReasoning(baseUrl: String, model: String): Boolean {
        if (!baseUrl.contains("api.openai.com", ignoreCase = true)) return false
        val m = bare(model)
        return m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") || m.startsWith("gpt-5")
    }

    fun effort(baseUrl: String, model: String, level: String): String? {
        val l = level.trim().lowercase()
        return when {
            // Auto sends nothing: each Gemini model has its own set of accepted levels (gemini-4-hydrogen rejects
            // "minimal"), so the provider's own default is the only value that is safe for every model.
            isGeminiThinking(baseUrl, model) -> if (l in setOf("low", "medium", "high")) l else null
            isOpenAiReasoning(baseUrl, model) -> when (l) {
                "low", "medium", "high" -> l
                else -> null
            }
            else -> null
        }
    }
}
