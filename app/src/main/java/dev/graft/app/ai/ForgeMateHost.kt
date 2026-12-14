package dev.graft.app.ai

import androidx.compose.material.icons.filled.Close
import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.graft.app.ai.ui.components.ForgeMateMark
import dev.graft.app.ai.ui.theme.SuccessGreen
import android.content.Intent
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.documentfile.provider.DocumentFile
import dev.graft.app.ai.data.AppTab
import dev.graft.app.ai.data.SettingsStore
import dev.graft.app.ai.data.ThemeMode
import dev.graft.app.ai.ui.components.FileTreeBottomSheet
import dev.graft.app.ai.ui.components.NewProjectSheet
import dev.graft.app.ai.data.organizer.WizardPhase
import dev.graft.app.ai.viewmodel.AppUiState
import dev.graft.app.ai.ui.components.HistorySidebarContent
import dev.graft.app.ai.ui.components.ProjectPickerSheet
import dev.graft.app.ai.ui.components.ModelPickerSheet
import dev.graft.app.ai.ui.components.ProviderEditorSheet
import dev.graft.app.ai.ui.screens.ChatScreen
import dev.graft.app.ai.ui.screens.HistoryScreen
import dev.graft.app.ai.ui.screens.SettingsScreen
import dev.graft.app.ai.ui.screens.WorkspaceScreen
import dev.graft.app.ai.ui.theme.ForgeMateTheme
import dev.graft.app.ai.viewmodel.AppViewModel
import kotlinx.coroutines.launch

/** Width, in dp, past which we treat the device as wide enough for a side-by-side layout. */
private const val WIDE_LAYOUT_BREAKPOINT_DP = 840

/** Two back-presses within this window on the Chat tab exits the app. */
private const val EXIT_CONFIRM_WINDOW_MS = 2000L

private fun shareText(context: android.content.Context, text: String) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(android.content.Intent.EXTRA_TEXT, text)
        putExtra(android.content.Intent.EXTRA_SUBJECT, "ForgeMate AI chat")
    }
    context.startActivity(android.content.Intent.createChooser(send, "Share chat"))
}

