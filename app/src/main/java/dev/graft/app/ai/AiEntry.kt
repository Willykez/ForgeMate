package dev.graft.app.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.graft.app.App
import dev.graft.app.ai.data.ProjectSource
import dev.graft.app.ai.ui.theme.ForgeMateTheme
import dev.graft.app.ai.viewmodel.AppViewModel
import dev.graft.app.data.GitIdentityPrefs
import dev.graft.app.git.GitConsoleInterpreter
import dev.graft.app.git.GitEngine
import dev.graft.app.git.GitResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Which repository the AI is open on, and an optional first message to send for you. */
object AiOverlay {
    var repoId by mutableStateOf<Long?>(null)
        private set
    var prompt: String? = null

    /** Opens the AI on a repository with an empty chat. Nothing is sent. */
    fun open(id: Long) { prompt = null; repoId = id }

    /** Opens the AI and sends [firstMessage] for you. Only for buttons whose label says what will be asked. */
    fun openAndAsk(id: Long, firstMessage: String) { prompt = firstMessage; repoId = id }
    fun close() { prompt = null; repoId = null }
}

/** Drawn over the whole app (not in a dialog), so the system bars and the Back button behave normally. */
@Composable
fun AiOverlayHost() {
    val id = AiOverlay.repoId ?: return
    AiAgentScreen(id) { AiOverlay.close() }
}

/** The ForgeMate AI agent, full screen, working on the folder of the selected ForgeMate repository. */
@Composable
fun AiAgentScreen(repoId: Long, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val vm: AppViewModel = viewModel()
    LaunchedEffect(repoId) {
        val repo = withContext(Dispatchers.IO) { app.repoRepository.getById(repoId) } ?: return@LaunchedEffect
        val credential = if (repo.credentialId != 0L) app.credentialRepository.getById(repo.credentialId) else null
        RepoBridge.git = { command ->
            when (val opened = GitEngine.openRepo(repo.fullSavePath)) {
                is GitResult.Error -> "Error: ${opened.message}"
                is GitResult.Success -> GitConsoleInterpreter.run(
                    opened.data, credential, GitIdentityPrefs.currentName(context), GitIdentityPrefs.currentEmail(context), command,
                ).ifBlank { "(done)" }
            }
        }
        GitHubTools.ctx = Regex("github\\.com[/:]([^/]+/[^/]+?)(\\.git)?$").find(repo.cloneUrl.trim())?.groupValues?.get(1)
            ?.let { full -> credential?.token?.let { GitHubTools.Ctx(full, it) } }
        RepoBridge.buildErrors = { RepoBridge.errorsOfLatestFailedBuild(repo.cloneUrl, credential?.token) }
        vm.openLocalRepo(repo.name, repo.fullSavePath)
        AiOverlay.prompt?.let { first ->
            AiOverlay.prompt = null
            vm.state.first { (it.activeProject?.source as? ProjectSource.AttachedFolder)?.treeUri == "file://${repo.fullSavePath}" }
            vm.newChat()
            vm.sendMessage(first)
        }
    }
    DisposableEffect(Unit) { onDispose { RepoBridge.git = null; RepoBridge.buildErrors = null; GitHubTools.ctx = null } }
    // Registered first, so the agent's own Back handling (drawer, tabs, open files) wins; this is the last resort.
    BackHandler(onBack = onClose)
    ForgeMateTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { ForgeMateApp(vm, onExit = onClose) }
    }
}
