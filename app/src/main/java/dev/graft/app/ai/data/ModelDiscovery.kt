package dev.graft.app.ai.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request

/**
 * Asks a provider which models it has: GET {baseUrl}/models, the de-facto standard that OpenAI,
 * OpenRouter, Gemini's OpenAI endpoint, DeepSeek, Groq, Mistral, Ollama and LM Studio all answer.
 * Providers that don't support it just fail here, and the user adds models by hand instead.
 */
object ModelDiscovery {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Not chat models: skipped so the list isn't full of things that can't answer a message. */
    private val NOT_CHAT = listOf("embedding", "embed-", "text-embedding", "tts", "whisper", "transcribe", "imagen", "veo", "moderation", "dall-e", "-image", "aqa", "rerank")

    /** What a successful probe learned: the chat models and how long the round trip took (a connection test, for free). */
    data class Discovery(val models: List<DiscoveredModel>, val latencyMs: Long)

    suspend fun fetch(baseUrl: String, apiKey: String): Result<Discovery> = withContext(Dispatchers.IO) {
        runCatching {
            val started = System.currentTimeMillis()
            val url = GeminiCompat.normalizeBaseUrl(baseUrl.trim().trimEnd('/')) + "/models"
            val request = Request.Builder().url(url).apply {
                if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}")
            }.build()
            AiClient.probeClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        when (response.code) {
                            401, 403 -> "The provider rejected the key (HTTP ${response.code})."
                            404 -> "This provider doesn't list models (HTTP 404). Add models by hand."
                            else -> "HTTP ${response.code}: ${body.take(160)}"
                        }
                    )
                }
                Discovery(parse(body), (System.currentTimeMillis() - started).coerceAtLeast(1L))
            }
        }
    }

    /** Accepts {"data":[...]} (OpenAI-style), {"models":[...]} (Gemini-native) or a bare array. */
    fun parse(body: String): List<DiscoveredModel> {
        val root: JsonElement = json.parseToJsonElement(body)
        val array: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val raw = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: (obj["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val id = GeminiCompat.normalizeModelId(raw) // Gemini's endpoint answers "models/gemini-…"
            if (NOT_CHAT.any { id.lowercase().contains(it) }) return@mapNotNull null
            val label = ((obj["display_name"] ?: obj["displayName"] ?: obj["name"]) as? JsonPrimitive)?.contentOrNull
                ?.let { GeminiCompat.normalizeModelId(it) }.orEmpty().takeIf { it != id }.orEmpty()
            val pricing = obj["pricing"] as? JsonObject
            val free = id.endsWith(":free") ||
                (pricing != null && (pricing["prompt"] as? JsonPrimitive)?.contentOrNull == "0" && (pricing["completion"] as? JsonPrimitive)?.contentOrNull == "0")
            DiscoveredModel(id, label, free)
        }.distinctBy { it.id }.sortedWith(compareByDescending<DiscoveredModel> { it.isFree }.thenBy { it.id })
    }
}