@Composable
fun ForgeMateApp(viewModel: AppViewModel, onExit: () -> Unit = {}) {
    val shareContext = androidx.compose.ui.platform.LocalContext.current
    val state by viewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val isWide = LocalConfiguration.current.screenWidthDp >= WIDE_LAYOUT_BREAKPOINT_DP
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    LaunchedEffect(Unit) {
        viewModel.snackbar.collect { message -> if (message.isNotBlank()) snackbarHostState.showSnackbar(message) }
    }

    // Keep the drawer and the ViewModel's notion of "sidebar open" in sync in both directions —
    // a swipe-to-close or scrim tap changes drawerState directly without going through us.
    // History lives in the History tab only; there is no side drawer any more.
    LaunchedEffect(state.showHistorySidebar) { if (state.showHistorySidebar) viewModel.dismissHistorySidebar() }

    // Back priority, most-specific first: close the drawer, then leave a non-Chat tab, then
    // require a confirming second press to actually exit from Chat.
    if (drawerState.isOpen) {
        BackHandler { scope.launch { drawerState.close() } }
    } else if (state.currentTab == AppTab.WORKSPACE && state.browseProject != null) {
        // Inside a project folder: back closes the open file first, then the folder.
        BackHandler { viewModel.browseBack() }
    } else if (state.currentTab == AppTab.ORGANIZER && state.wizard.phase in setOf(WizardPhase.INTRO, WizardPhase.STEP, WizardPhase.REVIEW)) {
        // Mid-wizard: back steps backwards (and leaves the wizard from the first screen).
        BackHandler { if (state.wizard.phase == WizardPhase.INTRO) viewModel.closeWizard() else viewModel.wizardBack() }
    } else if (state.currentTab != AppTab.CHAT) {
        BackHandler { viewModel.selectTab(AppTab.CHAT) }
    } else {
        var lastBackPressAt by remember { mutableLongStateOf(0L) }
        // Back from Chat leaves the AI and returns to the repository (it used to close the whole app).
        BackHandler { onExit() }
        val activity = context as? Activity
        BackHandler(enabled = false) {
            val now = System.currentTimeMillis()
            if (now - lastBackPressAt < EXIT_CONFIRM_WINDOW_MS) {
                activity?.finish()
            } else {
                lastBackPressAt = now
                scope.launch { snackbarHostState.showSnackbar("Press back again to exit") }
            }
        }
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importZip(uri)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val name = DocumentFile.fromTreeUri(context, uri)?.name ?: "Attached folder"
            viewModel.attachFolderAsProject(uri, name)
        }
    }

    val tabs = listOf(
        AppTab.CHAT to Icons.Default.Chat,
        AppTab.WORKSPACE to Icons.Default.Folder,
        AppTab.HISTORY to Icons.Default.History,
        AppTab.SETTINGS to Icons.Default.Settings
    )

    val activeProfile = state.activeProviderProfile
    val providerStatusLabel = activeProfile?.let { "${it.name} · ${it.model}" } ?: "No provider configured"
    val isProviderReady = activeProfile != null && (activeProfile.apiKey.isNotBlank() || SettingsStore.isKeylessLocal(activeProfile.baseUrl))

    run {
        Scaffold(
            modifier = Modifier.imePadding(), // keeps the chat input bar (and message list) above the keyboard
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data ->
                    // A slim pill instead of the stock full-width inverse box: short status notes only.
                    androidx.compose.material3.Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shadowElevation = 6.dp,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp)
                    ) {
                        androidx.compose.material3.Text(
                            data.visuals.message.take(90),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }
            },
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ForgeMateMark(size = 28.dp)
                            Column {
                                Text(
                                    if (state.currentTab == AppTab.CHAT) "ForgeMate AI" else state.currentTab.label,
                                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                                )
                                if (state.currentTab == AppTab.CHAT) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Box(Modifier.size(6.dp).background(if (isProviderReady) SuccessGreen else MaterialTheme.colorScheme.error, CircleShape))
                                        Text(
                                            state.activeProject?.name ?: "Connect a project to begin",
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onExit) {
                            Icon(Icons.Default.Close, contentDescription = "Back to repository")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.background
                    ),
                    actions = {
                        if (state.currentTab == AppTab.CHAT) {
                            // The model chip: change models without leaving the conversation.
                            activeProfile?.let { profile ->
                                AssistChip(
                                    onClick = viewModel::openProviderPicker,
                                    label = { Text(profile.model, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp)) },
                                    leadingIcon = {
                                        Box(Modifier.size(8.dp).background(if (isProviderReady) SuccessGreen else MaterialTheme.colorScheme.primary, CircleShape))
                                    }
                                )
                            } ?: AssistChip(onClick = viewModel::openProviderPicker, label = { Text("Add model") })
                            if (state.messages.isNotEmpty()) {
                                IconButton(onClick = {
                                    val markdown = dev.graft.app.ai.data.ChatExport.toMarkdown(state.messages, state.activeProject?.name)
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, markdown)
                                        putExtra(Intent.EXTRA_SUBJECT, "ForgeMate AI conversation")
                                    }
                                    context.startActivity(Intent.createChooser(send, "Share conversation"))
                                }) { Icon(Icons.Default.Share, contentDescription = "Share conversation") }
                            }
                            IconButton(onClick = { viewModel.newChat() }) {
                                Icon(Icons.Default.Add, contentDescription = "New chat")
                            }
                        }
                    }
                )
            },
            bottomBar = {
                dev.graft.app.ui.navigation.LiquidTabBar(
                    tabs = tabs.map { (tab, icon) -> icon to tab.label },
                    selectedIndex = tabs.indexOfFirst { it.first == state.currentTab }.coerceAtLeast(0),
                    badges = emptyList(),
                    onSelect = { viewModel.selectTab(tabs[it].first) },
                )
            }
        ) { padding ->
            Row(Modifier.padding(padding).fillMaxSize()) {
                if (isWide) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.background) {
                        tabs.forEach { (tab, icon) ->
                            NavigationRailItem(
                                selected = state.currentTab == tab,
                                onClick = { viewModel.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }
                }

                if (isWide && state.currentTab == AppTab.CHAT) {
                    Row(Modifier.fillMaxSize()) {
                        Row(Modifier.weight(0.58f)) {
                            ChatScreen(
                                state = state, onSend = viewModel::sendMessage, onStop = viewModel::stopAgent, onRetry = viewModel::retryLastTurn, onAnswerQuestion = viewModel::answerQuestion, onEditResend = viewModel::editAndResend,
                                onOpenProjectPicker = viewModel::openProjectPicker,
                                onOpenProviderPicker = viewModel::openProviderPicker,
                                onOpenFileTree = viewModel::openFileTreeSheet,
                                onContinue = viewModel::continueTurn, onUndo = viewModel::undoRun,
                                onSetMode = viewModel::setAgentMode, onSetThinking = viewModel::setThinkingLevel,
                                onShareChat = { shareText(shareContext, viewModel.exportChatMarkdown()) }
                            )
                        }
                        Row(Modifier.weight(0.42f)) {
                            WorkspaceHost(state, viewModel, onAttachFolder = { folderPicker.launch(null) }, onImportZip = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) })
                        }
                    }
                } else {
                    Row(Modifier.fillMaxSize()) {
                        when (state.currentTab) {
                            AppTab.CHAT -> ChatScreen(
                                state = state, onSend = viewModel::sendMessage, onStop = viewModel::stopAgent, onRetry = viewModel::retryLastTurn, onAnswerQuestion = viewModel::answerQuestion, onEditResend = viewModel::editAndResend,
                                onOpenProjectPicker = viewModel::openProjectPicker,
                                onOpenProviderPicker = viewModel::openProviderPicker,
                                onOpenFileTree = viewModel::openFileTreeSheet,
                                onContinue = viewModel::continueTurn, onUndo = viewModel::undoRun,
                                onSetMode = viewModel::setAgentMode, onSetThinking = viewModel::setThinkingLevel,
                                onShareChat = { shareText(shareContext, viewModel.exportChatMarkdown()) }
                            )
                            AppTab.WORKSPACE -> WorkspaceHost(state, viewModel, onAttachFolder = { folderPicker.launch(null) }, onImportZip = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) })
                            AppTab.ORGANIZER -> Unit
                            AppTab.HISTORY -> HistoryScreen(
                                sessions = state.sessionSummaries.filter { it.projectId == state.activeProject?.id || (it.projectId == null && it.projectLabel == state.activeProject?.name) }, onOpen = viewModel::loadSession, onDelete = viewModel::deleteSession,
                                activeSessionId = state.sessionId
                            )
                            AppTab.SETTINGS -> SettingsScreen(
                                settings = state.settings,
                                activeProject = state.activeProject,
                                providers = state.providers,
                                activeProviderId = state.activeProviderProfile?.id,
                                activeModelId = state.activeProviderProfile?.model,
                                onSaveCapabilities = viewModel::saveCapabilities,
                                onSaveGeneration = viewModel::saveGenerationParams,
                                onOpenProjectPicker = viewModel::openProjectPicker,
                                onSetThemeMode = viewModel::setThemeMode,
                                onSelectModel = viewModel::selectModel,
                                onAddProvider = { viewModel.requestAddProvider() },
                                onEditProvider = viewModel::requestEditProvider,
                                onDeleteProvider = viewModel::deleteProvider,
                                onToggleProvider = viewModel::setProviderEnabled,
                                onToggleModel = viewModel::setModelEnabled,
                                onSaveInstructions = viewModel::saveCustomInstructions,
                                onSetAgentMode = viewModel::setAgentMode,
                                onSetThinking = viewModel::setThinkingLevel
                            )
                        }
                    }
                }
            }
        }
    }

    if (state.showProjectPicker) {
        ProjectPickerSheet(
            projects = state.projects,
            activeProjectId = state.activeProject?.id,
            onSelect = { project -> viewModel.selectProject(project) },
            onCreateSandbox = viewModel::createSandboxProject,
            onAttachFolder = { folderPicker.launch(null) },
            onRename = viewModel::renameProject,
            onDelete = viewModel::deleteProject,
            onDismiss = viewModel::dismissProjectPicker
        )
    }

    if (state.showNewProject) {
        NewProjectSheet(
            onCreate = { name, template -> viewModel.createProjectFromTemplate(name, template) },
            onDismiss = viewModel::dismissNewProject
        )
    }

    if (state.showProviderPicker) {
        ModelPickerSheet(
            providers = state.providers,
            activeProviderId = state.activeProviderProfile?.id,
            activeModelId = state.activeProviderProfile?.model,
            onSelect = viewModel::selectModel,
            onManage = { viewModel.dismissProviderPicker(); viewModel.selectTab(AppTab.SETTINGS) },
            onAddProvider = { viewModel.requestAddProvider() },
            onDismiss = viewModel::dismissProviderPicker
        )
    }

    if (state.showProviderForm) {
        ProviderEditorSheet(
            editing = state.providerFormEditing,
            presetIndex = state.providerFormPreset,
            discovering = state.discoveringModels,
            discovered = state.discoveredModels,
            discoveryError = state.discoveryError,
            latencyMs = state.discoveryLatencyMs,
            onFetchModels = viewModel::fetchModels,
            onSave = viewModel::saveProvider,
            onDismiss = viewModel::dismissProviderForm
        )
    }

    if (state.showFileTreeSheet) {
        FileTreeBottomSheet(
            root = state.fileTree,
            onReadFile = { path -> viewModel.readFileContent(path) },
            onDismiss = viewModel::dismissFileTreeSheet
        )
    }
}


