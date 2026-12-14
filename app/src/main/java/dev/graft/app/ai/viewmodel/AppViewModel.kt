package dev.graft.app.ai.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.graft.app.ai.agent.AgentChannel
import dev.graft.app.ai.agent.AgentRunner
import dev.graft.app.ai.agent.Outcome
import dev.graft.app.ai.data.AgentMode
import dev.graft.app.ai.data.ChatExport
import dev.graft.app.ai.data.core.Checkpoint
import dev.graft.app.ai.data.core.Heuristics
import dev.graft.app.ai.data.workspace.WorkspaceOps
import dev.graft.app.ai.data.AppSettings
import dev.graft.app.ai.data.AppTab
import dev.graft.app.ai.data.CapabilityFlags
import dev.graft.app.ai.data.ChatMessage
import dev.graft.app.ai.data.ChatRequest
import dev.graft.app.ai.data.ChatResponseChunk
import dev.graft.app.ai.data.FileNode
import dev.graft.app.ai.data.FunctionCall
import dev.graft.app.ai.data.Project
import dev.graft.app.ai.data.GeminiCompat
import dev.graft.app.ai.data.PartialJson
import dev.graft.app.ai.data.ProviderException
import dev.graft.app.ai.data.ProjectSource
import dev.graft.app.ai.data.ProjectStore
import dev.graft.app.ai.data.AiProvider
import dev.graft.app.ai.data.DiffStat
import dev.graft.app.ai.data.DiscoveredModel
import dev.graft.app.ai.data.ModelDiscovery
import dev.graft.app.ai.data.ModelEntry
import dev.graft.app.ai.data.ProviderCompat
import dev.graft.app.ai.data.ProviderProfile
import dev.graft.app.ai.data.ThinkFilter
import dev.graft.app.ai.data.ProviderProfileStore
import dev.graft.app.ai.data.SettingsStore
import dev.graft.app.ai.data.ThemeMode
import dev.graft.app.ai.data.ToolCall
import dev.graft.app.ai.data.ToolChip
import dev.graft.app.ai.data.ToolRegistry
import dev.graft.app.ai.data.ToolStatus
import dev.graft.app.ai.data.UiChatMessage
import dev.graft.app.ai.data.WorkspaceStats
import dev.graft.app.ai.data.history.ChatHistoryStore
import dev.graft.app.ai.data.history.ChatSession
import dev.graft.app.ai.data.history.ChatSessionSummary
import dev.graft.app.ai.data.history.PersistedMessage
import dev.graft.app.ai.data.history.PersistedToolChip
import dev.graft.app.ai.data.organizer.CleanupExecutor
import dev.graft.app.ai.data.organizer.DetectedFile
import dev.graft.app.ai.data.organizer.DumpParser
import dev.graft.app.ai.data.organizer.LogLine
import dev.graft.app.ai.data.organizer.ProjectAnalysis
import dev.graft.app.ai.data.organizer.ProjectAnalyzer
import dev.graft.app.ai.data.organizer.ProjectKind
import dev.graft.app.ai.data.organizer.ReorgAction
import dev.graft.app.ai.data.organizer.StructureAdvisor
import dev.graft.app.ai.data.organizer.StructureIssue
import dev.graft.app.ai.data.organizer.WizardPhase
import dev.graft.app.ai.data.organizer.WizardState
import dev.graft.app.ai.data.templates.ProjectTemplate
import dev.graft.app.ai.data.organizer.ProjectDumpEngine
import dev.graft.app.ai.data.workspace.RealFolderWorkspaceEngine
import dev.graft.app.ai.data.workspace.SandboxWorkspaceEngine
import dev.graft.app.ai.data.workspace.WorkspaceEngine
import kotlinx.coroutines.CompletableDeferred
import android.provider.OpenableColumns
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A file found in a pasted dump, awaiting review. [conflict] = the project already has that path. */
data class ImportFile(
    val path: String,
    val content: String,
    val language: String?,
    val include: Boolean = true,
    val guessed: Boolean = false,
    val conflict: Boolean = false
)

/** What one finished agent run did, shown under its reply with an Undo button when something changed. */
data class RunInfo(val files: Int, val elapsedMs: Long, val checkpointId: String?, val undone: Boolean = false)

data class AppUiState(
    val settingsLoaded: Boolean = false,
    val settings: AppSettings? = null,
    val currentTab: AppTab = AppTab.CHAT,

    // project
    val activeProject: Project? = null,
    val projects: List<Project> = emptyList(),
    val showProjectPicker: Boolean = false,

    // provider profiles — see "Additional fix" thread: fully-saved credentials, switch by name
    val activeProviderProfile: ProviderProfile? = null,
    val providers: List<AiProvider> = emptyList(),
    val showProviderPicker: Boolean = false,
    val providerFormEditing: AiProvider? = null,
    val providerFormPreset: Int? = null,
    val discoveringModels: Boolean = false,
    val discoveredModels: List<DiscoveredModel> = emptyList(),
    val discoveryError: String? = null,
    /** Round-trip time of the last successful model fetch: doubles as a connection test. */
    val discoveryLatencyMs: Long? = null,
    val showProviderForm: Boolean = false,

    // chat
    val sessionId: String = UUID.randomUUID().toString(),
    val messages: List<UiChatMessage> = emptyList(),
    val isAgentRunning: Boolean = false,
    val statusLabel: String = "Idle",
    val error: String? = null,
    val agentStep: Int = 0,
    val agentFilesTouched: Int = 0,
    val agentStartedAtMs: Long = 0L,
    /** Rough size of the conversation sent to the model each round (chars/4). */
    val contextTokens: Int = 0,
    /** Keyed by the first assistant message of a run. */
    val runInfos: Map<String, RunInfo> = emptyMap(),

    // workspace
    val fileTree: FileNode = FileNode("", "project", true, 0),
    val projectFilePaths: List<String> = emptyList(), // flattened, for @ mentions
    val highlightedPath: String? = null,
    val selectedFile: String? = null,
    val selectedFileContent: String = "",
    val workspaceStats: WorkspaceStats? = null,
    val lastExportedZip: String? = null,
    val showFileTreeSheet: Boolean = false,

    // history
    val sessionSummaries: List<ChatSessionSummary> = emptyList(),
    val showHistorySidebar: Boolean = false,

    // organizer
    val organizerLog: List<LogLine> = emptyList(),
    val organizerRunning: Boolean = false,
    val organizerPhase: OrganizerPhase = OrganizerPhase.IDLE,
    val organizerThinkingChars: Int = 0,
    val organizerResultSummary: String? = null,

    // workspace: which project's folder is open (independent of the active chat project)
    val browseProject: Project? = null,
    val browseTree: FileNode? = null,
    val browseLoading: Boolean = false,
    /** Folder currently open inside the browsed project ("" = its root). */
    val browsePath: String = "",
    val showNewProject: Boolean = false,

    // organizer: analysis, AI review and the Cleanup Wizard
    val organizerProjectId: String? = null,
    val analysis: ProjectAnalysis? = null,
    val analyzing: Boolean = false,
    val analysisError: String? = null,
    val aiReviewRunning: Boolean = false,
    val aiReviewNote: String? = null,
    val wizard: WizardState = WizardState(),
    val cleanupLog: List<LogLine> = emptyList(),
    val cleanupRunning: Boolean = false,
    val canUndoCleanup: Boolean = false,

    // import dump: detected files the user can review and adjust before anything is written
    val importFiles: List<ImportFile> = emptyList(),

    // organizer AI reorganize (a coding-agent run against the organizer's project)
    val orgMessages: List<UiChatMessage> = emptyList(),
    val orgRunning: Boolean = false,
    val orgStatus: String = "Idle"
)

enum class OrganizerPhase { IDLE, THINKING, WRITING, DONE, FAILED }

