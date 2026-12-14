package dev.graft.app.ai.ui.screens

import androidx.compose.foundation.BorderStroke
import dev.graft.app.ai.ui.components.SlashCommand
import dev.graft.app.ai.ui.components.SLASH_COMMANDS
import dev.graft.app.ai.data.AgentMode
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.graft.app.ai.data.ProjectSource
import dev.graft.app.ai.data.SettingsStore
import dev.graft.app.ai.ui.components.AssistantGroup
import dev.graft.app.ai.ui.components.AssistantTurn
import dev.graft.app.ai.ui.components.UserBubble
import dev.graft.app.ai.ui.components.UserTurn
import dev.graft.app.ai.ui.components.groupTurns
import dev.graft.app.ai.ui.components.ChatInputBar
import dev.graft.app.ai.ui.components.MentionPopup
import dev.graft.app.ai.ui.components.ProviderBadge
import dev.graft.app.ai.viewmodel.AppUiState
import kotlinx.coroutines.launch

private data class HeroSuggestion(val icon: ImageVector, val title: String, val subtitle: String, val prompt: String)

private val HERO_SUGGESTIONS = listOf(
    HeroSuggestion(Icons.Default.Search, "Explain the codebase", "Map structure & flow", "/explain"),
    HeroSuggestion(Icons.Default.BugReport, "Review & find bugs", "Ranked by impact", "/review"),
    HeroSuggestion(Icons.Default.AutoAwesome, "Add a feature", "Planned, then built", "Plan this feature first, then implement it end to end: "),
    HeroSuggestion(Icons.Default.Edit, "Write tests", "Match your tooling", "/tests")
)

private data class QuickChip(val label: String, val prompt: String)

private val QUICK_CHIPS = listOf(
    QuickChip("🔎 Review", SLASH_COMMANDS[0].prompt),
    QuickChip("🐞 Fix a bug", SLASH_COMMANDS[1].prompt),
    QuickChip("🧪 Tests", SLASH_COMMANDS[2].prompt),
    QuickChip("📖 README", SLASH_COMMANDS[5].prompt),
    QuickChip("🧹 Refactor", SLASH_COMMANDS[4].prompt)
)

/** Where an active "@" mention starts and what's been typed after it, or null if none is active. */
private data class MentionState(val atIndex: Int, val query: String)

private fun findActiveMention(value: TextFieldValue): MentionState? {
    val cursor = value.selection.end
    if (cursor <= 0) return null
    val upto = value.text.substring(0, cursor)
    val at = upto.lastIndexOf('@')
    if (at < 0) return null
    if (at > 0 && !upto[at - 1].isWhitespace()) return null
    val query = upto.substring(at + 1)
    if (query.contains(' ') || query.contains('\n')) return null
    return MentionState(at, query)
}