/** Connects the Workspace screen to the view model. */
@Composable
private fun WorkspaceHost(state: AppUiState, viewModel: AppViewModel, onAttachFolder: () -> Unit, onImportZip: () -> Unit) {
    WorkspaceScreen(
        state = state,
        onOpenProject = viewModel::openProjectInWorkspace,
        onCloseProject = viewModel::closeProjectInWorkspace,
        onUseInChat = { project -> viewModel.selectProject(project) },
        onOrganize = { project -> viewModel.selectOrganizerProject(project); viewModel.selectTab(AppTab.ORGANIZER) },
        onNewProject = viewModel::openNewProject,
        onAttachFolder = onAttachFolder,
        onRenameProject = viewModel::renameProject,
        onDeleteProject = viewModel::deleteProject,
        onRefresh = viewModel::refreshBrowse,
        onOpenFile = viewModel::openFile,
        onClosePreview = viewModel::closeFilePreview,
        onRename = viewModel::renameFile,
        onDelete = viewModel::deleteFile,
        onZip = viewModel::zipWorkspace,
        onNavigate = viewModel::setBrowsePath,
        onExport = viewModel::exportProject,
        onImportZip = onImportZip
    )
}

/** Connects the Organizer screen (overview, Cleanup Wizard, import) to the view model. */

