package dev.graft.app.ai.data

/** One model a provider offers. Saved per provider, individually enable-able. */
data class ModelEntry(val id: String, val label: String = "", val enabled: Boolean = true)

/**
 * A provider is a name + base URL + key, with any number of models. Compatible providers use
 * Chat Completions; the official OpenAI host is routed through the native Responses API adapter.
 */
data class AiProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val enabled: Boolean,
    val models: List<ModelEntry>,
    val createdAt: Long,
    val lastUsedAt: Long
) {
    val ready: Boolean get() = apiKey.isNotBlank() || SettingsStore.isKeylessLocal(baseUrl)
    val enabledModels: List<ModelEntry> get() = models.filter { it.enabled }

    /** The runtime "provider + chosen model" the chat engine talks to. */
    fun profileFor(modelId: String) = ProviderProfile(
        id = id, name = name, baseUrl = baseUrl, apiKey = apiKey,
        model = GeminiCompat.normalizeModelId(modelId), createdAt = createdAt, lastUsedAt = lastUsedAt
    )
}

/** A model returned by a provider's /models endpoint. */
data class DiscoveredModel(val id: String, val label: String, val isFree: Boolean)

/** Quick-start values for the add-provider form. A shortcut, never a requirement. */
data class ProviderPreset(val name: String, val baseUrl: String, val suggestedModels: List<String>, val note: String)

object ProviderPresets {
    // Suggested models are only starting points; "Fetch models" asks the provider what it really has.
    val all = listOf(
        ProviderPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", emptyList(), "Google AI Studio key"),
        ProviderPreset("OpenAI", "https://api.openai.com/v1", listOf("gpt-4o-mini"), "OpenAI Responses API · API key required"),
        ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", listOf("openrouter/auto"), "Hundreds of models, many free"),
        ProviderPreset("DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-chat", "deepseek-reasoner"), "api.deepseek.com"),
        ProviderPreset("Groq", "https://api.groq.com/openai/v1", emptyList(), "Very fast open models"),
        ProviderPreset("Mistral", "https://api.mistral.ai/v1", listOf("codestral-latest"), "api.mistral.ai"),
        ProviderPreset("xAI", "https://api.x.ai/v1", emptyList(), "api.x.ai"),
        ProviderPreset("Together", "https://api.together.xyz/v1", emptyList(), "Open models, pay as you go"),
        ProviderPreset("Fireworks", "https://api.fireworks.ai/inference/v1", emptyList(), "Fast open models"),
        ProviderPreset("Perplexity", "https://api.perplexity.ai", emptyList(), "Search-grounded answers"),
        ProviderPreset("Ollama (local)", "http://10.0.2.2:11434/v1", listOf("llama3.1"), "On your machine, no key"),
        ProviderPreset("LM Studio (local)", "http://10.0.2.2:1234/v1", emptyList(), "On your machine, no key")
    )
}