@Composable
fun ChatScreen(
    state: AppUiState,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onAnswerQuestion: (String) -> Unit = {},
    onEditResend: (String, String) -> Unit = { _, _ -> },
    onOpenProjectPicker: () -> Unit,
    onOpenProviderPicker: () -> Unit,
    onOpenFileTree: () -> Unit,
    onContinue: () -> Unit = {},
    onUndo: (String) -> Unit = {},
    onSetMode: (AgentMode) -> Unit = {},
    onSetThinking: (String) -> Unit = {},
    onShareChat: () -> Unit = {}
) {
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // One "turn" = a user message, or ALL consecutive assistant rounds merged into one reply.
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    val turns = remember(state.messages) { groupTurns(state.messages) }
    val pendingAssistant = state.isAgentRunning && turns.lastOrNull() is UserTurn
    val bottomIndex = turns.size + if (pendingAssistant) 1 else 0 // index of the 1dp spacer at the end

    // Follow the stream only while the user hasn't scrolled away from the bottom.
    var follow by remember { mutableStateOf(true) }
    val atBottom by remember { derivedStateOf { !listState.canScrollForward } }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> { follow = false }
                is DragInteraction.Stop, is DragInteraction.Cancel -> { if (!listState.canScrollForward) follow = true }
                else -> Unit
            }
        }
    }
    LaunchedEffect(atBottom) { if (atBottom) follow = true }

    // Changes whenever the newest message grows: more text, or more code streamed into a file card.
    val tailSignature = state.messages.lastOrNull()?.let { m ->
        m.text.length + m.toolChips.sumOf { (it.content?.length ?: 0) + it.status.ordinal + 1 }
    } ?: 0
    LaunchedEffect(state.messages.size, tailSignature, state.isAgentRunning) {
        if (state.messages.isEmpty()) return@LaunchedEffect
        if (state.messages.last().role == "user") follow = true // sending always jumps to the bottom
        if (follow) listState.scrollToItem(bottomIndex)
    }

    val mention = remember(draft.text, draft.selection) { findActiveMention(draft) }
    val mentionResults = remember(mention, state.projectFilePaths) {
        if (mention == null) emptyList()
        else state.projectFilePaths.filter { it.contains(mention.query, ignoreCase = true) }.take(8)
    }

    fun pickMention(path: String) {
        val m = mention ?: return
        val newText = draft.text.substring(0, m.atIndex) + "@" + path + " " + draft.text.substring(draft.selection.end)
        val newCursor = m.atIndex + path.length + 2
        draft = TextFieldValue(newText, TextRange(newCursor))
    }

    Column(Modifier.fillMaxSize()) {
        if (state.messages.isEmpty()) {
            EmptyChatHint(modifier = Modifier.weight(1f), onSuggestionSelected = { p -> val t = SLASH_COMMANDS.firstOrNull { it.command == p }?.prompt ?: p; draft = TextFieldValue(t, TextRange(t.length)) })
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    items(turns, key = { it.key }) { turn ->
                        when (turn) {
                            is UserTurn -> UserBubble(
                                turn.message.text,
                                onEdit = if (state.isAgentRunning) null else ({ editing = turn.message.id to turn.message.text }),
                                showEditButton = turn.key == turns.lastOrNull { it is UserTurn }?.key
                            )
                            is AssistantGroup -> {
                                val isLastTurn = turn.key == turns.last().key
                                AssistantTurn(
                                    messages = turn.messages,
                                    isActive = isLastTurn && state.isAgentRunning,
                                    canRetry = isLastTurn && !state.isAgentRunning,
                                    onRetry = onRetry,
                                    onAnswer = onAnswerQuestion,
                                    runInfo = state.runInfos[turn.messages.first().id],
                                    onUndo = { onUndo(turn.messages.first().id) },
                                    canContinue = isLastTurn && !state.isAgentRunning,
                                    onContinue = onContinue,
                                    progressText = if (state.agentFilesTouched > 0) "step ${state.agentStep} · ${state.agentFilesTouched} file${if (state.agentFilesTouched == 1) "" else "s"}" else "step ${state.agentStep}"
                                )
                            }
                        }
                    }
                    if (pendingAssistant) {
                        item(key = "pending") {
                            AssistantTurn(messages = emptyList(), isActive = true, canRetry = false, onRetry = onRetry, onAnswer = onAnswerQuestion)
                        }
                    }
                    item(key = "bottom") { Spacer(Modifier.height(1.dp)) }
                }

                // A plain `if`, not AnimatedVisibility: inside a Box that is itself inside a Column,
                // AnimatedVisibility resolves to the Column-scoped overload and fails to compile.
                if (!atBottom && !follow) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable {
                                follow = true
                                scope.launch { listState.animateScrollToItem(bottomIndex) }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = "Jump to latest", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        val profile = state.activeProviderProfile
        val providerLabel = profile?.let { SettingsStore.providerLabel(it.baseUrl) } ?: "No provider"
        val isReady = profile != null && (profile.apiKey.isNotBlank() || SettingsStore.isKeylessLocal(profile.baseUrl))

        val slash = remember(draft.text) {
            if (draft.text.startsWith("/") && !draft.text.contains(' ')) SLASH_COMMANDS.filter { it.command.startsWith(draft.text, ignoreCase = true) } else emptyList()
        }
        if (mention != null) {
            MentionPopup(query = mention.query, results = mentionResults, onPick = ::pickMention)
        } else if (slash.isNotEmpty()) {
            SlashRow(slash) { cmd -> draft = TextFieldValue(cmd.prompt, TextRange(cmd.prompt.length)) }
        } else if (state.messages.isEmpty() && !state.isAgentRunning) {
            QuickChipsRow(onPick = { draft = TextFieldValue(it, TextRange(it.length)) })
        }

        ChatInputBar(
            value = draft,
            onValueChange = { draft = it },
            onSend = { onSend(draft.text); draft = TextFieldValue("") },
            onStop = onStop,
            isRunning = state.isAgentRunning,
            mode = state.settings?.agentMode ?: AgentMode.AUTO,
            onMode = onSetMode,
            thinking = state.settings?.thinkingLevel ?: "auto",
            onThinking = onSetThinking,
            modelLabel = profile?.model ?: "Add a model",
            modelReady = isReady,
            onPickModel = onOpenProviderPicker,
            contextTokens = state.contextTokens,
            onMention = {
                val t = draft.text
                val ins = if (t.isEmpty() || t.last().isWhitespace()) "@" else " @"
                draft = TextFieldValue(t + ins, TextRange((t + ins).length))
            },
            topStrip = {
                Row(Modifier.padding(start = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProjectChip(
                        name = state.activeProject?.name ?: "Pick a project",
                        isAttached = state.activeProject?.source is ProjectSource.AttachedFolder,
                        onClick = onOpenProjectPicker
                    )
                    IconButton(onClick = onOpenFileTree, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.AccountTree, contentDescription = "Project files", modifier = Modifier.size(18.dp))
                    }
                }
            }
        )
    }

    editing?.let { (id, original) ->
        var draft by remember(id) { mutableStateOf(original) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit & resend") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "Everything after this message is removed from the chat. Files already written stay as they are.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(enabled = draft.isNotBlank(), onClick = { editing = null; onEditResend(id, draft) }) { Text("Resend") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SlashRow(commands: List<SlashCommand>, onPick: (SlashCommand) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (c in commands) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.clickable { onPick(c) }
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(c.command, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(c.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun QuickChipsRow(onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (chip in QUICK_CHIPS) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.clickable { onPick(chip.prompt) }
            ) {
                Text(
                    chip.label,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun ProjectChip(name: String, isAttached: Boolean, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                if (isAttached) Icons.Default.FolderOpen else Icons.Default.Folder,
                contentDescription = null,
                modifier = Modifier.size(13.dp)
            )
            Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ExpandMore, contentDescription = "Switch project", modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun EmptyChatHint(modifier: Modifier = Modifier, onSuggestionSelected: (String) -> Unit) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
        ) {
            Row(
                Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                Text("FORGEMATE AI  ·  CODING AGENT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        Text(
            "Build better software,\nright from your repository.",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 18.dp)
        )
        Text(
            "Ask questions, trace bugs, plan changes, and let ForgeMate work through your code with you.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 9.dp, bottom = 22.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                Text("@", Modifier.padding(horizontal = 7.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Text("Reference files", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                Text("/", Modifier.padding(horizontal = 7.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Text("Run commands", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            "START WITH A TASK",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 26.dp, bottom = 10.dp)
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth().height(218.dp),
            userScrollEnabled = false
        ) {
            items(HERO_SUGGESTIONS) { suggestion ->
                HeroCard(suggestion) { onSuggestionSelected(suggestion.prompt) }
            }
        }
    }
}

@Composable
private fun HeroCard(suggestion: HeroSuggestion, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.85f)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Column(Modifier.padding(14.dp)) {
            Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), shape = RoundedCornerShape(11.dp)) {
                Icon(suggestion.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(8.dp).size(18.dp))
            }
            Text(suggestion.title, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text(
                suggestion.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}
