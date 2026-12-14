package dev.graft.app.ai.data

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * A failure from the provider, with a human-readable [message] and whether trying again is
 * likely to help ([transient]): dropped connections, rate limits and 5xx are; a bad key is not.
 */
class ProviderException(message: String, val transient: Boolean, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/**
 * Provider transport facade. The official OpenAI host uses the native Responses API adapter;
 * all other OpenAI-compatible providers continue using `/chat/completions`. The public stream
 * shape stays ChatResponseChunk so the existing agent and UI remain provider-agnostic.
 */
class AiClient(private val config: ProviderConfig) {

    private val normalizedBaseUrl = GeminiCompat.normalizeBaseUrl(config.baseUrl.trim().trimEnd('/'))

    /** Marks this instance's calls so close() can cancel just them while the connection pool stays shared. */
    private val instanceTag = "aiclient_${UUID.randomUUID()}"
    private val client get() = sharedClient
    /** Native Responses transport is used only for the official OpenAI API host. Other providers
     * keep the existing OpenAI-compatible Chat Completions transport unchanged. */
    private val responsesClient = if (isOfficialOpenAiHost(normalizedBaseUrl)) OpenAiResponsesClient(config) else null

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    /** Raw SSE `data:` payload lines, one per emission, terminated by [DONE] or close(). */
    fun streamChatCompletion(request: ChatRequest): Flow<String> {
        responsesClient?.let { return it.stream(request) }
        return callbackFlow {
            val body = json.encodeToString(request)
                .toRequestBody("application/json; charset=utf-8".toMediaType())

            val builder = Request.Builder()
                .url("$normalizedBaseUrl/chat/completions")
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .tag(instanceTag)
                .post(body)

            if (config.apiKey.isNotBlank()) {
                builder.header("Authorization", "Bearer ${config.apiKey}")
            }

            val eventSource = EventSources.createFactory(client).newEventSource(
                builder.build(),
                object : EventSourceListener() {
                    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                        if (data == "[DONE]") {
                            close()
                        } else if (data.isNotBlank()) {
                            // Some gateways (OpenRouter's free models especially) report failures as a
                            // normal-looking event: {"error":{...}} with no "choices".
                            if (data.contains("\"error\"") && !data.contains("\"choices\"")) {
                                val reason = extractErrorMessage(data)
                                close(ProviderException("The provider reported an error: ${reason.ifBlank { data.take(200) }}", looksTransient(reason)))
                            } else {
                                trySend(data)
                            }
                        }
                    }

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        val code = response?.code
                        val bodyText = runCatching { response?.body?.string() }.getOrNull().orEmpty()
                        val reason = extractErrorMessage(bodyText)
                        val transient = when {
                            code == null -> true // couldn't connect / dropped
                            code in 200..299 -> true // stream died after a successful start, or a non-stream body
                            code == 408 || code == 409 || code == 425 || code == 429 || code >= 500 -> true
                            else -> false
                        }
                        val message = when {
                            code == 401 || code == 403 -> "Provider rejected the request (HTTP $code) — check your API key."
                            // HTTP 200 is not an error. It means the server accepted the request and then the
                            // response broke off or wasn't a stream, so show the real cause instead of "error 200".
                            code != null && code in 200..299 ->
                                if (reason.isNotBlank()) "The provider returned an error instead of a reply: $reason"
                                else "The connection dropped while the model was replying${t?.message?.let { " ($it)" }.orEmpty()}."
                            code != null -> "Provider error $code${if (reason.isNotBlank()) ": $reason" else if (bodyText.isNotBlank()) ": ${bodyText.take(300)}" else ""}"
                            t != null -> "Connection failed: ${t.message ?: t::class.simpleName}"
                            else -> "Unknown network error."
                        }
                        close(ProviderException(message, transient, t))
                    }

                    override fun onClosed(eventSource: EventSource) { close() }
                }
            )

            awaitClose {
                // Cancelling a still-active streaming call can force a real, blocking socket
                // close — same class of bug as close() below, and the more likely trigger of the
                // two: this runs at the end of EVERY stream (not just final cleanup), and a
                // longer-running response (e.g. a large code block) leaves a wider window where
                // the connection is still genuinely live when this fires. Dispatch it off Main.
                Thread { runCatching { eventSource.cancel() } }.start()
            }
        }
    }

    /** Pulls the human message out of an OpenAI-style {"error":{"message":"..."}} body, if there is one. */
    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return Regex("\"message\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(body)?.groupValues?.get(1)
            ?.replace("\\n", " ")?.replace("\\\"", "\"")?.take(300).orEmpty()
    }

    private fun looksTransient(reason: String): Boolean {
        val r = reason.lowercase()
        return listOf("rate", "overload", "timeout", "timed out", "temporar", "unavailable", "capacity", "try again", "busy", "upstream").any { it in r }
    }

    /**
     * Cancels only the calls this instance started. The pool is shared and keeps its warm connections, so
     * the next request in an agent run doesn't pay a new TLS handshake. Cancelling can touch the network,
     * which Android forbids on the main thread, so it runs on a throwaway thread and is safe to call from
     * anywhere, including a cancelled coroutine's `finally`.
     */
    fun close() {
        responsesClient?.close()
        Thread {
            runCatching {
                for (call in client.dispatcher.queuedCalls()) if (call.request().tag() == instanceTag) call.cancel()
                for (call in client.dispatcher.runningCalls()) if (call.request().tag() == instanceTag) call.cancel()
            }
        }.start()
    }

    private fun isOfficialOpenAiHost(url: String): Boolean = runCatching {
        java.net.URI(url).host.equals("api.openai.com", ignoreCase = true)
    }.getOrDefault(false)

    companion object {
        /** One keep-alive pool for the whole app. HTTP/2 pings keep silent "thinking" phases from being dropped. */
        private val sharedClient: OkHttpClient = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = 12 })
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // streaming: no read timeout
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        /** Short-timeout variant for probes (model list, connection test) that must not hang the UI. */
        val probeClient: OkHttpClient by lazy {
            sharedClient.newBuilder().readTimeout(20, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
        }
    }
}