private fun flattenFiles(node: FileNode, acc: MutableList<String> = mutableListOf()): List<String> {
    if (!node.isDirectory && node.path.isNotBlank()) acc.add(node.path)
    node.children.forEach { flattenFiles(it, acc) }
    return acc
}

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = SettingsStore(application)
    private val historyStore = ChatHistoryStore(application)
    private val projectStore = ProjectStore(application)
    private val providerProfileStore = ProviderProfileStore(application)
    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbar: SharedFlow<String> = _snackbar.asSharedFlow()

    private var workspaceEngine: WorkspaceEngine? = null
    private var apiMessages = mutableListOf<ChatMessage>()
    private var agentJob: Job? = null
    private val checkpoints = HashMap<String, Pair<String, Checkpoint>>() // checkpoint id -> (project id, journal)
    private var chatCheckpoint: Checkpoint? = null

    private val fallbackSettings get() = AppSettings(
        capabilities = CapabilityFlags(), temperature = 0.2f, maxOutputTokens = 16384, themeMode = ThemeMode.SYSTEM,
        lastActiveProjectId = null, lastActiveProviderProfileId = null, lastActiveModelId = null
    )

    private fun makeRunner(engine: WorkspaceEngine) = AgentRunner(
        engine = engine,
        settings = { _state.value.settings ?: fallbackSettings },
        liveProfile = { _state.value.activeProviderProfile },
        awaitAnswer = { awaitUserAnswer() },
        notify = { _snackbar.emit(it) }
    ).also { r -> r.onZip = { path -> _state.update { it.copy(lastExportedZip = path) } } }

    private val chatChannel = AgentChannel(
        apiMessages = { apiMessages },
        append = { m -> _state.update { it.copy(messages = it.messages + m) } },
        update = { id, f -> updateMessage(id, f) },
        mapAll = { f -> _state.update { it.copy(messages = it.messages.map(f)) } },
        tools = { ToolRegistry.activeTools(_state.value.settings?.capabilities ?: CapabilityFlags(), _state.value.settings?.agentMode ?: AgentMode.AUTO) },
        mode = { _state.value.settings?.agentMode ?: AgentMode.AUTO },
        status = { label -> _state.update { if (it.statusLabel == label) it else it.copy(statusLabel = label) } },
        running = { r -> _state.update { it.copy(isAgentRunning = r, agentStartedAtMs = if (r) System.currentTimeMillis() else it.agentStartedAtMs, agentStep = if (r) 1 else it.agentStep, agentFilesTouched = if (r) 0 else it.agentFilesTouched) } },
        error = { msg -> _state.update { it.copy(error = msg) } },
        knownPaths = { _state.value.projectFilePaths.toSet() },
        afterTools = { refreshWorkspace() },
        onWrote = { markModified(_state.value.activeProject?.id) },
        allowNudge = { _state.value.settings?.capabilities?.fileReadWriteEnabled == true && _state.value.settings?.agentMode != AgentMode.ASK },
        progress = { step, files -> _state.update { it.copy(agentStep = step, agentFilesTouched = files) } },
        context = { chars -> _state.update { it.copy(contextTokens = Heuristics.approxTokens(chars)) } },
        onFinished = { outcome -> onChatRunFinished(outcome) }
    )

    private fun onChatRunFinished(outcome: Outcome) {
        val cp = chatCheckpoint
        val firstId = outcome.firstMessageId
        _state.update { st ->
            val label = if (st.statusLabel.startsWith("Running") || st.statusLabel == "Thinking…" || st.statusLabel == "Continuing…") "Idle" else st.statusLabel
            val info = if (firstId != null && (outcome.filesTouched > 0)) {
                val hasUndo = cp != null && !cp.isEmpty
                if (hasUndo) { checkpoints[cp!!.id] = (st.activeProject?.id ?: "") to cp!! }
                st.runInfos + (firstId to RunInfo(outcome.filesTouched, outcome.elapsedMs, if (hasUndo) cp!!.id else null))
            } else st.runInfos
            st.copy(statusLabel = label, runInfos = info)
        }
        agentJob = null
        persistCurrentSessionIfNeeded()
    }

    /** Reverts everything one run changed, in newest-first order, through the engine of the project it ran in. */
    fun undoRun(firstMessageId: String) {
        val info = _state.value.runInfos[firstMessageId] ?: return
        val entry = info.checkpointId?.let { checkpoints[it] } ?: return
        if (_state.value.isAgentRunning || info.undone) return
        val project = _state.value.projects.find { it.id == entry.first } ?: _state.value.activeProject ?: return
        viewModelScope.launch {
            val report = entry.second.undo(WorkspaceOps.filesOf(engineForProject(project)))
            _state.update { st -> st.copy(runInfos = st.runInfos + (firstMessageId to info.copy(undone = true))) }
            _snackbar.emit(
                if (report.failed.isEmpty()) "Undone: ${report.restored} change${if (report.restored == 1) "" else "s"} reverted"
                else "Reverted ${report.restored}; ${report.failed.size} couldn't be: ${report.failed.first()}"
            )
            afterOrganizerChange(project)
        }
    }

    /** The conversation as Markdown, for sharing. */
    fun exportChatMarkdown(): String = ChatExport.toMarkdown(_state.value.messages, _state.value.activeProject?.name)

    init {
        viewModelScope.launch {
            settingsStore.settingsFlow.collect { settings ->
                _state.update { it.copy(settingsLoaded = true, settings = settings) }
            }
        }
        viewModelScope.launch { initializeActiveProject() }
        viewModelScope.launch { initializeActiveProvider() }
        refreshSessions()
    }

    private suspend fun initializeActiveProject() {
        val projects = projectStore.list()
        _state.update { it.copy(projects = projects) }
        if (projects.isEmpty()) {
            val created = projectStore.createSandbox("My Sandbox")
            selectProject(created)
            return
        }
        // Wait one tick for settingsFlow's first emission so lastActiveProjectId is available.
        val lastId = _state.value.settings?.lastActiveProjectId
        val target = projects.find { it.id == lastId } ?: projects.first()
        selectProject(target, persist = false)
    }

    private suspend fun initializeActiveProvider() {
        val providers = providerProfileStore.list()
        val settings = _state.value.settings
        _state.update {
            it.copy(providers = providers, activeProviderProfile = resolveActive(providers, settings?.lastActiveProviderProfileId, settings?.lastActiveModelId))
        }
    }

    /**
     * The provider+model the chat should use: the remembered one if it is still enabled, otherwise
     * the first enabled model of the first enabled provider. Null when nothing is usable yet.
     */
    private fun resolveActive(providers: List<AiProvider>, providerId: String?, modelId: String?): ProviderProfile? {
        val usable = providers.filter { it.enabled && it.enabledModels.isNotEmpty() }
        val chosen = usable.find { it.id == providerId }
        val model = chosen?.enabledModels?.find { it.id == modelId }
        if (chosen != null && model != null) return chosen.profileFor(model.id)
        val first = (chosen ?: usable.firstOrNull()) ?: return null
        return first.profileFor(first.enabledModels.first().id)
    }

    private fun engineFor(source: ProjectSource): WorkspaceEngine = when (source) {
        is ProjectSource.Sandbox -> SandboxWorkspaceEngine(getApplication(), source.projectId)
        is ProjectSource.AttachedFolder -> if (source.treeUri.startsWith("file://")) SandboxWorkspaceEngine(getApplication(), "repo", java.io.File(source.treeUri.removePrefix("file://"))) else RealFolderWorkspaceEngine(getApplication(), Uri.parse(source.treeUri), source.displayName)
    }

    // ---------- Navigation ----------

    fun selectTab(tab: AppTab) {
        _state.update { it.copy(currentTab = tab) }
        when (tab) {
            AppTab.ORGANIZER -> ensureAnalysis()
            AppTab.WORKSPACE -> refreshAllProjectInfo()
            else -> Unit
        }
    }

    fun openHistorySidebar() = _state.update { it.copy(showHistorySidebar = true) }
    fun dismissHistorySidebar() = _state.update { it.copy(showHistorySidebar = false) }

    fun openFileTreeSheet() = _state.update { it.copy(showFileTreeSheet = true) }
    fun dismissFileTreeSheet() = _state.update { it.copy(showFileTreeSheet = false) }

    // ---------- Projects ----------

    fun openProjectPicker() {
        viewModelScope.launch { _state.update { it.copy(projects = projectStore.list(), showProjectPicker = true) } }
    }

    fun dismissProjectPicker() = _state.update { it.copy(showProjectPicker = false) }

    fun selectProject(project: Project, persist: Boolean = true) {
        // Each repository keeps its own chats: save the open chat under the old project first,
        // then show this project's latest chat (or an empty one) instead of the previous repository's.
        val switching = _state.value.activeProject?.id != project.id
        if (switching) persistCurrentSessionIfNeeded()
        workspaceEngine = engineFor(project.source)
        _state.update {
            it.copy(
                activeProject = project, showProjectPicker = false,
                selectedFile = null, selectedFileContent = "", highlightedPath = null,
                organizerProjectId = project.id, analysis = null, wizard = WizardState(), canUndoCleanup = false
            )
        }
        refreshWorkspace()
        if (switching) showChatFor(project.id)
        if (persist) {
            viewModelScope.launch {
                settingsStore.saveLastActiveProject(project.id)
                projectStore.touch(project.id)
                _state.update { it.copy(projects = projectStore.list()) }
            }
        }
    }

    fun createSandboxProject(name: String) {
        viewModelScope.launch {
            val project = projectStore.createSandbox(name)
            selectProject(project)
        }
    }

    /** Opens a RepoMaster repository (a plain folder on the phone) as the active project. */
    fun openLocalRepo(name: String, path: String) {
        viewModelScope.launch {
            val uri = "file://$path"
            val existing = projectStore.list().firstOrNull { (it.source as? ProjectSource.AttachedFolder)?.treeUri == uri }
            selectProject(existing ?: projectStore.attachFolder(uri, name))
        }
    }

    fun attachFolderAsProject(treeUri: Uri, displayName: String) {
        val resolver = getApplication<Application>().contentResolver
        runCatching {
            resolver.takePersistableUriPermission(
                treeUri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        viewModelScope.launch {
            val project = projectStore.attachFolder(treeUri.toString(), displayName)
            selectProject(project)
            _snackbar.emit("Attached folder: $displayName")
        }
    }

    fun renameProject(project: Project, newName: String) {
        viewModelScope.launch {
            projectStore.rename(project.id, newName)
            val projects = projectStore.list()
            _state.update { it.copy(projects = projects) }
            if (_state.value.activeProject?.id == project.id) {
                _state.update { it.copy(activeProject = projects.find { p -> p.id == project.id }) }
            }
        }
    }

    fun deleteProject(project: Project) {
        viewModelScope.launch {
            projectStore.delete(project.id)
            val projects = projectStore.list()
            _state.update {
                it.copy(
                    projects = projects,
                    browseProject = if (it.browseProject?.id == project.id) null else it.browseProject,
                    browseTree = if (it.browseProject?.id == project.id) null else it.browseTree
                )
            }
            if (_state.value.activeProject?.id == project.id) {
                val replacement = projects.firstOrNull() ?: projectStore.createSandbox("My Sandbox")
                selectProject(replacement)
            }
            _snackbar.emit("Deleted \"${project.name}\"")
        }
    }

    // ---------- Provider profiles ----------

    // ---------- Providers & models ----------

    /** Opens the in-chat model picker. (Name kept: the chat badge has always called this.) */
    fun openProviderPicker() = _state.update { it.copy(showProviderPicker = true) }
    fun dismissProviderPicker() = _state.update { it.copy(showProviderPicker = false) }

    /**
     * Switches the model for the NEXT request. The conversation, project context and tool history stay
     * exactly as they are (ProviderCompat reshapes them for the new model when sent), so changing
     * models mid-chat, even mid-task between tool rounds, never resets anything.
     */
    fun selectModel(providerId: String, modelId: String) {
        val provider = _state.value.providers.find { it.id == providerId } ?: return
        _state.update { it.copy(activeProviderProfile = provider.profileFor(modelId), showProviderPicker = false) }
        viewModelScope.launch {
            settingsStore.saveLastActiveModel(providerId, modelId)
            providerProfileStore.touch(providerId)
        }
    }

    fun requestAddProvider(presetIndex: Int? = null) = _state.update {
        it.copy(providerFormEditing = null, providerFormPreset = presetIndex, showProviderForm = true, showProviderPicker = false,
            discoveredModels = emptyList(), discoveryError = null)
    }

    fun requestEditProvider(provider: AiProvider) = _state.update {
        it.copy(providerFormEditing = provider, providerFormPreset = null, showProviderForm = true, showProviderPicker = false,
            discoveredModels = emptyList(), discoveryError = null)
    }

    fun dismissProviderForm() = _state.update { it.copy(showProviderForm = false, discoveredModels = emptyList(), discoveryError = null) }

    private suspend fun reloadProviders() {
        val providers = providerProfileStore.list()
        _state.update { st ->
            val current = st.activeProviderProfile
            val stillValid = current != null && providers.any { p -> p.id == current.id && p.enabled && p.enabledModels.any { m -> m.id == current.model } }
            st.copy(
                providers = providers,
                activeProviderProfile = if (stillValid) providers.find { it.id == current!!.id }?.profileFor(current!!.model)
                else resolveActive(providers, null, null)
            )
        }
    }

    fun saveProvider(name: String, baseUrl: String, apiKey: String, enabled: Boolean, models: List<ModelEntry>) {
        if (baseUrl.isBlank()) {
            viewModelScope.launch { _snackbar.emit("A base URL is required") }
            return
        }
        val editing = _state.value.providerFormEditing
        viewModelScope.launch {
            if (editing != null) providerProfileStore.update(editing.id, name, baseUrl, apiKey, enabled, models)
            else providerProfileStore.create(name, baseUrl, apiKey, models, enabled)
            reloadProviders()
            _state.update { it.copy(showProviderForm = false, discoveredModels = emptyList(), discoveryError = null) }
            _snackbar.emit(
                when {
                    models.none { it.enabled } -> "Saved. Add at least one model to use this provider."
                    editing != null -> "Provider updated"
                    else -> "Provider saved"
                }
            )
        }
    }

    fun setProviderEnabled(provider: AiProvider, enabled: Boolean) {
        viewModelScope.launch { providerProfileStore.setEnabled(provider.id, enabled); reloadProviders() }
    }

    fun setModelEnabled(provider: AiProvider, modelId: String, enabled: Boolean) {
        viewModelScope.launch { providerProfileStore.setModelEnabled(provider.id, modelId, enabled); reloadProviders() }
    }

    fun deleteProvider(provider: AiProvider) {
        viewModelScope.launch {
            providerProfileStore.delete(provider.id)
            reloadProviders()
            _snackbar.emit("Deleted \"${provider.name}\"")
        }
    }

    /** Asks the endpoint which models it has (works for OpenAI-compatible /models). */
    fun fetchModels(baseUrl: String, apiKey: String) {
        if (baseUrl.isBlank()) {
            _state.update { it.copy(discoveryError = "Enter the base URL first.") }
            return
        }
        // Editing keeps the saved key when the field is left blank, so discovery should use it too.
        val key = apiKey.ifBlank { _state.value.providerFormEditing?.apiKey.orEmpty() }
        _state.update { it.copy(discoveringModels = true, discoveryError = null, discoveryLatencyMs = null) }
        viewModelScope.launch {
            ModelDiscovery.fetch(baseUrl, key)
                .onSuccess { result ->
                    val found = result.models
                    _state.update {
                        it.copy(discoveringModels = false, discoveredModels = found, discoveryLatencyMs = result.latencyMs,
                            discoveryError = if (found.isEmpty()) "The provider returned no chat models. Add one by hand." else null)
                    }
                }
                .onFailure { e -> _state.update { it.copy(discoveringModels = false, discoveredModels = emptyList(), discoveryError = e.message ?: "Couldn't fetch models.") } }
        }
    }

    // ---------- Chat ----------

    /** Reads any @path mentions that match a real project file and folds their content into the
     *  outgoing prompt, so the model genuinely has the file rather than just seeing its name. */
    private suspend fun expandMentions(rawText: String, engine: WorkspaceEngine): String {
        val knownPaths = _state.value.projectFilePaths.toSet()
        if (knownPaths.isEmpty()) return rawText
        val mentioned = Regex("@([\\w\\-./]+)").findAll(rawText).map { it.groupValues[1] }.distinct()
            .filter { it in knownPaths }.toList()
        if (mentioned.isEmpty()) return rawText
        val attached = StringBuilder()
        for (path in mentioned) {
            val content = runCatching { engine.readFile(path) }.getOrNull() ?: continue
            attached.append("\n\n[Attached: $path]\n```\n$content\n```")
        }
        return if (attached.isEmpty()) rawText else rawText + attached
    }

    /**
     * Standing instructions for the agent: the user's global ones from Settings plus whatever the project
     * itself says in NEXUS.md / AGENTS.md / CLAUDE.md (conventions, how to build, what not to touch).
     */
    private suspend fun instructionsFor(global: String, engine: WorkspaceEngine): String = buildString {
        global.trim().takeIf { it.isNotEmpty() }?.let { append("\n\nThe user's standing instructions (follow them):\n").append(it.take(4000)) }
        for (name in listOf("NEXUS.md", "AGENTS.md", "CLAUDE.md")) {
            val text = runCatching { if (engine.fileExists(name)) engine.readFile(name) else null }.getOrNull()
            if (!text.isNullOrBlank()) {
                append("\n\nProject instructions from $name (follow them):\n").append(text.trim().take(8000))
                break
            }
        }
    }

    fun saveCustomInstructions(text: String) {
        viewModelScope.launch {
            settingsStore.saveCustomInstructions(text)
            _snackbar.emit("Saved. Applies to new chats.")
        }
    }

    /**
     * Rewinds the conversation to just before one of the user's messages and sends [newText] in its
     * place. Everything after it, in the chat and in the model's history, is dropped; files already
     * written stay on disk.
     */
    fun editAndResend(messageId: String, newText: String) {
        val s = _state.value
        if (s.isAgentRunning || newText.isBlank()) return
        val uiIdx = s.messages.indexOfFirst { it.id == messageId && it.role == "user" }
        if (uiIdx < 0) return
        val ordinal = s.messages.take(uiIdx).count { it.role == "user" }
        var seen = -1
        var apiIdx = -1
        for ((i, m) in apiMessages.withIndex()) {
            if (m.role == "user" && m.content?.startsWith(Heuristics.NUDGE_PREFIX) != true) {
                seen++
                if (seen == ordinal) { apiIdx = i; break }
            }
        }
        if (apiIdx < 0) return
        while (apiMessages.size > apiIdx) apiMessages.removeAt(apiMessages.lastIndex)
        _state.update { it.copy(messages = it.messages.take(uiIdx)) }
        sendMessage(newText)
    }

    fun sendMessage(rawText: String) {
        val prompt = rawText.trim()
        if (prompt.isBlank() || _state.value.isAgentRunning) return
        val engine = workspaceEngine
        val project = _state.value.activeProject
        if (engine == null || project == null) {
            viewModelScope.launch { _snackbar.emit("Pick a project first.") }
            openProjectPicker()
            return
        }
        val providerProfile = _state.value.activeProviderProfile
        if (providerProfile == null) {
            viewModelScope.launch { _snackbar.emit("Add or pick a provider first.") }
            openProviderPicker()
            return
        }

        _state.update { it.copy(messages = it.messages + UiChatMessage(role = "user", text = prompt), error = null) }
        chatChannel.planApproved = false // every new request gets its own plan in plan mode

        agentJob = viewModelScope.launch {
            val expandedPrompt = expandMentions(prompt, engine)
            val system = buildSystemMessage(engine, project)
            // Rebuilt on every message: the layout snapshot, mode and instructions are always current.
            if (apiMessages.isEmpty()) apiMessages.add(system) else if (apiMessages[0].role == "system") apiMessages[0] = system else apiMessages.add(0, system)
            apiMessages.add(ChatMessage(role = "user", content = expandedPrompt))
            runChat(engine, providerProfile)
        }
    }

    private suspend fun buildSystemMessage(engine: WorkspaceEngine, project: Project): ChatMessage {
        val settings = _state.value.settings
        val snapshot = runCatching { engine.listFilesAsText("").lines().take(60).joinToString("\n") }.getOrNull()
        return ChatMessage(role = "system", content = ToolRegistry.systemPrompt(
            settings?.capabilities ?: CapabilityFlags(), project.source, settings?.agentMode ?: AgentMode.AUTO, snapshot
        ) + instructionsFor(settings?.customInstructions.orEmpty(), engine))
    }

    private suspend fun runChat(engine: WorkspaceEngine, profile: ProviderProfile) {
        val cp = Checkpoint(UUID.randomUUID().toString())
        chatCheckpoint = cp
        makeRunner(engine).run(profile, chatChannel, cp)
    }

    /** Picks a stopped or failed turn back up where it left off, keeping everything already done. */
    fun continueTurn() {
        if (_state.value.isAgentRunning) return
        val engine = workspaceEngine ?: return
        val profile = _state.value.activeProviderProfile ?: run { openProviderPicker(); return }
        if (apiMessages.isEmpty()) return
        _state.update { st -> st.copy(error = null, messages = st.messages.map { if (it.isError) it.copy(isError = false, errorMessage = null) else it }) }
        if (apiMessages.last().role != "user") {
            apiMessages.add(ChatMessage(role = "user", content = Heuristics.NUDGE_PREFIX + "Continue from where you stopped and finish the task."))
        }
        agentJob = viewModelScope.launch { runChat(engine, profile) }
    }

    fun setAgentMode(mode: AgentMode) {
        viewModelScope.launch { settingsStore.saveAgentMode(mode) }
        chatChannel.planApproved = false
    }

    fun setThinkingLevel(level: String) { viewModelScope.launch { settingsStore.saveThinkingLevel(level) } }

    fun stopAgent() {
        agentJob?.cancel()
        agentJob = null
        _state.update { it.copy(isAgentRunning = false, statusLabel = "Stopped") }
    }

    /**
     * Re-runs the last turn from the user's most recent message. Drops everything the assistant
     * produced after it (UI and model history) so the model starts that turn fresh. Files written
     * by the earlier attempt stay in the project, and the model sees them through its tools.
     * Uses whichever provider is active now, so switching provider then retrying works.
     */
    fun retryLastTurn() {
        if (_state.value.isAgentRunning) return
        val engine = workspaceEngine
        val providerProfile = _state.value.activeProviderProfile
        if (engine == null || _state.value.activeProject == null) {
            viewModelScope.launch { _snackbar.emit("Pick a project first.") }
            openProjectPicker()
            return
        }
        if (providerProfile == null) {
            viewModelScope.launch { _snackbar.emit("Add or pick a provider first.") }
            openProviderPicker()
            return
        }
        val uiIdx = _state.value.messages.indexOfLast { it.role == "user" }
        val apiIdx = apiMessages.indexOfLast { it.role == "user" && it.content?.startsWith(Heuristics.NUDGE_PREFIX) != true }
        if (uiIdx < 0 || apiIdx < 0) return
        while (apiMessages.size > apiIdx + 1) apiMessages.removeAt(apiMessages.lastIndex)
        _state.update { it.copy(messages = it.messages.take(uiIdx + 1), error = null) }
        agentJob = viewModelScope.launch { runChat(engine, providerProfile) }
    }

    private fun showChatFor(projectId: String) {
        viewModelScope.launch {
            val last = historyStore.listSessions().filter { it.projectId == projectId }.maxByOrNull { it.updatedAt }
            if (last != null) loadSession(last.id) else newChat()
        }
    }

    fun newChat() {
        persistCurrentSessionIfNeeded()
        apiMessages = mutableListOf()
        _state.update {
            it.copy(sessionId = UUID.randomUUID().toString(), messages = emptyList(), statusLabel = "Idle", error = null, runInfos = emptyMap(), contextTokens = 0)
        }
    }

    fun loadSession(id: String) {
        viewModelScope.launch {
            val session = historyStore.loadSession(id) ?: run {
                _snackbar.emit("That conversation is no longer available.")
                return@launch
            }
            apiMessages = session.apiMessages.toMutableList()
            val restored = session.renderedMessages.map { pm ->
                var text = pm.text
                var errorMessage = pm.errorMessage
                if (pm.isError && errorMessage == null && text.contains("⚠")) {
                    // Older sessions appended the error to the text; split it back out.
                    errorMessage = text.substringAfter("⚠").trim().ifBlank { null }
                    text = text.substringBefore("⚠").trim()
                    if (text == "Connection error.") text = ""
                }
                UiChatMessage(
                    role = pm.role, text = text, isError = pm.isError, errorMessage = errorMessage,
                    modelLabel = pm.modelLabel, timestamp = pm.timestamp ?: System.currentTimeMillis(),
                    toolChips = if (pm.toolChips.isNotEmpty()) pm.toolChips.map { pc ->
                        val st = runCatching { ToolStatus.valueOf(pc.status) }.getOrDefault(ToolStatus.DONE)
                        ToolChip(
                            toolName = pc.name, path = pc.path,
                            status = if (st == ToolStatus.RUNNING) ToolStatus.DONE else st,
                            content = pc.content, isNewFile = pc.isNewFile, detail = pc.detail, before = pc.before
                        )
                    } else pm.toolSummaries.map { summary ->
                        ToolChip(
                            toolName = summary.substringBefore(' '),
                            path = summary.substringAfter(' ', "").ifBlank { null },
                            status = ToolStatus.DONE
                        )
                    }
                )
            }
            val project = session.projectId?.let { projectStore.get(it) }
            if (project != null && project.id != _state.value.activeProject?.id) {
                selectProject(project, persist = false)
            } else if (session.projectId != null && project == null) {
                _snackbar.emit("This conversation's original project is gone — staying on the current one.")
            }
            _state.update {
                it.copy(sessionId = session.id, messages = restored, currentTab = AppTab.CHAT, showHistorySidebar = false)
            }
        }
    }

    fun deleteSession(id: String) {
        viewModelScope.launch {
            historyStore.deleteSession(id)
            refreshSessions()
            if (_state.value.sessionId == id) newChat()
        }
    }

    private fun refreshSessions() {
        viewModelScope.launch {
            _state.update { it.copy(sessionSummaries = historyStore.listSessions()) }
        }
    }

    private fun persistCurrentSessionIfNeeded() {
        val current = _state.value
        val firstUser = current.messages.firstOrNull { it.role == "user" }?.text
        if (firstUser == null) return // nothing to save
        val providerProfile = current.activeProviderProfile
        val project = current.activeProject
        viewModelScope.launch {
            historyStore.saveSession(
                ChatSession(
                    id = current.sessionId,
                    title = ChatHistoryStore.titleFrom(firstUser),
                    providerLabel = providerProfile?.name ?: "—",
                    projectLabel = project?.name ?: "Unknown project",
                    projectId = project?.id,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    apiMessages = apiMessages.toList(),
                    renderedMessages = current.messages.map { m ->
                        PersistedMessage(
                            role = m.role, text = m.text, isError = m.isError,
                            toolSummaries = m.toolChips.map { chip -> "${chip.toolName}${chip.path?.let { " $it" } ?: ""}" },
                            toolChips = m.toolChips.map { c ->
                                PersistedToolChip(
                                    name = c.toolName, path = c.path, status = c.status.name,
                                    content = c.content?.take(64_000), isNewFile = c.isNewFile, detail = c.detail, before = c.before?.take(64_000)
                                )
                            },
                            errorMessage = m.errorMessage, modelLabel = m.modelLabel, timestamp = m.timestamp
                        )
                    }
                )
            )
            refreshSessions()
        }
    }

    // ---------- ask_user ----------

    private var pendingAnswer: CompletableDeferred<String>? = null

    /** Suspends the agent loop until the user taps an option or types an answer in the question card. */
    private suspend fun awaitUserAnswer(): String {
        val deferred = CompletableDeferred<String>()
        pendingAnswer = deferred
        _state.update { it.copy(statusLabel = "Waiting for your answer…") }
        try {
            return deferred.await()
        } finally {
            pendingAnswer = null
            _state.update { if (it.statusLabel.startsWith("Waiting")) it.copy(statusLabel = "Running…") else it }
        }
    }

    fun answerQuestion(answer: String) {
        val trimmed = answer.trim()
        if (trimmed.isNotEmpty()) pendingAnswer?.complete(trimmed)
    }

    private fun updateMessage(id: String, transform: (UiChatMessage) -> UiChatMessage) {
        _state.update { state -> state.copy(messages = state.messages.map { if (it.id == id) transform(it) else it }) }
    }

    // ---------- Workspace ----------

    fun refreshWorkspace() {
        val engine = workspaceEngine ?: return
        viewModelScope.launch {
            val tree = runCatching { engine.fileTree() }.getOrNull()
            val stats = runCatching { engine.stats() }.getOrNull()
            if (tree != null) {
                _state.update { it.copy(fileTree = tree, workspaceStats = stats, projectFilePaths = flattenFiles(tree)) }
                _state.value.activeProject?.let { updateProjectInfo(it, tree, engine) }
            }
        }
    }

    /** The engine for whatever the Workspace screen is showing: the opened project, else the active one. */
    private fun viewEngine(): WorkspaceEngine? =
        _state.value.browseProject?.let { engineForProject(it) } ?: workspaceEngine

    private fun viewProjectId(): String? = _state.value.browseProject?.id ?: _state.value.activeProject?.id

    private fun afterFileChange() {
        refreshBrowse()
        if (_state.value.browseProject == null || _state.value.browseProject?.id == _state.value.activeProject?.id) refreshWorkspace()
        markModified(viewProjectId())
    }

    fun openFile(path: String) {
        val engine = viewEngine() ?: return
        viewModelScope.launch {
            val content = runCatching { engine.readFile(path) }.getOrElse { "Error reading file: ${it.message}" }
            _state.update { it.copy(selectedFile = path, selectedFileContent = content) }
        }
    }

    fun closeFilePreview() {
        _state.update { it.copy(selectedFile = null, selectedFileContent = "") }
    }

    fun renameFile(path: String, newName: String) {
        val engine = viewEngine() ?: return
        viewModelScope.launch {
            val result = runCatching { engine.renameFile(path, newName) }.getOrElse { "Error: ${it.message}" }
            _snackbar.emit(result)
            afterFileChange()
        }
    }

    fun deleteFile(path: String) {
        val engine = viewEngine() ?: return
        viewModelScope.launch {
            val result = runCatching { engine.deleteFile(path) }.getOrElse { "Error: ${it.message}" }
            _snackbar.emit(result)
            afterFileChange()
        }
    }

    fun zipWorkspace() {
        val engine = viewEngine() ?: return
        viewModelScope.launch {
            try {
                val zip = engine.zipProject("export_${System.currentTimeMillis()}")
                _state.update { it.copy(lastExportedZip = zip.absolutePath) }
                _snackbar.emit("ZIP ready: ${zip.name}")
            } catch (e: Exception) {
                _snackbar.emit(e.message ?: "Failed to create ZIP archive")
            }
        }
    }

    /** For the file-tree bottom sheet's inline expand-to-view — reads without leaving the sheet. */
    suspend fun readFileContent(path: String): String {
        val engine = workspaceEngine ?: return "No project selected."
        return runCatching { engine.readFile(path) }.getOrElse { "Error reading file: ${it.message}" }
    }

    // ---------- Organizer (paste-a-whole-project mode) ----------

    fun organizeDump(rawDump: String) {
        val providerProfile = _state.value.activeProviderProfile
        val target = organizerProject()
        val engine = target?.let { engineForProject(it) } ?: workspaceEngine ?: return
        if (providerProfile == null) {
            viewModelScope.launch { _snackbar.emit("Add or pick a provider first.") }
            openProviderPicker()
            return
        }
        if (rawDump.isBlank() || _state.value.organizerRunning) return
        _state.update {
            it.copy(
                organizerRunning = true, organizerLog = emptyList(), organizerPhase = OrganizerPhase.THINKING,
                organizerThinkingChars = 0, organizerResultSummary = null
            )
        }
        viewModelScope.launch {
            ProjectDumpEngine(providerProfile.toConfig()).organize(rawDump, engine).collect { progress ->
                when (progress) {
                    is ProjectDumpEngine.Progress.Thinking ->
                        _state.update { it.copy(organizerThinkingChars = progress.charsReceived) }
                    is ProjectDumpEngine.Progress.Parsed ->
                        _state.update {
                            it.copy(
                                organizerPhase = OrganizerPhase.WRITING,
                                organizerLog = listOf(LogLine("Found ${progress.fileCount} files for project \"${progress.projectName}\" — writing…"))
                            )
                        }
                    is ProjectDumpEngine.Progress.Writing ->
                        _state.update { it.copy(organizerLog = it.organizerLog + progress.log) }
                    is ProjectDumpEngine.Progress.Failed -> {
                        _state.update {
                            it.copy(
                                organizerLog = it.organizerLog + LogLine(progress.message, isError = true),
                                organizerRunning = false, organizerPhase = OrganizerPhase.FAILED
                            )
                        }
                        _snackbar.emit(progress.message)
                    }
                    ProjectDumpEngine.Progress.Done -> {
                        val fileCount = _state.value.organizerLog.count { !it.isError && it.text.startsWith("Wrote ") }
                        _state.update {
                            it.copy(
                                organizerRunning = false, organizerPhase = OrganizerPhase.DONE,
                                organizerResultSummary = "Organized $fileCount file${if (fileCount == 1) "" else "s"} into ${target?.name ?: "the project"}."
                            )
                        }
                        afterOrganizerChange(target)
                    }
                }
            }
        }
    }

    // ---------- Workspace: open a ZIP as a project ----------

    /** Extracts a .zip into a brand-new sandbox project (zip-slip safe, size-capped, binary-safe). */
    fun importZip(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val display = runCatching {
                app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            val name = (display ?: "Imported zip").removeSuffix(".zip").removeSuffix(".ZIP").ifBlank { "Imported zip" }
            _snackbar.emit("Importing $name…")
            val project = projectStore.createSandbox(name)
            val result = withContext(Dispatchers.IO) { runCatching { extractZip(app, uri, project) } }
            val count = result.getOrDefault(0)
            if (count == 0) {
                projectStore.delete(project.id)
                syncProjects()
                _snackbar.emit(result.exceptionOrNull()?.let { "Couldn't read that ZIP: ${it.message}" } ?: "No files found in that ZIP.")
                return@launch
            }
            syncProjects()
            val fresh = projectStore.get(project.id) ?: project
            selectProject(fresh)
            openProjectInWorkspace(fresh)
            _snackbar.emit("Imported $count files into \"$name\"")
        }
    }

    private fun extractZip(app: Application, uri: Uri, project: Project): Int {
        val sandbox = project.source as ProjectSource.Sandbox
        val root = File(app.filesDir, "workspaces/${sandbox.projectId}").apply { mkdirs() }.canonicalFile
        fun clean(raw: String): String? {
            val segs = raw.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
            if (segs.isEmpty() || segs.any { it == ".." } || segs.first() == "__MACOSX" || segs.any { it == ".git" }) return null
            return segs.joinToString("/")
        }
        // Pass 1: many zips wrap everything in one top folder; flatten that so the project root is the project.
        val names = ArrayList<String>()
        app.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                var e = zis.nextEntry
                while (e != null && names.size < 20_000) {
                    if (!e.isDirectory) clean(e.name)?.let { names += it }
                    e = zis.nextEntry
                }
            }
        }
        val tops = names.map { it.substringBefore('/', "") }.distinct()
        val strip = if (tops.size == 1 && tops[0].isNotEmpty() && names.all { it.contains('/') }) tops[0] + "/" else ""

        var count = 0
        var total = 0L
        app.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    val rel = if (e.isDirectory) null else clean(e.name)?.removePrefix(strip)
                    if (!rel.isNullOrEmpty() && count < 4_000 && total < 80_000_000L) {
                        val target = File(root, rel).canonicalFile
                        if (target.path.startsWith(root.path + File.separator)) { // zip-slip guard
                            target.parentFile?.mkdirs()
                            var written = 0L
                            target.outputStream().use { out ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n < 0) break
                                    written += n
                                    if (written > 8_000_000L) break
                                    out.write(buf, 0, n)
                                }
                            }
                            if (written > 8_000_000L) target.delete() else { count++; total += written }
                        }
                    }
                    e = zis.nextEntry
                }
            }
        }
        return count
    }

    // ---------- Workspace: projects as folders ----------

    private fun engineForProject(project: Project): WorkspaceEngine =
        if (project.id == _state.value.activeProject?.id) (workspaceEngine ?: engineFor(project.source)) else engineFor(project.source)

    fun openProjectInWorkspace(project: Project) {
        _state.update {
            it.copy(browseProject = project, browseTree = null, browseLoading = true, browsePath = "", selectedFile = null,
                selectedFileContent = "", lastExportedZip = null)
        }
        refreshBrowse()
    }

    fun closeProjectInWorkspace() {
        _state.update { it.copy(browseProject = null, browseTree = null, browsePath = "", selectedFile = null, selectedFileContent = "", lastExportedZip = null) }
    }

    fun setBrowsePath(path: String) = _state.update { it.copy(browsePath = path, selectedFile = null, selectedFileContent = "") }

    /** Back inside a project: close the open file, then go up a folder, then leave the project. */
    fun browseBack() {
        val s = _state.value
        when {
            s.selectedFile != null -> closeFilePreview()
            s.browsePath.isNotEmpty() -> setBrowsePath(s.browsePath.substringBeforeLast('/', ""))
            else -> closeProjectInWorkspace()
        }
    }

    /** Zips a project straight from its card: opens it so the "archive ready" bar with Share appears. */
    fun exportProject(project: Project) {
        openProjectInWorkspace(project)
        zipWorkspace()
    }

    fun refreshBrowse() {
        val project = _state.value.browseProject ?: return
        viewModelScope.launch {
            val engine = engineForProject(project)
            val tree = runCatching { engine.fileTree() }.getOrNull()
            _state.update {
                if (it.browseProject?.id == project.id) it.copy(browseTree = tree ?: it.browseTree, browseLoading = false) else it
            }
            if (tree != null) updateProjectInfo(project, tree, engine)
        }
    }

    /** Caches a project's type and counts so the Workspace list can show icons without rescanning. */
    private suspend fun updateProjectInfo(project: Project, tree: FileNode, engine: WorkspaceEngine) {
        val files = mutableListOf<String>()
        var folders = 0
        fun walk(n: FileNode) {
            for (c in n.children) {
                if (ProjectAnalyzer.isIgnored(c.path)) continue
                if (c.isDirectory) { folders++; walk(c) } else files += c.path
            }
        }
        walk(tree)
        val kind = ProjectKind.detect(files) { p -> runCatching { engine.readFile(p) }.getOrNull() }
        projectStore.updateInfo(project.id, kind.name, files.size, folders)
        syncProjects()
    }

    private suspend fun syncProjects() {
        val list = projectStore.list()
        _state.update { s ->
            s.copy(
                projects = list,
                activeProject = list.find { it.id == s.activeProject?.id } ?: s.activeProject,
                browseProject = list.find { it.id == s.browseProject?.id } ?: s.browseProject
            )
        }
    }

    private fun markModified(projectId: String?) {
        if (projectId == null) return
        viewModelScope.launch {
            projectStore.markModified(projectId)
            syncProjects()
        }
    }

    /** Scans projects that have never been looked at (older installs) so every row gets its icon. */
    private fun refreshAllProjectInfo() {
        val pending = _state.value.projects.filter { it.kind.isBlank() }
        if (pending.isEmpty()) return
        viewModelScope.launch {
            for (p in pending) {
                val engine = engineForProject(p)
                val tree = runCatching { engine.fileTree() }.getOrNull() ?: continue
                updateProjectInfo(p, tree, engine)
            }
        }
    }

    fun openNewProject() = _state.update { it.copy(showNewProject = true) }
    fun dismissNewProject() = _state.update { it.copy(showNewProject = false) }

    /** Creates a sandbox project and scaffolds the template's files into it. */
    fun createProjectFromTemplate(name: String, template: ProjectTemplate) {
        viewModelScope.launch {
            val project = projectStore.createSandbox(name.ifBlank { template.title }, template.id)
            val engine = engineFor(project.source)
            val files = template.files(project.name)
            var written = 0
            val failures = mutableListOf<String>()
            for ((path, content) in files) {
                runCatching { engine.writeFile(path, content) }
                    .onSuccess { written++ }
                    .onFailure { failures += path }
            }
            val folders = files.keys.flatMap { path ->
                val parts = path.split('/').dropLast(1)
                (1..parts.size).map { parts.take(it).joinToString("/") }
            }.toSet().size
            projectStore.updateInfo(project.id, template.kind.name, written, folders)
            if (written > 0) projectStore.markModified(project.id)
            val fresh = projectStore.get(project.id) ?: project
            _state.update { it.copy(showNewProject = false) }
            selectProject(fresh)
            openProjectInWorkspace(fresh)
            _snackbar.emit(
                when {
                    failures.isNotEmpty() -> "Created ${project.name}, but ${failures.size} file(s) couldn't be written."
                    written == 0 -> "Created empty project ${project.name}"
                    else -> "Created ${project.name} from the ${template.title} template ($written files)"
                }
            )
        }
    }

    // ---------- Organizer: analyze, review, cleanup wizard ----------

    private fun organizerProject(): Project? {
        val s = _state.value
        return s.projects.find { it.id == s.organizerProjectId } ?: s.activeProject
    }

    fun selectOrganizerProject(project: Project) {
        _state.update {
            it.copy(organizerProjectId = project.id, analysis = null, analysisError = null, wizard = WizardState(),
                cleanupLog = emptyList(), canUndoCleanup = false, aiReviewNote = null)
        }
        lastCleanup = null
        analyzeOrganizerProject()
    }

    private fun ensureAnalysis() {
        val s = _state.value
        if (s.analyzing || s.cleanupRunning || s.wizard.phase == WizardPhase.APPLYING) return
        val project = organizerProject() ?: return
        val a = s.analysis
        if (a == null || a.projectName != project.name || a.analyzedAt < project.modifiedAt) analyzeOrganizerProject()
    }

    fun analyzeOrganizerProject() {
        val project = organizerProject() ?: return
        if (_state.value.analyzing) return
        _state.update { it.copy(analyzing = true, analysisError = null, aiReviewNote = null, organizerProjectId = project.id) }
        viewModelScope.launch { runAnalysis(project, silent = false) }
    }

    private suspend fun runAnalysis(project: Project, silent: Boolean) {
        val engine = engineForProject(project)
        try {
            val tree = engine.fileTree()
            val analysis = ProjectAnalyzer.analyze(project.name, tree) { p -> runCatching { engine.readFile(p) }.getOrNull() }
            _state.update {
                if (it.organizerProjectId == project.id) it.copy(analysis = analysis, analyzing = false, analysisError = null) else it.copy(analyzing = false)
            }
            projectStore.updateInfo(project.id, analysis.kind.name, analysis.metrics.files, analysis.metrics.folders)
            syncProjects()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(analyzing = false, analysisError = if (silent) it.analysisError else (e.message ?: "Couldn't read the project.")) }
        }
    }

    fun runAiReview() {
        val s = _state.value
        val profile = s.activeProviderProfile
        if (profile == null) {
            viewModelScope.launch { _snackbar.emit("Add or pick a provider first.") }
            openProviderPicker()
            return
        }
        val analysis = s.analysis ?: return
        val project = organizerProject() ?: return
        if (s.aiReviewRunning || s.wizard.phase != WizardPhase.CLOSED) return
        _state.update { it.copy(aiReviewRunning = true, aiReviewNote = null) }
        viewModelScope.launch {
            val tree = runCatching { engineForProject(project).fileTree() }.getOrNull()
            if (tree == null) {
                _state.update { it.copy(aiReviewRunning = false) }
                _snackbar.emit("Couldn't read the project.")
                return@launch
            }
            when (val outcome = StructureAdvisor(profile.toConfig()).review(analysis, tree)) {
                is StructureAdvisor.Outcome.Failed -> {
                    _state.update { it.copy(aiReviewRunning = false) }
                    _snackbar.emit(outcome.message)
                }
                is StructureAdvisor.Outcome.Ok -> _state.update { st ->
                    val current = st.analysis
                    if (current == null || st.organizerProjectId != project.id) st.copy(aiReviewRunning = false)
                    else st.copy(
                        aiReviewRunning = false,
                        analysis = current.copy(issues = current.issues.filter { it.source != dev.graft.app.ai.data.organizer.IssueSource.AI } + outcome.issues),
                        aiReviewNote = if (outcome.issues.isEmpty()) "The AI found nothing more to improve." else
                            "The AI suggested ${outcome.issues.size} extra change group${if (outcome.issues.size == 1) "" else "s"}."
                    )
                }
            }
        }
    }

    private fun fixableIssues(): List<StructureIssue> = _state.value.analysis?.fixableIssues.orEmpty()

    fun startWizard() {
        if (fixableIssues().isEmpty()) return
        _state.update { it.copy(wizard = WizardState(phase = WizardPhase.INTRO), cleanupLog = emptyList()) }
    }

    fun wizardBegin() = _state.update { it.copy(wizard = it.wizard.copy(phase = WizardPhase.STEP, index = 0)) }

    fun wizardDecide(accept: Boolean) {
        val issues = fixableIssues()
        _state.update { s ->
            val w = s.wizard
            val issue = issues.getOrNull(w.index) ?: return@update s
            val accepted = if (accept) w.accepted + issue.id else w.accepted - issue.id
            val next = w.index + 1
            s.copy(wizard = if (next >= issues.size) w.copy(accepted = accepted, phase = WizardPhase.REVIEW) else w.copy(accepted = accepted, index = next))
        }
    }

    fun wizardBack() {
        val issues = fixableIssues()
        _state.update { s ->
            val w = s.wizard
            s.copy(
                wizard = when {
                    w.phase == WizardPhase.REVIEW -> w.copy(phase = WizardPhase.STEP, index = (issues.size - 1).coerceAtLeast(0))
                    w.index > 0 -> w.copy(index = w.index - 1)
                    else -> w.copy(phase = WizardPhase.INTRO)
                }
            )
        }
    }

    fun wizardToggle(issueId: String) = _state.update {
        val w = it.wizard
        it.copy(wizard = w.copy(accepted = if (issueId in w.accepted) w.accepted - issueId else w.accepted + issueId))
    }

    fun wizardReview() = _state.update { it.copy(wizard = it.wizard.copy(phase = WizardPhase.REVIEW)) }

    fun closeWizard() = _state.update { it.copy(wizard = WizardState(), cleanupLog = emptyList()) }

    private var lastCleanup: Pair<String, List<ReorgAction>>? = null // projectId to journal

    fun applyWizard() {
        val s = _state.value
        val analysis = s.analysis ?: return
        val project = organizerProject() ?: return
        val actions = analysis.issues.filter { it.id in s.wizard.accepted }.flatMap { it.actions }
        if (actions.isEmpty() || s.cleanupRunning) return
        val engine = engineForProject(project)
        _state.update {
            it.copy(
                wizard = it.wizard.copy(phase = WizardPhase.APPLYING, healthBefore = analysis.healthScore, applied = 0, failed = 0),
                cleanupLog = emptyList(), cleanupRunning = true, canUndoCleanup = false
            )
        }
        viewModelScope.launch {
            val result = CleanupExecutor(engine).apply(actions) { line -> _state.update { it.copy(cleanupLog = it.cleanupLog + line) } }
            lastCleanup = project.id to result.journal
            _state.update {
                it.copy(
                    cleanupRunning = false, canUndoCleanup = result.journal.isNotEmpty(),
                    wizard = it.wizard.copy(phase = WizardPhase.DONE, applied = result.applied, failed = result.failed)
                )
            }
            afterOrganizerChange(project)
        }
    }

    fun undoCleanup() {
        val (projectId, journal) = lastCleanup ?: return
        val project = _state.value.projects.find { it.id == projectId } ?: return
        if (_state.value.cleanupRunning || journal.isEmpty()) return
        val engine = engineForProject(project)
        _state.update { it.copy(cleanupRunning = true, cleanupLog = emptyList(), canUndoCleanup = false) }
        viewModelScope.launch {
            val result = CleanupExecutor(engine).undo(journal) { line -> _state.update { it.copy(cleanupLog = it.cleanupLog + line) } }
            lastCleanup = null
            _state.update { it.copy(cleanupRunning = false, wizard = it.wizard.copy(applied = result.applied, failed = result.failed)) }
            afterOrganizerChange(project)
            _snackbar.emit("Cleanup undone (${result.applied} change${if (result.applied == 1) "" else "s"} reverted)")
        }
    }

    // ---------- Import dump: detect -> review -> import ----------

    private fun normalizeImportPath(raw: String): String =
        raw.trim().replace('\\', '/').trimStart('/').split('/').filter { it.isNotBlank() && it != "." }.joinToString("/")

    private suspend fun existingPaths(project: Project?): Set<String> {
        if (project == null) return emptySet()
        val tree = runCatching { engineForProject(project).fileTree() }.getOrNull() ?: return emptySet()
        val out = HashSet<String>()
        fun walk(n: FileNode) { for (c in n.children) { if (c.isDirectory) walk(c) else out += c.path } }
        walk(tree)
        return out
    }

    fun detectDump(raw: String) {
        viewModelScope.launch {
            val found = DumpParser.parse(raw)
            val existing = existingPaths(organizerProject())
            _state.update {
                it.copy(
                    importFiles = found.map { f -> ImportFile(f.path, f.content, f.language, guessed = f.guessed, conflict = f.path in existing) },
                    organizerPhase = OrganizerPhase.IDLE, organizerLog = emptyList(), organizerResultSummary = null
                )
            }
            if (found.isEmpty()) _snackbar.emit("No code found in that text.")
        }
    }

    private fun refreshConflicts(files: List<ImportFile>, existing: Set<String>) = files.map { it.copy(conflict = it.path in existing) }

    fun updateImportPath(index: Int, path: String) {
        viewModelScope.launch {
            val existing = existingPaths(organizerProject())
            _state.update { st ->
                st.copy(importFiles = refreshConflicts(st.importFiles.mapIndexed { i, f -> if (i == index) f.copy(path = normalizeImportPath(path), guessed = false) else f }, existing))
            }
        }
    }

    fun toggleImportFile(index: Int) = _state.update { st ->
        st.copy(importFiles = st.importFiles.mapIndexed { i, f -> if (i == index) f.copy(include = !f.include) else f })
    }

    /** Puts flat Kotlin/Java files into src/main/<kotlin|java>/<package>/ so the paste becomes a real source tree. */
    fun arrangeImportByPackage() {
        viewModelScope.launch {
            val existing = existingPaths(organizerProject())
            _state.update { st ->
                val arranged = DumpParser.arrangeByPackage(st.importFiles.map { DetectedFile(it.path, it.content, it.language, it.guessed) })
                st.copy(importFiles = refreshConflicts(st.importFiles.mapIndexed { i, f -> f.copy(path = arranged[i].path) }, existing))
            }
        }
    }

    fun clearImport() = _state.update { it.copy(importFiles = emptyList(), organizerPhase = OrganizerPhase.IDLE, organizerLog = emptyList(), organizerResultSummary = null) }

    /** Writes the ticked files into the organizer's project, or into a brand-new project when [newProjectName] is given. */
    fun confirmImport(newProjectName: String?) {
        val chosen = _state.value.importFiles.filter { it.include && normalizeImportPath(it.path).isNotBlank() }
        if (chosen.isEmpty()) {
            viewModelScope.launch { _snackbar.emit("Tick at least one file to import.") }
            return
        }
        _state.update { it.copy(organizerPhase = OrganizerPhase.WRITING, organizerLog = emptyList(), organizerResultSummary = null) }
        viewModelScope.launch {
            val project = if (!newProjectName.isNullOrBlank()) projectStore.createSandbox(newProjectName) else organizerProject()
            if (project == null) {
                _state.update { it.copy(organizerPhase = OrganizerPhase.FAILED) }
                _snackbar.emit("Pick a project first.")
                return@launch
            }
            val engine = engineFor(project.source)
            var written = 0
            var failed = 0
            for (f in chosen) {
                val path = normalizeImportPath(f.path)
                try {
                    engine.writeFile(path, f.content)
                    written++
                    _state.update { it.copy(organizerLog = it.organizerLog + LogLine("Wrote $path")) }
                } catch (e: Exception) {
                    failed++
                    _state.update { it.copy(organizerLog = it.organizerLog + LogLine("Couldn't write $path: ${e.message}", isError = true)) }
                }
            }
            if (!newProjectName.isNullOrBlank()) {
                syncProjects()
                selectProject(projectStore.get(project.id) ?: project)
            }
            _state.update {
                it.copy(
                    organizerPhase = if (written > 0) OrganizerPhase.DONE else OrganizerPhase.FAILED,
                    organizerResultSummary = "Imported $written file${if (written == 1) "" else "s"} into ${project.name}" + if (failed > 0) " ($failed failed)." else ".",
                    importFiles = if (failed == 0) emptyList() else it.importFiles
                )
            }
            afterOrganizerChange(project)
        }
    }

    // ---------- Organizer: AI reorganize (analyze -> plan with approval -> execute) ----------

    private var orgApi = mutableListOf<ChatMessage>()
    private var orgJob: Job? = null

    private val orgChannel = AgentChannel(
        apiMessages = { orgApi },
        append = { m -> _state.update { it.copy(orgMessages = it.orgMessages + m) } },
        update = { id, f -> _state.update { st -> st.copy(orgMessages = st.orgMessages.map { m -> if (m.id == id) f(m) else m }) } },
        mapAll = { f -> _state.update { it.copy(orgMessages = it.orgMessages.map(f)) } },
        tools = { ToolRegistry.organizerTools() },
        mode = { AgentMode.PLAN },
        status = { label -> _state.update { if (it.orgStatus == label) it else it.copy(orgStatus = label) } },
        running = { r -> _state.update { it.copy(orgRunning = r) } },
        error = { msg -> viewModelScope.launch { _snackbar.emit(dev.graft.app.ai.data.core.ErrorHints.friendly(msg) ?: msg.take(80)) } },
        knownPaths = { emptySet() },
        afterTools = { },
        onWrote = { markModified(organizerProject()?.id) },
        allowNudge = { false },
        progress = { _, _ -> },
        context = { },
        onFinished = {
            orgJob = null
            _state.update { it.copy(orgStatus = "Idle") }
            organizerProject()?.let { afterOrganizerChange(it) }
        }
    )

    fun startAiReorganize(instruction: String) {
        val s = _state.value
        val profile = s.activeProviderProfile
        if (profile == null) {
            viewModelScope.launch { _snackbar.emit("Add or pick a model first.") }
            openProviderPicker()
            return
        }
        val project = organizerProject() ?: return
        if (s.orgRunning || s.isAgentRunning || s.wizard.phase == WizardPhase.APPLYING) return
        val engine = engineForProject(project)
        val analysis = s.analysis
        val findings = analysis?.issues?.joinToString("\n") { "- ${it.title}: ${it.detail}" }?.take(3000)?.ifBlank { null } ?: "(no scan yet)"
        val goal = instruction.trim().ifBlank { "Analyze this project and reorganize it so it is clean and easy to navigate." }
        orgApi = mutableListOf(
            ChatMessage(role = "system", content = ToolRegistry.organizerSystemPrompt(project.name, (analysis?.kind ?: ProjectKind.OTHER).label, project.source, findings)),
            ChatMessage(role = "user", content = goal)
        )
        _state.update { it.copy(orgMessages = listOf(UiChatMessage(role = "user", text = goal)), orgStatus = "Analyzing…") }
        orgChannel.planApproved = false
        orgJob = viewModelScope.launch { makeRunner(engine).run(profile, orgChannel, null) }
    }

    fun stopAiReorganize() {
        orgJob?.cancel()
        orgJob = null
        _state.update { it.copy(orgRunning = false, orgStatus = "Stopped") }
    }

    fun resetAiReorganize() {
        if (_state.value.orgRunning) return
        orgApi = mutableListOf()
        _state.update { it.copy(orgMessages = emptyList(), orgStatus = "Idle") }
    }

    /** After the organizer changed files: refresh whatever shows that project and re-analyze it. */
    private fun afterOrganizerChange(project: Project?) {
        if (project == null) return
        markModified(project.id)
        if (project.id == _state.value.activeProject?.id) refreshWorkspace()
        if (project.id == _state.value.browseProject?.id) refreshBrowse()
        viewModelScope.launch { runAnalysis(project, silent = true) }
    }

    // ---------- Settings ----------

    fun saveCapabilities(fileReadWrite: Boolean, zip: Boolean) {
        viewModelScope.launch { settingsStore.saveCapabilities(fileReadWrite, zip) }
    }

    fun saveGenerationParams(temperature: Float, maxTokens: Int) {
        viewModelScope.launch { settingsStore.saveGenerationParams(temperature, maxTokens) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsStore.saveThemeMode(mode) }
    }

    fun currentZipFile(): File? = _state.value.lastExportedZip?.let { File(it) }
}
