package dev.graft.app.ai.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.util.UUID

// ---------- OpenAI-compatible wire format ----------

@Serializable
data class ChatMessage(
    val role: String,
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    val name: String? = null,
    /** Provider metadata for the whole message (Gemini thought signatures), echoed back verbatim. */
    @SerialName("extra_content") val extraContent: JsonObject? = null
)

@Serializable
data class ToolCall(
    val id: String,
    val type: String = "function",
    val function: FunctionCall,
    /** Provider-specific payload that must be echoed back verbatim (Gemini's thought_signature). */
    @SerialName("extra_content") val extraContent: JsonObject? = null
)

@Serializable
data class FunctionCall(val name: String, val arguments: String)

@Serializable
data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val tools: List<Tool>? = null,
    @SerialName("tool_choice") val toolChoice: String? = if (tools.isNullOrEmpty()) null else "auto",
    val stream: Boolean = true,
    val temperature: Double = 0.2,
    @SerialName("max_tokens") val maxTokens: Int = 8192,
    /** Gemini 3+/4+ thinking level (see GeminiCompat); null for every other provider. */
    @SerialName("reasoning_effort") val reasoningEffort: String? = null
)

@Serializable
data class Tool(val type: String = "function", val function: FunctionDescription)

@Serializable
data class FunctionDescription(val name: String, val description: String, val parameters: JsonObject)

@Serializable
data class ChatResponseChunk(val id: String? = null, val choices: List<ChunkChoice> = emptyList())

@Serializable
data class ChunkChoice(
    val index: Int = 0,
    val delta: ChunkDelta = ChunkDelta(),
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
data class ChunkDelta(
    val role: String? = null,
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ChunkToolCall>? = null,
    /** Reasoning models stream their thinking separately (DeepSeek/OpenRouter names). Never sent back. */
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    val reasoning: String? = null,
    @SerialName("extra_content") val extraContent: JsonObject? = null
)

@Serializable
data class ChunkToolCall(
    val index: Int = 0,
    val id: String? = null,
    val type: String? = null,
    val function: ChunkFunctionCall? = null,
    @SerialName("extra_content") val extraContent: JsonObject? = null
)

@Serializable
data class ChunkFunctionCall(val name: String? = null, val arguments: String? = null)

// ---------- Workspace-facing models ----------

data class FileNode(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val depth: Int,
    val sizeBytes: Long = 0L,
    val children: List<FileNode> = emptyList()
)

data class WorkspaceStats(
    val fileCount: Int,
    val directoryCount: Int,
    val bytes: Long,
    val label: String
)

// ---------- UI / agent-run models ----------

enum class ToolStatus { RUNNING, DONE, ERROR }

/**
 * One tool call rendered inline in an assistant turn. For write_file the chip also carries the
 * code itself ([content]) so the UI can show it live while the model is still writing it, and
 * keep it viewable (expandable) after it finishes.
 */
data class ToolChip(
    val toolName: String,
    val path: String? = null,
    val status: ToolStatus = ToolStatus.RUNNING,
    val detail: String? = null,
    /** Index of the call inside its streamed response; lets us update the right chip later. */
    val callKey: Int = -1,
    /** Full (or partially streamed) file content for write_file. */
    val content: String? = null,
    /** true = file didn't exist before (Created), false = it did (Edited), null = unknown. */
    val isNewFile: Boolean? = null,
    /** true only while the model is still streaming this call's arguments. */
    val isStreaming: Boolean = false,
    /** ask_user: the answers offered as tappable choices (the question itself lives in [content]). */
    val options: List<String> = emptyList(),
    /** For edits: the text before the change (whole file for write_file, the search block for patch_file). UI-only. */
    val before: String? = null
)

enum class ActivityKind { THINKING, FILE, ZIP, STREAM, SYSTEM }

data class ActivityItem(
    val id: Long,
    val kind: ActivityKind,
    val title: String,
    val detail: String,
    val progress: Int? = null,
    val success: Boolean? = null
)

data class DiffItem(val path: String, val status: String, val lines: Int, val preview: String)

data class UiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" | "assistant"
    var text: String = "",
    var isStreaming: Boolean = false,
    var toolChips: List<ToolChip> = emptyList(),
    var isError: Boolean = false,
    var errorMessage: String? = null,
    var isStopped: Boolean = false,
    /** The model's visible reasoning ("thinking"), kept apart from its answer. UI-only, never resent. */
    var reasoning: String = "",
    /** A short transient status, e.g. "Connection dropped, retrying (2/3)…". Cleared on success. */
    var notice: String? = null,
    /** Which model produced this turn (shown next to the assistant name). */
    var modelLabel: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

enum class AppTab(val label: String) {
    CHAT("Chat"),
    WORKSPACE("Workspace"),
    ORGANIZER("Organize"),
    HISTORY("History"),
    SETTINGS("Settings")
}

/** Which underlying file system a project talks to. Chosen per-project via the project picker. */
@Serializable
sealed class ProjectSource {
    /** A private, disposable sandbox at filesDir/workspaces/<projectId>. Each project gets its own. */
    @Serializable
    @SerialName("sandbox")
    data class Sandbox(val projectId: String) : ProjectSource()

    /** A real, user-picked folder (via SAF) that the agent edits in place. */
    @Serializable
    @SerialName("attached")
    data class AttachedFolder(val treeUri: String, val displayName: String) : ProjectSource()
}

/**
 * A named workspace a conversation can be pointed at — the thing the project picker lets you
 * choose, so different chats don't silently pile files into the same folder. Persisted by
 * ProjectStore.
 */
@Serializable
data class Project(
    val id: String,
    val name: String,
    val source: ProjectSource,
    val createdAt: Long,
    val lastUsedAt: Long,
    /** Last time the project's FILES changed through the app (agent, cleanup, import, template). */
    val modifiedAt: Long = 0L,
    /** ProjectKind name, cached so the Workspace list can show type icons without scanning. */
    val kind: String = "",
    val fileCount: Int = 0,
    val folderCount: Int = 0,
    /** Template id this project was scaffolded from, if any. */
    val template: String? = null
) {
    /** What "last modified" means everywhere in the UI. */
    val lastModified: Long get() = if (modifiedAt > 0) modifiedAt else createdAt
}

data class ProviderConfig(
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini"
)

data class CapabilityFlags(
    val fileReadWriteEnabled: Boolean = true,
    val zipEnabled: Boolean = true
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * How much freedom the agent has in this chat.
 *  - AUTO: reads and edits directly (the default).
 *  - PLAN: must present a plan and get approval before its first change.
 *  - ASK:  read-only. It can look and explain but has no tool that changes anything.
 */
enum class AgentMode(val label: String, val hint: String) {
    AUTO("Auto", "Edits files directly"),
    PLAN("Plan first", "Proposes a plan, you approve"),
    ASK("Ask only", "Read-only, never changes files");

    companion object { fun from(key: String?) = entries.firstOrNull { it.name == key } ?: AUTO }
}
