package dev.graft.app.ai.agent

import dev.graft.app.ai.data.AgentMode
import dev.graft.app.ai.data.AiClient
import dev.graft.app.ai.data.AppSettings
import dev.graft.app.ai.data.CapabilityFlags
import dev.graft.app.ai.data.ChatMessage
import dev.graft.app.ai.data.ChatRequest
import dev.graft.app.ai.data.ChatResponseChunk
import dev.graft.app.ai.data.FileNode
import dev.graft.app.ai.data.FunctionCall
import dev.graft.app.ai.data.PartialJson
import dev.graft.app.ai.data.ProviderCompat
import dev.graft.app.ai.data.ProviderException
import dev.graft.app.ai.data.ProviderProfile
import dev.graft.app.ai.data.ThinkFilter
import dev.graft.app.ai.data.Tool
import dev.graft.app.ai.data.ToolCall
import dev.graft.app.ai.data.ToolChip
import dev.graft.app.ai.data.ToolRegistry
import dev.graft.app.ai.data.ToolStatus
import dev.graft.app.ai.data.UiChatMessage
import dev.graft.app.ai.data.core.Checkpoint
import dev.graft.app.ai.data.core.Heuristics
import dev.graft.app.ai.data.core.LineDiff
import dev.graft.app.ai.data.core.ReasoningPolicy
import dev.graft.app.ai.data.workspace.WorkspaceEngine
import dev.graft.app.ai.data.workspace.WorkspaceOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject

/** A safety ceiling against a genuinely stuck loop, not a budget for normal work. */
const val MAX_AGENT_ROUNDS = 30

/** How many times one model request is attempted when the connection drops or the provider hiccups. */
private const val MAX_STREAM_ATTEMPTS = 3
private const val MAX_NUDGES_PER_RUN = 2
private const val MAX_LENGTH_CONTINUES = 2

/** Text/code reaches the screen at most this often. Recomposing the chat on every token drops frames on long replies. */
private const val PUBLISH_INTERVAL_MS = 40L

/**
 * Everything the loop needs from "its" conversation, so ONE loop serves both the Chat tab and the
 * Organizer's AI reorganize mode with identical streaming, retry, tool-calling, history-repair and
 * Gemini-signature handling. Only where messages live and what the tools may touch differs.
 */
class AgentChannel(
    val apiMessages: () -> MutableList<ChatMessage>,
    val append: (UiChatMessage) -> Unit,
    val update: (String, (UiChatMessage) -> UiChatMessage) -> Unit,
    val mapAll: ((UiChatMessage) -> UiChatMessage) -> Unit,
    val tools: () -> List<Tool>,
    val mode: () -> AgentMode,
    val status: (String) -> Unit,
    val running: (Boolean) -> Unit,
    val error: (String) -> Unit,
    val knownPaths: () -> Set<String>,
    val afterTools: () -> Unit,
    val onWrote: () -> Unit,
    val allowNudge: () -> Boolean,
    val progress: (step: Int, filesTouched: Int) -> Unit,
    val context: (chars: Int) -> Unit,
    val onFinished: (Outcome) -> Unit
) {
    /** Bumped per run so a stopped run can't clobber the state of the run that replaced it. */
    var generation = 0

    /** Set once the user approves a plan; in PLAN mode no change may run before that. */
    @Volatile var planApproved = false
}

class Outcome(val rounds: Int, val filesTouched: Int, val elapsedMs: Long, val hitLimit: Boolean, val failed: Boolean, val firstMessageId: String?)

private class PendingCall {
    var id = ""
    var name = ""
    val arguments = StringBuilder()
    var extraContent: JsonObject? = null
}

