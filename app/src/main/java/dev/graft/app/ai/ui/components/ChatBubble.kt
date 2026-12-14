package dev.graft.app.ai.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.graft.app.ai.data.ToolChip
import dev.graft.app.ai.data.ToolStatus
import dev.graft.app.ai.data.UiChatMessage
import dev.graft.app.ai.data.core.ErrorHints
import dev.graft.app.ai.viewmodel.RunInfo
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.text.font.FontFamily
import dev.graft.app.ai.ui.markdown.MarkdownText
import dev.graft.app.ai.ui.markdown.UserMessageText
import dev.graft.app.ai.ui.markdown.containsCodeFence
import dev.graft.app.ai.ui.theme.ErrorRed
import dev.graft.app.ai.ui.theme.SuccessGreen
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------------------------
// Turns
// ---------------------------------------------------------------------------------------------

/**
 * The agent loop streams one assistant message per round (comment + tool calls, comment + tool
 * calls, ..., final summary). Shown as separate messages they looked like a dozen replies with a
 * dozen copy buttons and big gaps. A "turn" glues all consecutive assistant messages back into
 * the single reply the user actually perceives.
 */
sealed interface ChatTurn {
    val key: String
}

data class UserTurn(val message: UiChatMessage) : ChatTurn {
    override val key: String get() = message.id
}

data class AssistantGroup(val messages: List<UiChatMessage>) : ChatTurn {
    override val key: String get() = messages.first().id
}

fun groupTurns(messages: List<UiChatMessage>): List<ChatTurn> {
    val turns = mutableListOf<ChatTurn>()
    var run = mutableListOf<UiChatMessage>()
    for (m in messages) {
        if (m.role == "user") {
            if (run.isNotEmpty()) {
                turns += AssistantGroup(run)
                run = mutableListOf()
            }
            turns += UserTurn(m)
        } else {
            run += m
        }
    }
    if (run.isNotEmpty()) turns += AssistantGroup(run)
    return turns
}

// ---------------------------------------------------------------------------------------------
// Sender bubble
// ---------------------------------------------------------------------------------------------

/**
 * The user's message: a right-aligned bubble with a soft accent gradient and a squared-off tail.
 * It hugs short text instead of always stretching to 86% width, widens to full width when the
 * message contains pasted code (shown as a real code card), and picks out @file mentions.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun UserBubble(text: String, modifier: Modifier = Modifier, onEdit: (() -> Unit)? = null, showEditButton: Boolean = false) {
    val hasCode = remember(text) { containsCodeFence(text) }
    var menuOpen by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val primary = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Read maxWidth here: inside Row { } the BoxWithConstraints scope is no longer reachable.
        val available = maxWidth
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier
                        .widthIn(max = if (hasCode) available else available * 0.88f)
                        .then(if (hasCode) Modifier.fillMaxWidth() else Modifier)
                        .clip(shape)
                        .background(Brush.linearGradient(listOf(primary.copy(alpha = 0.20f), primary.copy(alpha = 0.09f))))
                        .border(1.dp, primary.copy(alpha = 0.28f), shape)
                        .combinedClickable(onClick = {}, onLongClick = { menuOpen = true })
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    UserMessageText(text)
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Copy") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                            onClick = { menuOpen = false; clipboard.setText(AnnotatedString(text)) }
                        )
                        if (onEdit != null) {
                            DropdownMenuItem(
                                text = { Text("Edit & resend") },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                onClick = { menuOpen = false; onEdit() }
                            )
                        }
                    }
                }
            }
            if (showEditButton && onEdit != null) {
                Text(
                    "Edit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onEdit).padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Assistant turn
// ---------------------------------------------------------------------------------------------

/**
 * One assistant reply, however many rounds the agent took. Everything in it is tightly spaced
 * (6dp): the short comment the AI makes before a file, the file's code card, the next comment...
 * Comments are plain text with no copy button; a single Copy / Retry row appears once at the end
 * of the turn.
 *
 * [messages] may be empty: that's the instant between the user sending and the first token.
 */
