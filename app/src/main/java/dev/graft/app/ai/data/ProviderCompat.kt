package dev.graft.app.ai.data

/**
 * Makes the stored conversation safe to send to WHICHEVER model is selected now, so switching
 * models mid-chat (or recovering from an interrupted request) never invalidates the history:
 *
 *  - repair: every assistant tool call gets exactly one tool result straight after it. A request
 *    that was stopped or dropped mid-tool leaves a call with no result, which every provider
 *    rejects with a 400; stray results with no call are rejected too;
 *  - Gemini: signatures are echoed back untouched, old history gets Google's skip marker;
 *  - everyone else: Gemini-only `extra_content` is removed so strict providers don't reject it.
 * The stored history is never modified; this only shapes what is sent.
 */
object ProviderCompat {

    /** Roughly 60k tokens. Agent runs that read dozens of files would otherwise overflow smaller models. */
    private const val MAX_CONTEXT_CHARS = 240_000
    private const val KEEP_RECENT_MESSAGES = 10
    private val lenient = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }

    fun prepare(messages: List<ChatMessage>, baseUrl: String): List<ChatMessage> {
        val repaired = trimContext(repair(messages))
        if (GeminiCompat.isGemini(baseUrl)) return GeminiCompat.prepareMessages(repaired, baseUrl)
        return repaired.map { m ->
            val hasExtra = m.extraContent != null || m.toolCalls?.any { it.extraContent != null } == true
            if (!hasExtra) m else m.copy(extraContent = null, toolCalls = m.toolCalls?.map { it.copy(extraContent = null) })
        }
    }

    private fun size(m: ChatMessage): Int = (m.content?.length ?: 0) + (m.toolCalls?.sumOf { it.function.arguments.length } ?: 0)

    /**
     * Keeps a long agent run inside the model's context window by shrinking the BULK of old messages:
     * earlier file reads and the full contents of earlier file writes. The recent messages and every
     * message's role, order and tool-call pairing stay exactly as they were, so nothing becomes invalid.
     * The model is told what was trimmed and can simply read the file again.
     */
    fun trimContext(messages: List<ChatMessage>): List<ChatMessage> {
        var total = messages.sumOf { size(it) }
        if (total <= MAX_CONTEXT_CHARS) return messages
        val out = messages.toMutableList()
        val limit = (out.size - KEEP_RECENT_MESSAGES).coerceAtLeast(1) // never touch the system prompt or the tail
        for (i in 1 until limit) {
            if (total <= MAX_CONTEXT_CHARS) break
            val m = out[i]
            val before = size(m)
            val shrunk = when {
                m.role == "tool" && (m.content?.length ?: 0) > 600 ->
                    m.copy(content = "[Earlier output trimmed to save context (${m.content?.length} characters). Read the file again if you need it.]")
                m.role == "assistant" && m.toolCalls.orEmpty().any { it.function.arguments.length > 1500 } ->
                    m.copy(toolCalls = m.toolCalls.orEmpty().map { call ->
                        if (call.function.arguments.length <= 1500) call
                        else call.copy(function = call.function.copy(arguments = trimArguments(call.function.arguments)))
                    })
                else -> null
            } ?: continue
            out[i] = shrunk
            total -= before - size(shrunk)
        }
        return out
    }

    /** Keeps the arguments valid JSON, replacing only the big "content" string. */
    private fun trimArguments(arguments: String): String = runCatching {
        val obj = lenient.parseToJsonElement(arguments) as kotlinx.serialization.json.JsonObject
        val replaced = obj.toMutableMap()
        for (key in listOf("content", "text")) {
            val v = obj[key] as? kotlinx.serialization.json.JsonPrimitive
            if (v != null && v.isString && v.content.length > 400) {
                replaced[key] = kotlinx.serialization.json.JsonPrimitive("[trimmed earlier file content, ${v.content.length} characters]")
            }
        }
        kotlinx.serialization.json.JsonObject(replaced).toString()
    }.getOrDefault("{}")

    fun repair(messages: List<ChatMessage>): List<ChatMessage> {
        val out = ArrayList<ChatMessage>(messages.size)
        var i = 0
        while (i < messages.size) {
            val m = messages[i]
            val calls = m.toolCalls
            if (m.role == "assistant" && !calls.isNullOrEmpty()) {
                val results = HashMap<String, ChatMessage>()
                var j = i + 1
                while (j < messages.size && messages[j].role == "tool") {
                    messages[j].toolCallId?.let { results[it] = messages[j] }
                    j++
                }
                out += m
                for (call in calls) {
                    out += results[call.id] ?: ChatMessage(
                        role = "tool", toolCallId = call.id, name = call.function.name,
                        content = "Interrupted before this tool finished, so there is no result."
                    )
                }
                i = j
            } else if (m.role == "tool") {
                i++ // a result whose call is gone
            } else {
                out += m
                i++
            }
        }
        return out
    }
}

/**
 * Splits reasoning out of the visible reply for models that inline it as <think>…</think>.
 * Tags can arrive split across stream chunks, so a possible partial tag is held back.
 */
class ThinkFilter {
    class Out(val visible: String, val thought: String)

    private var inThink = false
    private val pending = StringBuilder()

    fun feed(token: String): Out {
        pending.append(token)
        val visible = StringBuilder()
        val thought = StringBuilder()
        while (true) {
            val tag = if (inThink) "</think>" else "<think>"
            val idx = pending.indexOf(tag)
            if (idx >= 0) {
                (if (inThink) thought else visible).append(pending, 0, idx)
                pending.delete(0, idx + tag.length)
                inThink = !inThink
                continue
            }
            var keep = 0
            for (k in minOf(tag.length - 1, pending.length) downTo 1) {
                if (pending.substring(pending.length - k) == tag.substring(0, k)) { keep = k; break }
            }
            val emit = pending.length - keep
            (if (inThink) thought else visible).append(pending, 0, emit)
            pending.delete(0, emit)
            break
        }
        return Out(visible.toString(), thought.toString())
    }

    fun flush(): Out {
        val rest = pending.toString()
        pending.setLength(0)
        return if (inThink) Out("", rest) else Out(rest, "")
    }
}