class AgentRunner(
    private val engine: WorkspaceEngine,
    private val settings: () -> AppSettings,
    /** The model the user has selected right now; read every round so switching mid-task takes effect. */
    private val liveProfile: () -> ProviderProfile?,
    /** Suspends until the user answers an ask_user / propose_plan card. */
    private val awaitAnswer: suspend () -> String,
    private val notify: suspend (String) -> Unit
) {
    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun run(initial: ProviderProfile, ch: AgentChannel, checkpoint: Checkpoint?): Outcome {
        val cfg = settings()
        var profile = initial
        var client = AiClient(profile.toConfig())
        val generation = ++ch.generation
        val runIds = LinkedHashSet<String>()
        val startedAt = System.currentTimeMillis()
        var stopped = false
        var failed = false
        var hitLimit = false
        var files = 0
        var rounds = 0
        ch.running(true)
        ch.status("Thinking…")

        try {
            var ranTools = false
            var nudges = 0
            var lengthContinues = 0
            var dropReasoning = false // set if the provider rejects the thinking level; stays off for the rest of the run
            while (rounds < MAX_AGENT_ROUNDS) {
                rounds++
                ch.progress(rounds, files)
                // The user may have picked another model since the last round. Take it from here on without
                // touching the conversation: that is what makes switching models in the middle of a task safe.
                liveProfile()?.let { live ->
                    if (live.id != profile.id || live.model != profile.model || live.apiKey != profile.apiKey) {
                        client.close(); profile = live; client = AiClient(live.toConfig())
                    }
                }
                val offered: List<Tool> = ch.tools()
                val offeredNames = offered.map { it.function.name }.toSet()

                val assistant = UiChatMessage(role = "assistant", isStreaming = true, modelLabel = profile.model)
                runIds += assistant.id
                ch.append(assistant)

                val text = StringBuilder()
                val reasoning = StringBuilder()
                var think = ThinkFilter()
                var messageExtra: JsonObject? = null
                var finishReason: String? = null
                val calls = linkedMapOf<Int, PendingCall>()
                val indexRemap = mutableMapOf<Int, Int>()
                var streamError: String? = null
                val knownPaths = ch.knownPaths()
                var lastPublish = 0L

                fun publishText() {
                    ch.update(assistant.id) { it.copy(text = text.toString(), reasoning = reasoning.toString()) }
                }

                // Rebuilds the chips from the arguments streamed so far. For write_file/patch_file this is what carries
                // the code being written, so the UI can show it live. Rebuilt from `calls` (keyed by the stream's own
                // index) every time, because a call's name can arrive blank in its first chunk and fill in later.
                fun publishChips(streamActive: Boolean) {
                    val ordered = calls.entries.sortedBy { it.key }
                    if (ordered.isEmpty()) return
                    val lastKey = ordered.last().key
                    val live = ordered.map { (key, c) ->
                        val args = c.arguments.toString()
                        val name = c.name.ifBlank { "unknown_tool" }
                        val path = PartialJson.string(args, "path") ?: PartialJson.string(args, "archiveName") ?: PartialJson.string(args, "from") ?: PartialJson.string(args, "command") ?: PartialJson.string(args, "number")?.let { "#$it" } ?: PartialJson.string(args, "tag") ?: PartialJson.string(args, "title") ?: PartialJson.string(args, "workflow")
                        val complete = Heuristics.argumentsComplete(args)
                        ToolChip(
                            toolName = name, path = path, status = ToolStatus.RUNNING, callKey = key,
                            content = when (name) {
                                ToolRegistry.WRITE_FILE -> PartialJson.string(args, "content")
                                ToolRegistry.PATCH_FILE -> PartialJson.string(args, "replace")
                                ToolRegistry.ASK_USER -> PartialJson.string(args, "question")
                                ToolRegistry.PROPOSE_PLAN -> PartialJson.string(args, "summary")
                                ToolRegistry.MOVE_FILE -> PartialJson.string(args, "to")
                                ToolRegistry.SEARCH_FILES -> PartialJson.string(args, "query")
                                else -> null
                            },
                            before = if (name == ToolRegistry.PATCH_FILE) PartialJson.string(args, "search") else null,
                            isNewFile = if (name == ToolRegistry.WRITE_FILE && path != null) path !in knownPaths else null,
                            isStreaming = streamActive && key == lastKey && !complete,
                            options = when {
                                streamActive && key == lastKey && !complete -> emptyList()
                                name == ToolRegistry.ASK_USER -> parseStrings(args, "options", 4)
                                name == ToolRegistry.PROPOSE_PLAN -> parseStrings(args, "steps", 40)
                                else -> emptyList()
                            }
                        )
                    }
                    ch.update(assistant.id) { it.copy(toolChips = live) }
                }

                var request = ChatRequest(
                    model = profile.model,
                    messages = ProviderCompat.prepare(ch.apiMessages().toList(), profile.baseUrl),
                    tools = offered,
                    stream = true,
                    temperature = cfg.temperature.toDouble(),
                    maxTokens = cfg.maxOutputTokens,
                    reasoningEffort = if (dropReasoning) null else ReasoningPolicy.effort(profile.baseUrl, profile.model, cfg.thinkingLevel)
                )

                // One model request, retried when the connection drops or the provider hiccups. Nothing has been
                // executed yet at this point, so starting the request over is always safe.
                var attempt = 0
                while (true) {
                    attempt++
                    var failure: Throwable? = null
                    try {
                        client.streamChatCompletion(request).collect { raw ->
                            val chunk = lenient.decodeFromString(ChatResponseChunk.serializer(), raw)
                            val choice = chunk.choices.firstOrNull() ?: return@collect
                            choice.finishReason?.takeIf { it.isNotBlank() }?.let { finishReason = it }
                            val delta = choice.delta
                            var textChanged = false
                            delta.content?.let { token ->
                                val o = think.feed(token) // models that inline <think>…</think> are routed to the reasoning pane
                                if (o.visible.isNotEmpty()) text.append(o.visible)
                                if (o.thought.isNotEmpty()) reasoning.append(o.thought)
                                textChanged = true
                            }
                            (delta.reasoningContent ?: delta.reasoning)?.takeIf { it.isNotEmpty() }?.let { r ->
                                reasoning.append(r) // shown, never resent to the model
                                textChanged = true
                            }
                            delta.extraContent?.let { messageExtra = it }
                            delta.toolCalls?.forEach { part ->
                                // Some OpenAI-compatible servers (Gemini's among them) reuse index 0 for every parallel call,
                                // telling them apart only by id. A different non-blank id on a used index is a NEW call.
                                var key = indexRemap[part.index] ?: part.index
                                val existing = calls[key]
                                if (existing != null && !part.id.isNullOrBlank() && existing.id.isNotBlank() && existing.id != part.id) {
                                    key = (calls.keys.maxOrNull() ?: -1) + 1
                                    indexRemap[part.index] = key
                                }
                                val holder = calls.getOrPut(key) { PendingCall() }
                                // Only ever accept a non-blank id/name: some servers send continuation chunks with an EXPLICIT
                                // empty string, which would wipe the value captured from the first chunk.
                                part.id?.takeIf { it.isNotBlank() }?.let { holder.id = it }
                                part.function?.name?.takeIf { it.isNotBlank() }?.let { holder.name = it }
                                part.function?.arguments?.let { holder.arguments.append(it) }
                                // Gemini 3+/4 thought_signature: keep it verbatim, or the next request is a 400.
                                part.extraContent?.let { holder.extraContent = it }
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastPublish >= PUBLISH_INTERVAL_MS) {
                                lastPublish = now
                                if (textChanged) publishText()
                                if (!delta.toolCalls.isNullOrEmpty()) { publishChips(true); ch.status("Running…") }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e // stopping the job must actually stop it, not surface as a stream error
                    } catch (e: Exception) {
                        failure = e
                    }
                    if (failure == null) break
                    // "Thinking level X is not supported for this model": models disagree on the accepted levels, so
                    // drop the parameter and let the provider use its own default. Not the user's problem to solve.
                    val low = failure.message.orEmpty().lowercase()
                    if (request.reasoningEffort != null && ("thinking level" in low || "thinking_level" in low || "reasoning_effort" in low || "reasoning effort" in low)) {
                        dropReasoning = true
                        request = request.copy(reasoningEffort = null)
                        text.clear(); calls.clear(); indexRemap.clear(); reasoning.setLength(0); think = ThinkFilter(); messageExtra = null; finishReason = null
                        ch.update(assistant.id) { it.copy(text = "", reasoning = "", toolChips = emptyList(), notice = null) }
                        attempt--
                        continue
                    }
                    val canRetry = (failure as? ProviderException)?.transient == true && attempt < MAX_STREAM_ATTEMPTS
                    if (!canRetry) { streamError = failure.message ?: "Connection error."; break }
                    // Start over cleanly: drop whatever partial text/calls arrived, tell the user, wait a beat.
                    text.clear(); calls.clear(); indexRemap.clear(); reasoning.setLength(0); think = ThinkFilter(); messageExtra = null; finishReason = null
                    ch.update(assistant.id) {
                        it.copy(text = "", reasoning = "", toolChips = emptyList(), notice = "Connection dropped, retrying ($attempt/${MAX_STREAM_ATTEMPTS - 1})…")
                    }
                    delay(1200L * attempt)
                }
                think.flush().let { tail ->
                    if (tail.visible.isNotEmpty()) text.append(tail.visible)
                    if (tail.thought.isNotEmpty()) reasoning.append(tail.thought)
                }
                publishText()
                publishChips(false) // final, complete content for every call
                ch.update(assistant.id) { it.copy(isStreaming = false, notice = null) }

                if (streamError != null) {
                    val message: String = streamError
                    ch.update(assistant.id) { it.copy(isError = true, errorMessage = message) }
                    ch.status("Error"); ch.error(message)
                    failed = true
                    break
                }

                // A blank id or name means the provider's streamed tool-call chunks were malformed (a real quirk of some
                // endpoints), NOT that no tool was called. A synthetic id/name keeps the call in the loop so it either
                // works or comes back as a clear "unsupported tool" error the model can see and recover from.
                val keyed = calls.entries.sortedBy { it.key }.mapIndexed { position, (index, c) ->
                    index to ToolCall(
                        id = c.id.ifBlank { "call_${rounds}_${index}_$position" },
                        type = "function",
                        function = FunctionCall(c.name.ifBlank { "unknown_tool" }, c.arguments.toString()),
                        extraContent = c.extraContent
                    )
                }
                val toolCalls = keyed.map { it.second }
                val reply = text.toString()
                ch.apiMessages().add(ChatMessage(role = "assistant", content = reply.ifBlank { null }, toolCalls = toolCalls.ifEmpty { null }, extraContent = messageExtra))
                ch.context(ch.apiMessages().sumOf { (it.content?.length ?: 0) + (it.toolCalls?.sumOf { c -> c.function.arguments.length } ?: 0) })

                if (toolCalls.isEmpty()) {
                    // The reply was cut off by the output limit: ask for the rest instead of leaving a sentence hanging.
                    if (finishReason == "length" && reply.isNotBlank() && lengthContinues < MAX_LENGTH_CONTINUES) {
                        lengthContinues++
                        ch.status("Continuing…")
                        ch.apiMessages().add(ChatMessage(role = "user", content = Heuristics.NUDGE_PREFIX + "Continue directly from where you stopped, without repeating earlier text."))
                        continue
                    }
                    // Said it would change files, then ended its turn: tell it (once or twice) to go ahead.
                    if (ranTools && nudges < MAX_NUDGES_PER_RUN && ch.allowNudge() && Heuristics.looksLikeUnfinishedWork(reply)) {
                        nudges++
                        ch.apiMessages().add(ChatMessage(role = "user", content = Heuristics.NUDGE_PREFIX + "Go ahead and make those changes now by calling the tools. Don't ask for confirmation or restate the plan."))
                        continue
                    }
                    ch.status("Idle")
                    break
                }
                ranTools = true

                var wrote = false
                for ((key, call) in keyed) {
                    val name = call.function.name
                    val args = call.function.arguments
                    val interactive = name == ToolRegistry.ASK_USER || name == ToolRegistry.PROPOSE_PLAN
                    var before: String? = null
                    var after: String? = null
                    var newPath: String? = null

                    val result: String = when {
                        name !in offeredNames -> "Error: the tool \"$name\" is not available right now" +
                            if (name in ToolRegistry.MUTATING && ch.mode() == AgentMode.ASK) " (read-only mode: tell the user to switch to Auto mode to make changes)." else "."
                        !Heuristics.argumentsComplete(args) ->
                            "Error: the arguments for $name were cut off" + (if (finishReason == "length") " by the output limit" else "") +
                                ", so nothing was done. Make the call smaller: split the file into several files, or use patch_file for edits."
                        name in ToolRegistry.MUTATING && ch.mode() == AgentMode.PLAN && !ch.planApproved ->
                            "Error: this chat is in plan mode and no plan has been approved yet. Call propose_plan first and wait for \"approved\"."
                        interactive -> {
                            ch.status("Waiting for your answer…")
                            val answer = awaitAnswer()
                            if (name == ToolRegistry.PROPOSE_PLAN && answer.trim().equals("approved", ignoreCase = true)) ch.planApproved = true
                            ch.status("Running…")
                            "The user answered: $answer"
                        }
                        else -> {
                            val prepared = prepare(name, args)
                            before = prepared.before
                            val out = execute(name, args, cfg.capabilities, checkpoint, prepared)
                            after = out.after
                            newPath = out.path
                            out.text
                        }
                    }
                    ch.apiMessages().add(ChatMessage(role = "tool", content = result, toolCallId = call.id, name = name))
                    val failedCall = result.startsWith("Error")
                    if (!failedCall && name in ToolRegistry.MUTATING) { wrote = true; files++ }
                    val detail = when {
                        failedCall -> result.removePrefix("Error:").trim().take(300)
                        name == ToolRegistry.WRITE_FILE -> LineDiff.stat(before, PartialJson.string(args, "content") ?: after.orEmpty())
                        name == ToolRegistry.PATCH_FILE -> LineDiff.stat(before, after.orEmpty())
                        name == ToolRegistry.ZIP_PROJECT -> result
                        interactive -> result.removePrefix("The user answered: ")
                        else -> null
                    }
                    ch.update(assistant.id) { msg ->
                        msg.copy(toolChips = msg.toolChips.map { chip ->
                            if (chip.callKey != key) chip else chip.copy(
                                status = if (failedCall) ToolStatus.ERROR else ToolStatus.DONE,
                                isStreaming = false,
                                detail = detail,
                                path = newPath ?: chip.path,
                                // For edits keep what is needed to show a real diff afterwards.
                                before = if (name == ToolRegistry.WRITE_FILE || name == ToolRegistry.PATCH_FILE) before else chip.before,
                                content = if (name == ToolRegistry.PATCH_FILE && !failedCall) after else chip.content
                            )
                        })
                    }
                    ch.progress(rounds, files)
                }
                ch.afterTools()
                if (wrote) ch.onWrote()
                ch.context(ch.apiMessages().sumOf { (it.content?.length ?: 0) + (it.toolCalls?.sumOf { c -> c.function.arguments.length } ?: 0) })

                if (rounds == MAX_AGENT_ROUNDS) {
                    hitLimit = true
                    ch.update(assistant.id) { it.copy(text = it.text + "\n\n_I've hit my step limit for this turn and stopped rather than keep going. Tell me what's still missing and I'll continue._") }
                    ch.status("Stopped: step limit reached")
                }
            }
        } catch (e: CancellationException) {
            stopped = true
            throw e
        } finally {
            client.close()
            // Nothing from this run may stay "streaming" or "running": a cancelled run used to leave a spinner
            // and a live code window on screen forever.
            settle(ch, runIds, stopped)
            // A newer run may already be going (stop, then immediately retry/send); don't clobber it.
            if (generation == ch.generation) {
                ch.running(false)
                ch.onFinished(Outcome(rounds, files, System.currentTimeMillis() - startedAt, hitLimit, failed, runIds.firstOrNull()))
            }
        }
        return Outcome(rounds, files, System.currentTimeMillis() - startedAt, hitLimit, failed, runIds.firstOrNull())
    }

    private fun settle(ch: AgentChannel, ids: Set<String>, stopped: Boolean) {
        if (ids.isEmpty()) return
        ch.mapAll { m ->
            if (m.id !in ids) m else {
                val hadActivity = m.isStreaming || m.toolChips.any { it.status == ToolStatus.RUNNING }
                m.copy(
                    isStreaming = false, notice = null,
                    isStopped = m.isStopped || (stopped && hadActivity),
                    toolChips = m.toolChips.map { c ->
                        if (c.status == ToolStatus.RUNNING) c.copy(status = ToolStatus.ERROR, isStreaming = false, detail = c.detail ?: if (stopped) "Stopped" else "Interrupted") else c
                    }
                )
            }
        }
    }

    private fun parseStrings(args: String, field: String, limit: Int): List<String> = runCatching {
        (lenient.parseToJsonElement(args) as? JsonObject)?.get(field)?.jsonArray
            ?.map { it.jsonPrimitive.content.trim() }?.filter { it.isNotEmpty() }?.take(limit).orEmpty()
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------------------------------ tools

    private class Prepared(val before: String?, val deletedContent: String?, val deletedIsDir: Boolean)
    private class Exec(val text: String, val after: String? = null, val path: String? = null)

    private fun JSONObject?.str(vararg keys: String): String {
        if (this == null) return ""
        for (k in keys) { val v = optString(k, ""); if (v.isNotEmpty()) return v }
        return ""
    }

    /** Captures what a change would overwrite or remove, so it can be journaled and diffed. */
    private suspend fun prepare(name: String, rawArgs: String): Prepared {
        val args = runCatching { JSONObject(rawArgs.ifBlank { "{}" }) }.getOrNull()
        val path = args.str("path")
        return when (name) {
            ToolRegistry.WRITE_FILE, ToolRegistry.PATCH_FILE ->
                Prepared(runCatching { if (path.isNotBlank() && engine.fileExists(path)) engine.readFile(path) else null }.getOrNull(), null, false)
            ToolRegistry.DELETE_FILE -> {
                val isDir = path.isNotBlank() && isDirectory(path)
                Prepared(null, if (isDir) null else runCatching { engine.readFile(path) }.getOrNull(), isDir)
            }
            else -> Prepared(null, null, false)
        }
    }

    private suspend fun isDirectory(path: String): Boolean {
        fun find(node: FileNode): FileNode? {
            for (c in node.children) {
                if (c.path == path) return c
                if (c.isDirectory && path.startsWith(c.path + "/")) find(c)?.let { return it }
            }
            return null
        }
        return runCatching { find(engine.fileTree())?.isDirectory == true }.getOrDefault(false)
    }

    private suspend fun execute(name: String, rawArgs: String, flags: CapabilityFlags, cp: Checkpoint?, prepared: Prepared): Exec {
        val args = runCatching { JSONObject(rawArgs.ifBlank { "{}" }) }.getOrNull()
        val denied = "Error: file access is disabled in the Settings capability toggles"
        return try {
            when (name) {
                in dev.graft.app.ai.GitHubTools.names -> Exec(dev.graft.app.ai.GitHubTools.run(name, args ?: org.json.JSONObject()))
                "git_command" -> Exec(dev.graft.app.ai.RepoBridge.runGit(args.str("command"), args.str("approved").equals("true", ignoreCase = true)))
                "build_errors" -> Exec(dev.graft.app.ai.RepoBridge.buildErrors?.invoke() ?: "Error: not available")
                ToolRegistry.LIST_FILES -> Exec(engine.listFilesAsText(args.str("path")))
                ToolRegistry.SEARCH_FILES -> Exec(WorkspaceOps.search(engine, args.str("query"), args.str("path")))
                ToolRegistry.READ_FILE -> {
                    if (!flags.fileReadWriteEnabled) return Exec(denied)
                    Exec(engine.readFile(args.str("path")))
                }
                ToolRegistry.WRITE_FILE -> {
                    if (!flags.fileReadWriteEnabled) return Exec(denied)
                    val path = args.str("path")
                    val content = args?.optString("content", "").orEmpty()
                    val r = engine.writeFile(path, content)
                    cp?.recordWrite(path, prepared.before)
                    Exec(r, after = content)
                }
                ToolRegistry.PATCH_FILE -> {
                    if (!flags.fileReadWriteEnabled) return Exec(denied)
                    val path = args.str("path")
                    val outcome = WorkspaceOps.patch(engine, path, args?.optString("search", "").orEmpty(), args?.optString("replace", "").orEmpty())
                    cp?.recordWrite(path, outcome.before)
                    Exec(outcome.message, after = outcome.after)
                }
                ToolRegistry.MOVE_FILE -> {
                    if (!flags.fileReadWriteEnabled) return Exec(denied)
                    val from = args.str("from", "fromPath", "source")
                    val to = args.str("to", "toPath", "destination")
                    if (from.isBlank() || to.isBlank()) return Exec("Error: both \"from\" and \"to\" are required")
                    val r = engine.moveFile(from, to)
                    cp?.recordMove(from, to)
                    Exec(r)
                }
                ToolRegistry.DELETE_FILE -> {
                    if (!flags.fileReadWriteEnabled) return Exec(denied)
                    val path = args.str("path")
                    if (path.isBlank()) return Exec("Error: path is required")
                    // Folders only if empty: the engine's deleteFile is recursive and must never be pointed at a folder.
                    val r = if (prepared.deletedIsDir) engine.deleteEmptyDirectory(path) else engine.deleteFile(path)
                    if (!prepared.deletedIsDir) cp?.recordDelete(path, prepared.deletedContent)
                    Exec(r)
                }
                ToolRegistry.ZIP_PROJECT -> {
                    if (!flags.zipEnabled) return Exec("Error: ZIP export is disabled in the Settings capability toggles")
                    val zip = engine.zipProject(args.str("archiveName").ifBlank { "workspace" })
                    onZip?.invoke(zip.absolutePath)
                    Exec("Archive created at ${zip.name} (${zip.length()} bytes)")
                }
                else -> Exec("Error: unsupported tool $name")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Exec("Error executing $name: ${e.message}")
        }
    }

    /** Called with the path of a freshly built ZIP so the UI can offer to share it. */
    var onZip: ((String) -> Unit)? = null
}