@Composable
fun AssistantTurn(
    messages: List<UiChatMessage>,
    isActive: Boolean,
    canRetry: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onAnswer: (String) -> Unit = {},
    showActions: Boolean = true,
    runInfo: RunInfo? = null,
    onUndo: () -> Unit = {},
    canContinue: Boolean = false,
    onContinue: () -> Unit = {},
    progressText: String? = null
) {
    val last = messages.lastOrNull()
    val hasError = messages.any { it.isError }
    val stopped = messages.any { it.isStopped }
    val copyText = messages.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")

    // Progress must never go silent while the agent is working. A comment ("Now I'll update the
    // files:") followed by seconds of nothing, while the model prepares the file, used to look frozen.
    // So the indicator shows whenever nothing visibly changed for a moment and no tool is running.
    val toolBusy = last != null && last.toolChips.any { it.status == ToolStatus.RUNNING }
    val activity = last?.let { m -> m.text.length + m.reasoning.length + m.toolChips.sumOf { (it.content?.length ?: 0) + it.status.ordinal + 1 } } ?: 0
    var quiet by remember { mutableStateOf(false) }
    LaunchedEffect(isActive, activity, toolBusy) {
        quiet = false
        if (isActive && !toolBusy) {
            delay(1100)
            quiet = true
        }
    }
    val hasWorkedYet = messages.any { it.toolChips.isNotEmpty() || it.text.isNotBlank() }
    val showThinking = isActive && !toolBusy && (quiet || last == null || (last.text.isBlank() && last.toolChips.isEmpty()))

    Column(
        modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AssistantHeader(isActive, messages.firstNotNullOfOrNull { it.modelLabel }, if (isActive) progressText else null)

        // Reads, lists and searches fold into ONE collapsible "Explored" line, even when the agent does them
        // one per round (so each lives in a different message). Text, reasoning, edits, questions and errors
        // end the run. While files are still being read the line shows live progress.
        val quietRun = ArrayList<ToolChip>()
        for (m in messages) {
            if (m.reasoning.isNotBlank()) {
                FlushQuiet(quietRun)
                ReasoningRow(m.reasoning, live = m.isStreaming && m.text.isBlank() && m.toolChips.isEmpty())
            }
            if (m.text.isNotBlank()) {
                FlushQuiet(quietRun)
                // Text that leads into tool calls is a "comment" (e.g. "Creating the cart model"):
                // slightly softer than a final answer so the code cards stay the focus.
                val isComment = m.toolChips.isNotEmpty()
                val textColor = if (isComment) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                else MaterialTheme.colorScheme.onSurface
                CompositionLocalProvider(LocalContentColor provides textColor) {
                    MarkdownText(m.text, isStreaming = m.isStreaming)
                }
            }
            for (chip in m.toolChips) {
                if (isQuietTool(chip.toolName) && chip.status != ToolStatus.ERROR) {
                    quietRun += chip
                } else {
                    FlushQuiet(quietRun)
                    ActionCard(chip, onAnswer = onAnswer)
                }
            }
            if (m.notice != null || m.isError) FlushQuiet(quietRun)
            m.notice?.let { Notice(it) }
            if (m.isError) ErrorCard(m.errorMessage)
        }
        FlushQuiet(quietRun)

        if (stopped && !isActive) StoppedNote()
        if (!isActive && runInfo != null) RunSummary(runInfo, onUndo)
        if (showThinking) ThinkingIndicator(if (hasWorkedYet) WORKING_PHRASES else THINKING_PHRASES)

        if (showActions && !isActive && messages.isNotEmpty()) {
            TurnActions(
                copyText = copyText,
                canRetry = canRetry,
                emphasizeRetry = hasError || stopped,
                onRetry = onRetry,
                canContinue = canContinue && (hasError || stopped),
                onContinue = onContinue
            )
        }
    }
}

/** Draws the pending run of reads/lists/searches as one collapsed group, then empties it. */
@Composable
private fun FlushQuiet(run: MutableList<ToolChip>) {
    if (run.isEmpty()) return
    ExploredGroup(run.toList())
    run.clear()
}

