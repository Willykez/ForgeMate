package dev.graft.app.ai.data.core

/** Turns raw provider errors into one plain sentence about what to do. Returns null when nothing useful can be said. */
object ErrorHints {
    fun friendly(raw: String?): String? {
        val e = raw?.lowercase() ?: return null
        return when {
            "thought_signature" in e || "thoughtsignature" in e || "thought signature" in e ->
                "This model requires its internal \"thought signature\" to be sent back with tool calls. ForgeMate does this automatically, so tap Try again; if it keeps happening, switch model."
            "context length" in e || "context_length" in e || "maximum context" in e || "too many tokens" in e || "token limit" in e ->
                "The conversation is too long for this model. Start a new chat, or pick a model with a larger context."
            "401" in e || "403" in e || "unauthorized" in e || "api key" in e || "api_key" in e || "permission_denied" in e ->
                "The provider rejected your API key. Check it under Settings → Providers."
            "429" in e || "rate limit" in e || "quota" in e || "resource_exhausted" in e ->
                "Rate limit or quota reached. Wait a moment and try again, or switch to another model."
            "404" in e && ("model" in e || "not found" in e) ->
                "That model isn't available on this provider. Pick another one from the model list."
            "invalid_argument" in e || "invalid argument" in e || "400" in e ->
                "The provider rejected the request. Try again, pick another model, or lower \"Max output tokens\" in Settings."
            "unable to resolve host" in e || "timeout" in e || "timed out" in e || "connection reset" in e || "failed to connect" in e || "software caused connection abort" in e ->
                "Can't reach the provider. Check your connection and the base URL, then try again."
            "500" in e || "502" in e || "503" in e || "overloaded" in e || "unavailable" in e ->
                "The provider is having trouble right now. Try again in a moment."
            else -> null
        }
    }
}
