package dev.graft.app.ai.data

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Native OpenAI Responses API transport. It deliberately adapts Responses SSE events into the
 * app's existing ChatResponseChunk stream so AgentRunner and every non-OpenAI provider remain
 * unchanged. Conversation state is chained with previous_response_id inside one AgentRunner run;
 * saved chat history is replayed on the next run.
 */
internal class OpenAiResponsesClient(private val config: ProviderConfig) {
    private val baseUrl = GeminiCompat.normalizeBaseUrl(config.baseUrl.trim().trimEnd('/'))
    private var previousResponseId: String? = null
    private var previousMessageCount = 0
    private val activeSources = mutableSetOf<EventSource>()

    fun stream(request: ChatRequest): Flow<String> = callbackFlow {
        val body = buildRequestBody(request)
            .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val builder = Request.Builder()
            .url("$baseUrl/responses")
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .post(body)
        val source = EventSources.createFactory(client).newEventSource(
            builder.build(),
            object : EventSourceListener() {
                private val calls = mutableMapOf<Int, CallState>()
                private var responseId: String? = null
                private var completed = false

                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    if (data.isBlank() || data == "[DONE]") return
                    try {
                        val event = JSONObject(data)
                        val eventType = type?.takeIf { it.isNotBlank() } ?: event.optString("type")
                        when (eventType) {
                            "response.output_text.delta" -> emitChunk(content = event.optString("delta"))
                            "response.reasoning_text.delta", "response.reasoning_summary_text.delta" ->
                                emitChunk(reasoning = event.optString("delta"))
                            "response.output_item.added" -> {
                                val index = event.optInt("output_index", -1)
                                val item = event.optJSONObject("item")
                                if (index >= 0 && item?.optString("type") == "function_call") {
                                    val state = calls.getOrPut(index) { CallState() }
                                    state.id = item.optString("call_id").takeIf { it.isNotBlank() } ?: state.id
                                    state.name = item.optString("name").takeIf { it.isNotBlank() } ?: state.name
                                    emitTool(index, state, "")
                                }
                            }
                            "response.function_call_arguments.delta" -> {
                                val index = event.optInt("output_index", -1)
                                val delta = event.optString("delta")
                                if (index >= 0 && delta.isNotEmpty()) {
                                    val state = calls.getOrPut(index) { CallState() }
                                    state.arguments.append(delta)
                                    emitTool(index, state, delta)
                                }
                            }
                            "response.output_item.done" -> {
                                val index = event.optInt("output_index", -1)
                                val item = event.optJSONObject("item")
                                if (index >= 0 && item?.optString("type") == "function_call") {
                                    val state = calls.getOrPut(index) { CallState() }
                                    state.id = item.optString("call_id").takeIf { it.isNotBlank() } ?: state.id
                                    state.name = item.optString("name").takeIf { it.isNotBlank() } ?: state.name
                                    val finalArgs = item.optString("arguments")
                                    if (state.arguments.isEmpty() && finalArgs.isNotEmpty()) {
                                        state.arguments.append(finalArgs)
                                        emitTool(index, state, finalArgs)
                                    }
                                }
                            }
                            "response.completed" -> {
                                val response = event.optJSONObject("response")
                                responseId = response?.optString("id")?.takeIf { it.isNotBlank() }
                                completed = true
                                val reason = if (calls.isEmpty()) "stop" else "tool_calls"
                                emitFinish(reason)
                                responseId?.let {
                                    synchronized(this@OpenAiResponsesClient) {
                                        previousResponseId = it
                                        previousMessageCount = request.messages.size
                                    }
                                }
                                close()
                            }
                            "response.incomplete" -> {
                                val response = event.optJSONObject("response")
                                responseId = response?.optString("id")?.takeIf { it.isNotBlank() }
                                val reason = response?.optJSONObject("incomplete_details")?.optString("reason")
                                completed = true
                                emitFinish(if (reason == "max_output_tokens") "length" else "stop")
                                close()
                            }
                            "response.failed", "error" -> {
                                val message = event.optJSONObject("response")?.optJSONObject("error")?.optString("message")
                                    ?: event.optJSONObject("error")?.optString("message")
                                    ?: event.optString("message", "OpenAI Responses API request failed.")
                                close(ProviderException(message, isTransient(message)))
                            }
                        }
                    } catch (e: Exception) {
                        close(ProviderException("Could not parse OpenAI Responses event: ${e.message}", false, e))
                    }
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    val code = response?.code
                    val bodyText = runCatching { response?.body?.string() }.getOrNull().orEmpty()
                    val detail = runCatching { JSONObject(bodyText).optJSONObject("error")?.optString("message") }.getOrNull().orEmpty()
                    val message = when (code) {
                        401, 403 -> "OpenAI rejected the API key (HTTP $code). Check the key and API project billing."
                        429 -> "OpenAI rate limit or quota exceeded${detail.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()}"
                        null -> "OpenAI connection failed: ${t?.message ?: "network unavailable"}"
                        else -> "OpenAI API error HTTP $code${detail.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()}"
                    }
                    close(ProviderException(message, code == null || code == 408 || code == 409 || code == 425 || code == 429 || (code != null && code >= 500), t))
                }

                override fun onClosed(eventSource: EventSource) {
                    if (!completed) close(ProviderException("OpenAI ended the response stream before completion.", true))
                }

                private fun emitChunk(content: String? = null, reasoning: String? = null) {
                    val delta = JSONObject().apply {
                        content?.let { put("content", it) }
                        reasoning?.let { put("reasoning_content", it) }
                    }
                    emitRaw(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", delta))).toString())
                }

                private fun emitTool(index: Int, state: CallState, argumentsDelta: String) {
                    val function = JSONObject().apply {
                        if (state.name.isNotBlank()) put("name", state.name)
                        if (argumentsDelta.isNotEmpty()) put("arguments", argumentsDelta)
                    }
                    val call = JSONObject().apply {
                        put("index", index)
                        if (state.id.isNotBlank()) put("id", state.id)
                        put("type", "function")
                        put("function", function)
                    }
                    emitRaw(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(call))))).toString())
                }

                private fun emitFinish(reason: String) {
                    emitRaw(JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", reason).put("delta", JSONObject()))).toString())
                }

                private fun emitRaw(raw: String) {
                    trySend(raw)
                }
            }
        )
        synchronized(activeSources) { activeSources += source }
        awaitClose {
            synchronized(activeSources) { activeSources -= source }
            source.cancel()
        }
    }

    private fun buildRequestBody(request: ChatRequest): JSONObject {
        val system = request.messages.filter { it.role == "system" || it.role == "developer" }
            .mapNotNull { it.content?.takeIf { content -> content.isNotBlank() } }.joinToString("\n\n")
        val body = JSONObject()
            .put("model", request.model)
            .put("stream", true)
            // We chain response IDs only during this in-memory agent run. The next run replays saved chat history.
            .put("store", true)
            .put("max_output_tokens", request.maxTokens)
        if (system.isNotBlank()) body.put("instructions", system)
        if (request.reasoningEffort != null) {
            body.put("reasoning", JSONObject().put("effort", request.reasoningEffort))
        } else if (!dev.graft.app.ai.data.core.ReasoningPolicy.isOpenAiReasoning(config.baseUrl, request.model)) {
            // Reasoning models do not accept the standard temperature parameter.
            body.put("temperature", request.temperature)
        }
        if (!request.tools.isNullOrEmpty()) {
            body.put("tools", JSONArray().apply {
                request.tools.forEach { tool ->
                    put(JSONObject()
                        .put("type", "function")
                        .put("name", tool.function.name)
                        .put("description", tool.function.description)
                        .put("parameters", JSONObject(tool.function.parameters.toString()))
                        .put("strict", false))
                }
            })
        }

        val priorId: String?
        val fromIndex: Int
        synchronized(this) {
            priorId = previousResponseId
            fromIndex = if (priorId == null) 0 else previousMessageCount.coerceAtMost(request.messages.size)
        }
        if (priorId != null) body.put("previous_response_id", priorId)

        // With previous_response_id, the model already knows its preceding assistant output/tool calls.
        // Send only new user messages and tool outputs; replaying assistant messages would duplicate them.
        val deltaMessages = request.messages.drop(fromIndex)
        val selected = if (priorId == null) deltaMessages else deltaMessages.filter { it.role == "user" || it.role == "tool" }
        body.put("input", messagesToResponsesInput(selected))
        return body
    }

    private fun messagesToResponsesInput(messages: List<ChatMessage>): JSONArray = JSONArray().apply {
        messages.forEach { message ->
            when (message.role) {
                "system", "developer" -> Unit // carried in top-level instructions
                "tool" -> {
                    val callId = message.toolCallId.orEmpty()
                    if (callId.isNotBlank()) put(JSONObject()
                        .put("type", "function_call_output")
                        .put("call_id", callId)
                        .put("output", message.content.orEmpty()))
                }
                "assistant" -> {
                    message.content?.takeIf { it.isNotBlank() }?.let {
                        put(JSONObject().put("role", "assistant").put("content", it))
                    }
                    message.toolCalls.orEmpty().forEach { call ->
                        put(JSONObject()
                            .put("type", "function_call")
                            .put("call_id", call.id)
                            .put("name", call.function.name)
                            .put("arguments", call.function.arguments))
                    }
                }
                else -> message.content?.let {
                    put(JSONObject().put("role", "user").put("content", it))
                }
            }
        }
    }

    fun close() {
        val sources = synchronized(activeSources) { activeSources.toList().also { activeSources.clear() } }
        sources.forEach { source -> Thread { runCatching { source.cancel() } }.start() }
    }

    private fun isTransient(message: String): Boolean {
        val text = message.lowercase()
        return listOf("rate", "quota", "overload", "timeout", "temporar", "unavailable", "capacity", "try again").any { it in text }
    }

    private data class CallState(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())

    companion object {
        private val client = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequests = 24; maxRequestsPerHost = 8 })
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