@Composable
private fun AssistantHeader(isActive: Boolean, modelLabel: String?, progress: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary))),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(12.dp))
        }
        Text("ForgeMate", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        if (!modelLabel.isNullOrBlank()) {
            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
                Text(
                    modelLabel, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        if (isActive) PulsingDot(MaterialTheme.colorScheme.primary)
        if (isActive && progress != null) {
            Text(progress, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Changed 3 files · 12s" with a one-tap Undo that reverts every change of the run. */
@Composable
private fun RunSummary(info: RunInfo, onUndo: () -> Unit) {
    val secs = (info.elapsedMs / 1000).coerceAtLeast(1)
    val time = if (secs >= 60) "${secs / 60}m ${secs % 60}s" else "${secs}s"
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Text(
                (if (info.undone) "Undone · " else "") + "${info.files} file${if (info.files == 1) "" else "s"} changed · $time",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp).weight(1f)
            )
            if (info.checkpointId != null && !info.undone) {
                ActionPill(Icons.Default.History, "Undo", MaterialTheme.colorScheme.primary, emphasized = true, onClick = onUndo)
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String?) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    var showRaw by remember { mutableStateOf(false) }
    val hint = remember(message) { ErrorHints.friendly(message) }
    Surface(
        color = ErrorRed.copy(alpha = 0.10f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ErrorOutline, null, tint = ErrorRed, modifier = Modifier.size(18.dp))
                Text("Something went wrong", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = ErrorRed, modifier = Modifier.weight(1f))
                if (!message.isNullOrBlank()) {
                    ActionPill(
                        if (copied) Icons.Default.Check else Icons.Default.ContentCopy, if (copied) "Copied" else "Copy error",
                        if (copied) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    ) { clipboard.setText(AnnotatedString(message)); copied = true }
                }
            }
            Text(
                hint ?: message?.takeIf { it.isNotBlank() }?.take(240) ?: "The request didn't finish. You can try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (hint != null && !message.isNullOrBlank()) {
                Text(
                    if (showRaw) "Hide details" else "Show details",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { showRaw = !showRaw }
                )
                if (showRaw) SelectionContainer {
                    Text(message, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** A thinking model's reasoning, tucked away: one line while it thinks, expandable afterwards. Never part of the answer. */
@Composable
private fun ReasoningRow(reasoning: String, live: Boolean) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
            Text(if (live) "Thinking…" else "Thought process", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp).rotate(if (open) 180f else 0f))
        }
        if (open || live) {
            Text(
                reasoning.trim().let { if (live && !open) it.takeLast(200) else it },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = if (open) Int.MAX_VALUE else 2,
                modifier = Modifier.padding(start = 20.dp)
            )
        }
    }
}

@Composable
private fun Notice(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Default.Refresh, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StoppedNote() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Default.Stop, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Text("Stopped", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------------------------------------
// End-of-turn actions
// ---------------------------------------------------------------------------------------------

@Composable
private fun TurnActions(copyText: String, canRetry: Boolean, emphasizeRetry: Boolean, onRetry: () -> Unit, canContinue: Boolean = false, onContinue: () -> Unit = {}) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (copyText.isNotBlank()) {
            ActionPill(
                icon = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                label = if (copied) "Copied" else "Copy",
                tint = if (copied) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
            ) {
                clipboard.setText(AnnotatedString(copyText))
                copied = true
            }
        }
        if (canContinue) {
            ActionPill(icon = Icons.Default.PlayArrow, label = "Continue", tint = MaterialTheme.colorScheme.primary, emphasized = true, onClick = onContinue)
        }
        if (canRetry) {
            ActionPill(
                icon = Icons.Default.Refresh,
                label = if (emphasizeRetry) "Try again" else "Retry",
                tint = if (emphasizeRetry) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                emphasized = emphasizeRetry,
                onClick = onRetry
            )
        }
    }
}

@Composable
private fun ActionPill(
    icon: ImageVector,
    label: String,
    tint: Color,
    emphasized: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        shape = shape,
        color = if (emphasized) tint.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = if (emphasized) BorderStroke(1.dp, tint.copy(alpha = 0.45f)) else null,
        modifier = Modifier.clip(shape).clickable(onClick = onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Thinking indicator (also used by the Organizer screen)
// ---------------------------------------------------------------------------------------------

private val THINKING_PHRASES = listOf(
    "Thinking…", "Reading the project…", "Planning the approach…", "Working through it…", "Considering the details…"
)

/** Used once the agent has already commented or read files: it is now working out the next change. */
private val WORKING_PHRASES = listOf(
    "Preparing the implementation…", "Working out the next change…", "Getting the code ready…", "Writing the next file…"
)

/** Rotating phrases + typing dots, so a slow model never looks frozen. */
@Composable
fun ThinkingIndicator(phrases: List<String> = THINKING_PHRASES) {
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1700)
            index = (index + 1) % phrases.size
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TypingDots()
        Text(phrases[index % phrases.size], style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TypingDots() {
    val transition = rememberInfiniteTransition(label = "typing")
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f, targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 600, delayMillis = i * 150),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "dot$i"
            )
            Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), CircleShape))
        }
    }
}
